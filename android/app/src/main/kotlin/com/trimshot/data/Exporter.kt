package com.trimshot.data

import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.trimshot.core.CropRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.lang.reflect.InvocationTargetException
import java.io.IOException

/**
 * 把 bitmap 按 rect 裁剪 + 编码,通过 MediaStore 写入 Pictures/TrimShot/。
 * 兼容分区存储(dev §3.2 #4);系统会把文件登记到媒体库,相册立刻能看到。
 *
 * Android 10 (Q, API 29) 起 MediaStore 提供 IS_PENDING 机制:先写入再发布,
 * 避免半写状态被相册 app 看到。
 *
 * 移入回收站(导出后 "移入回收站" 勾选触发):Android 11+ 用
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

    /** 删除请求的结果 —— sender 非空表示要启动系统回收站对话框;trashed 非空表示已移入回收站。 */
    data class DeleteAttempt(
        val sender: IntentSender? = null,
        val trashed: List<Uri> = emptyList(),
        val pending: List<Uri> = emptyList(),
        val targetUris: List<Uri> = emptyList(),
        val reason: String? = null,
    )

    /**
     * 把用户通过 SAF 主动授权的源图移入系统回收站。当前 Android 的稳定公开
     * 回收站入口是 MediaStore.createTrashRequest;它只覆盖可映射到 MediaStore
     * 的媒体项。未来 API 37+ 的 DocumentsContract.trashDocument 可覆盖支持
     * 回收站的 DocumentsProvider。不要 fallback 到 deleteDocument,那是永久删除。
     */
    fun buildDeleteRequest(context: Context, uris: List<Uri>): DeleteAttempt {
        if (uris.isEmpty()) return DeleteAttempt(reason = "无源 URI")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val trashSources = mutableListOf<Uri>()
            val trashTargets = mutableListOf<Uri>()
            for (uri in uris) {
                toTrashUri(context, uri)?.let { mediaUri ->
                    trashSources += uri
                    trashTargets += mediaUri
                }
            }
            if (trashTargets.isNotEmpty() && trashSources.distinct().size == uris.distinct().size) {
                val trashAttempt = try {
                    val pairs = trashSources.zip(trashTargets).distinctBy { it.first }
                    DeleteAttempt(
                        sender = MediaStore.createTrashRequest(
                            context.contentResolver,
                            pairs.map { it.second },
                            true,
                        ).intentSender,
                        pending = pairs.map { it.first },
                        targetUris = pairs.map { it.second },
                    )
                } catch (_: Throwable) {
                    // 回收站请求不可用时尝试 DocumentsProvider 回收站;不做永久删除 fallback。
                    null
                }
                if (trashAttempt != null) return trashAttempt
            }
        }

        trashDocumentsIfSupported(context, uris)?.let { return it }
        return DeleteAttempt(reason = "当前系统未提供可用回收站接口")
    }

    /**
     * API 37+ 新增 DocumentsContract.trashDocument。当前 compileSdk=35,所以用
     * reflection 做运行时兼容;Android 16(API 36)及以下会直接返回 null。
     */
    private fun trashDocumentsIfSupported(context: Context, uris: List<Uri>): DeleteAttempt? {
        if (Build.VERSION.SDK_INT < API_DOCUMENTS_TRASH) return null
        if (uris.any { !DocumentsContract.isDocumentUri(context, it) }) return null
        val method = runCatching {
            DocumentsContract::class.java.getMethod(
                "trashDocument",
                android.content.ContentResolver::class.java,
                Uri::class.java,
            )
        }.getOrNull() ?: return null

        val trashed = mutableListOf<Uri>()
        for (uri in uris) {
            val result = try {
                method.invoke(null, context.contentResolver, uri) as? Uri
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
            if (result == null) return DeleteAttempt(
                trashed = trashed,
                reason = "DocumentsProvider 未支持回收站",
            )
            trashed += uri
        }
        return DeleteAttempt(trashed = trashed)
    }

    fun verifyTrashed(
        context: Context,
        sourceUris: List<Uri>,
        targetUris: List<Uri>,
    ): List<Uri> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val resolver = context.contentResolver
        return sourceUris.mapIndexedNotNull { index, source ->
            val target = targetUris.getOrNull(index) ?: toTrashUri(context, source) ?: return@mapIndexedNotNull null
            if (isTrashed(resolver, target)) source else null
        }
    }

    private fun isTrashed(resolver: android.content.ContentResolver, mediaUri: Uri): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val extras = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        }
        return runCatching {
            resolver.query(
                mediaUri,
                arrayOf(MediaStore.MediaColumns.IS_TRASHED),
                extras,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use false
                cursor.getInt(0) == 1
            } == true
        }.getOrDefault(false)
    }

    private fun toTrashUri(context: Context, uri: Uri): Uri? {
        if (isConcreteMediaUri(uri)) return uri
        mediaDocumentsUri(uri)?.let { return it }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching { MediaStore.getMediaUri(context, uri) }
            .getOrNull()
            ?.takeIf(::isConcreteMediaUri)
    }

    private fun mediaDocumentsUri(uri: Uri): Uri? {
        if (uri.authority != "com.android.providers.media.documents") return null
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        val parts = docId.split(':', limit = 2)
        if (parts.size != 2) return null
        val id = parts[1].toLongOrNull() ?: return null
        val collection = when (parts[0]) {
            "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else -> return null
        }
        return ContentUris.withAppendedId(collection, id)
    }

    private fun isConcreteMediaUri(uri: Uri): Boolean {
        if (uri.authority != MediaStore.AUTHORITY) return false
        if (uri.pathSegments.firstOrNull() == "picker") return false
        return uri.lastPathSegment?.toLongOrNull() != null
    }

    private const val API_DOCUMENTS_TRASH = 37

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
