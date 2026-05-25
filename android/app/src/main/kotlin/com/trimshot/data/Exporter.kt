package com.trimshot.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.trimshot.core.CropRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * 把 bitmap 按 rect 裁剪 + 编码,通过 MediaStore 写入 Pictures/TrimShot/。
 * 兼容分区存储(dev §3.2 #4);系统会把文件登记到媒体库,相册立刻能看到。
 *
 * Android 10 (Q, API 29) 起 MediaStore 提供 IS_PENDING 机制:先写入再发布,
 * 避免半写状态被相册 app 看到。
 *
 * 删除原图(导出后 "移入回收站" 勾选触发):Android 11+ 用
 * `MediaStore.createTrashRequest` 弹系统授权对话框 —— 由 UI 层启动。
 */
object Exporter {

    /** 输出根目录(MediaStore 相对路径)。 */
    const val OUTPUT_DIR = "Pictures/TrimShot"

    suspend fun export(
        context: Context,
        bitmap: Bitmap,
        rect: CropRect,
        format: OutputFormat,
        quality: Int,
        jpgBg: Int,
        fileName: String,
    ): Uri = withContext(Dispatchers.IO) {
        val cropped = cropBitmap(bitmap, rect, format, jpgBg)
        try {
            writeViaMediaStore(context, cropped, format, quality, fileName)
        } finally {
            if (cropped !== bitmap) cropped.recycle()
        }
    }

    /** 删除请求的结果 —— sender 非空表示要启动系统对话框;deleted 非空表示已通过 SAF 删除。 */
    data class DeleteAttempt(
        val sender: IntentSender? = null,
        val deleted: List<Uri> = emptyList(),
        val reason: String? = null,
    )

    /**
     * 构造移入系统回收站的授权请求。Photo Picker 给的 URI 是只读凭证,
     * 需要先转成真正可操作的 MediaStore item URI;转换路径:
     *   1. 已经是 `content://media/external/...` → 原样用
     *   2. SAF DocumentsProvider URI → `MediaStore.getMediaUri()`
     *   3. Photo Picker URI → 先取嵌入的 MediaStore id,再用元数据校验
     *   4. 拿 Picker URI 的 (_data / DISPLAY_NAME / SIZE / DATE_TAKEN) 反查
     *
     * 反查需要照片读取权限。云端同步图或 OEM 未索引图可能没有本地 MediaStore
     * item —— 这种情况只能让用户在系统相册里手动处理。
     */
    fun buildDeleteRequest(context: Context, uris: List<Uri>): DeleteAttempt {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return DeleteAttempt(reason = "需 Android 11+ 才支持系统回收站请求")
        }
        if (uris.isEmpty()) return DeleteAttempt(reason = "无源 URI")

        val results = uris.map { toMediaStoreUriDiag(context, it) }
        val mediaUris = results.mapNotNull { it.uri }
        val errors = results.mapNotNull { it.error }

        if (mediaUris.isEmpty()) {
            val documentDelete = deleteWritableDocuments(context, uris)
            if (documentDelete.deleted.isNotEmpty()) {
                return documentDelete
            }
            return DeleteAttempt(reason = errors.joinToString("; ").take(140))
        }
        return try {
            DeleteAttempt(
                sender = MediaStore.createTrashRequest(
                    context.contentResolver, mediaUris, true,
                ).intentSender
            )
        } catch (e: Throwable) {
            val documentDelete = deleteWritableDocuments(context, uris)
            if (documentDelete.deleted.isNotEmpty()) {
                documentDelete
            } else {
                DeleteAttempt(reason = "createTrashRequest:${e.message?.take(80)}")
            }
        }
    }

    private data class ResolveResult(val uri: Uri? = null, val error: String? = null)

    /** 把 Picker / Document URI 转成可移入回收站的 MediaStore URI,带诊断信息。 */
    private fun toMediaStoreUriDiag(context: Context, uri: Uri): ResolveResult {
        if (isConcreteMediaUri(uri)) {
            return ResolveResult(uri = uri)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { MediaStore.getMediaUri(context, uri) }
                .getOrNull()
                ?.takeIf(::isConcreteMediaUri)
                ?.let { return ResolveResult(uri = it) }
        }

        val meta = querySourceMeta(context, uri)
            ?: return ResolveResult(error = "读不到源 URI 元数据")

        resolvePickerEmbeddedId(context, uri, meta)?.let { return ResolveResult(uri = it) }

        meta.data?.takeIf { it.isNotBlank() }?.let { dataPath ->
            dataPathMatch(context, dataPath)?.let { return ResolveResult(uri = it) }
        }

        val name = meta.name?.takeIf { it.isNotBlank() }
            ?: return ResolveResult(error = "读不到源图 DISPLAY_NAME")

        // 先严格 (name + size) 匹配
        meta.size?.takeIf { it > 0 }?.let { size ->
            strictMatch(context, name, size)?.let { return ResolveResult(uri = it) }
        }
        // 再按 name + date_taken 匹配
        meta.dateTaken?.takeIf { it > 0 }?.let { dateTaken ->
            dateTakenMatch(context, name, dateTaken)?.let { return ResolveResult(uri = it) }
        }
        // 最后退到只匹配 name,但必须唯一,避免同名图误删。
        looseMatch(context, name)?.let { return ResolveResult(uri = it) }

        return ResolveResult(
            error = "MediaStore 查无 \"$name\"(size=${meta.size ?: "未知"})— 可能是云端图或 OEM 未索引"
        )
    }

    private data class SourceMeta(
        val name: String? = null,
        val size: Long? = null,
        val data: String? = null,
        val mimeType: String? = null,
        val dateTaken: Long? = null,
    )

    private fun isConcreteMediaUri(uri: Uri): Boolean {
        if (uri.authority != MediaStore.AUTHORITY) return false
        if (uri.pathSegments.firstOrNull() == "picker") return false
        return uri.lastPathSegment?.toLongOrNull() != null
    }

    private fun querySourceMeta(context: Context, uri: Uri): SourceMeta? {
        val projections = listOf(
            arrayOf(
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.DATE_TAKEN,
            ),
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
        )
        for (projection in projections) {
            val meta = runCatching {
                context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.toSourceMeta() else null
                }
            }.getOrNull()
            if (meta != null && meta.hasUsefulIdentity()) return meta
        }
        return null
    }

    private fun Cursor.toSourceMeta(): SourceMeta {
        return SourceMeta(
            name = stringOrNull(MediaStore.MediaColumns.DISPLAY_NAME)
                ?: stringOrNull(OpenableColumns.DISPLAY_NAME),
            size = longOrNull(MediaStore.MediaColumns.SIZE)
                ?: longOrNull(OpenableColumns.SIZE),
            data = stringOrNull(MediaStore.MediaColumns.DATA),
            mimeType = stringOrNull(MediaStore.MediaColumns.MIME_TYPE),
            dateTaken = longOrNull(MediaStore.MediaColumns.DATE_TAKEN),
        )
    }

    private fun SourceMeta.hasUsefulIdentity(): Boolean {
        return !name.isNullOrBlank() || !data.isNullOrBlank()
    }

    private fun Cursor.stringOrNull(column: String): String? {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getString(idx) else null
    }

    private fun Cursor.longOrNull(column: String): Long? {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getLong(idx) else null
    }

    private fun resolvePickerEmbeddedId(
        context: Context,
        uri: Uri,
        source: SourceMeta,
    ): Uri? {
        if (uri.authority != MediaStore.AUTHORITY) return null
        val segs = uri.pathSegments
        if (segs.firstOrNull() != "picker") return null
        val mediaIdx = segs.indexOf("media")
        val id = segs.getOrNull(mediaIdx + 1)?.toLongOrNull() ?: return null
        val candidate = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
        return when (verifyCandidate(context, candidate, source)) {
            CandidateMatch.REJECT -> null
            CandidateMatch.ACCEPT,
            CandidateMatch.UNKNOWN -> candidate
        }
    }

    private enum class CandidateMatch { ACCEPT, REJECT, UNKNOWN }

    private fun verifyCandidate(context: Context, uri: Uri, source: SourceMeta): CandidateMatch {
        val target = queryMediaMeta(context, uri) ?: return CandidateMatch.UNKNOWN
        val sourcePath = source.data
        val targetPath = target.data
        if (!sourcePath.isNullOrBlank() && !targetPath.isNullOrBlank()) {
            return if (sourcePath == targetPath) CandidateMatch.ACCEPT else CandidateMatch.REJECT
        }

        val sourceName = source.name
        val targetName = target.name
        if (!sourceName.isNullOrBlank() && !targetName.isNullOrBlank() && sourceName != targetName) {
            return CandidateMatch.REJECT
        }
        if (source.size != null && target.size != null && source.size == target.size) {
            return CandidateMatch.ACCEPT
        }
        if (!sourceName.isNullOrBlank() && sourceName == targetName) {
            return CandidateMatch.ACCEPT
        }
        return CandidateMatch.UNKNOWN
    }

    private fun queryMediaMeta(context: Context, uri: Uri): SourceMeta? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.DATE_TAKEN,
            ),
            null,
            null,
            null,
        )?.use { c -> if (c.moveToFirst()) c.toSourceMeta() else null }
    }.getOrNull()

    private fun dataPathMatch(context: Context, dataPath: String): Uri? = queryUniqueImageUri(
        context,
        "${MediaStore.Images.Media.DATA} = ?",
        arrayOf(dataPath),
    )

    private fun strictMatch(context: Context, name: String, size: Long): Uri? = runCatching {
        queryUniqueImageUri(
            context,
            "${MediaStore.Images.Media.DISPLAY_NAME} = ? AND ${MediaStore.Images.Media.SIZE} = ?",
            arrayOf(name, size.toString()),
        )
    }.getOrNull()

    private fun dateTakenMatch(context: Context, name: String, dateTaken: Long): Uri? = runCatching {
        queryUniqueImageUri(
            context,
            "${MediaStore.Images.Media.DISPLAY_NAME} = ? AND ${MediaStore.Images.Media.DATE_TAKEN} = ?",
            arrayOf(name, dateTaken.toString()),
        )
    }.getOrNull()

    private fun looseMatch(context: Context, name: String): Uri? = runCatching {
        queryUniqueImageUri(
            context,
            "${MediaStore.Images.Media.DISPLAY_NAME} = ?",
            arrayOf(name),
        )
    }.getOrNull()

    private fun queryUniqueImageUri(
        context: Context,
        selection: String,
        selectionArgs: Array<String>,
    ): Uri? {
        val matches = mutableListOf<Uri>()
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID),
            selection,
            selectionArgs,
            null,
        )?.use { c ->
            while (c.moveToNext() && matches.size < 2) {
                val id = c.getLong(0)
                matches +=
                    ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
            }
        }
        return if (matches.size == 1) matches.first() else null
    }

    private fun deleteWritableDocuments(context: Context, uris: List<Uri>): DeleteAttempt {
        val deleted = mutableListOf<Uri>()
        val errors = mutableListOf<String>()
        for (uri in uris) {
            if (!DocumentsContract.isDocumentUri(context, uri)) continue
            if (!hasWriteUriPermission(context, uri)) {
                errors += "Document URI 无写入授权"
                continue
            }
            val ok = runCatching {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            }.getOrElse { e ->
                errors += "DocumentsContract.deleteDocument:${e.message?.take(80)}"
                false
            }
            if (ok) deleted += uri else errors += "DocumentsProvider 拒绝删除"
        }
        return DeleteAttempt(deleted = deleted, reason = errors.joinToString("; ").take(140))
    }

    private fun hasWriteUriPermission(context: Context, uri: Uri): Boolean {
        return context.checkUriPermission(
            uri,
            Process.myPid(),
            Process.myUid(),
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** 删除功能是否可用 —— UI 用来决定 Switch 是否灰掉。 */
    val isDeleteSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /**
     * 裁剪 + (JPG)背景合成 —— JPG 没 alpha,与 Windows 端一致按 jpgBg 合成不透明底。
     */
    private fun cropBitmap(src: Bitmap, rect: CropRect, format: OutputFormat, jpgBg: Int): Bitmap {
        val w = rect.width.coerceAtMost(src.width - rect.x).coerceAtLeast(1)
        val h = rect.height.coerceAtMost(src.height - rect.y).coerceAtLeast(1)
        val x = rect.x.coerceIn(0, src.width - 1)
        val y = rect.y.coerceIn(0, src.height - 1)
        val sub = Bitmap.createBitmap(src, x, y, w, h)
        if (format != OutputFormat.JPG) return sub
        // JPG:画到不透明底上,避免透明像素变黑。
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(jpgBg or Color.BLACK.inv().inv()) // 强制 alpha=255
            drawBitmap(sub, 0f, 0f, null)
        }
        sub.recycle()
        return out
    }

    private fun writeViaMediaStore(
        context: Context,
        bitmap: Bitmap,
        format: OutputFormat,
        quality: Int,
        fileName: String,
    ): Uri {
        val resolver = context.contentResolver
        val safeName = sanitizeFileName(fileName)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$safeName.${format.ext}")
            put(MediaStore.Images.Media.MIME_TYPE, format.mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, OUTPUT_DIR)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore.insert returned null")
        try {
            resolver.openOutputStream(uri).use { os ->
                requireNotNull(os) { "openOutputStream returned null for $uri" }
                val compress = when (format) {
                    OutputFormat.PNG -> Bitmap.CompressFormat.PNG
                    OutputFormat.JPG -> Bitmap.CompressFormat.JPEG
                    OutputFormat.WEBP ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                            Bitmap.CompressFormat.WEBP_LOSSLESS
                        else
                            @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                }
                if (!bitmap.compress(compress, quality, os)) {
                    throw IOException("Bitmap.compress 返回 false")
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            return uri
        } catch (e: Throwable) {
            // 写失败,把半成品行也删掉,免得相册看见空记录。
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    /** 跟 Windows 端 sanitize_file_name 同等逻辑:替换非法字符,trim 空白与点。 */
    private fun sanitizeFileName(name: String): String {
        val cleaned = name.map { c ->
            if (c in "/\\:*?\"<>|") '_' else c
        }.joinToString("")
        val trimmed = cleaned.trim().trim('.').trim()
        return trimmed.ifEmpty { "image" }
    }
}
