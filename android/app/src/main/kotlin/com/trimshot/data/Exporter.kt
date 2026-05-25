package com.trimshot.data

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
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
 * 删除原图(导出后 "删除原图" 勾选触发):Android 11+ 用
 * `MediaStore.createDeleteRequest` 弹系统授权对话框 —— 由 UI 层启动。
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

    /** 删除请求的结果 —— sender 非空表示可以启动系统对话框;否则 reason 说明失败在哪一步。 */
    data class DeleteAttempt(val sender: IntentSender? = null, val reason: String? = null)

    /**
     * 构造删除原图的授权请求。Photo Picker 给的 URI 是只读凭证,
     * 需要先转成可删的 MediaStore URI;转换路径:
     *   1. 已经是 `content://media/external/...` → 原样用
     *   2. **Android 14+**:`MediaStore.getMediaUri()` 官方转
     *   3. 拿 Picker URI 的 (DISPLAY_NAME, SIZE) **反查 MediaStore.Images.Media**
     *      (严格匹配 name+size 失败 → 退到只 name 匹配)
     *
     * 反查需要 `READ_MEDIA_IMAGES` 权限。云端同步图(Google Photos)可能根本
     * 不在 MediaStore 索引里 —— 那就只能让用户手动删。
     */
    fun buildDeleteRequest(context: Context, uris: List<Uri>): DeleteAttempt {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return DeleteAttempt(reason = "需 Android 11+ 才支持 createDeleteRequest")
        }
        if (uris.isEmpty()) return DeleteAttempt(reason = "无源 URI")

        val results = uris.map { toMediaStoreUriDiag(context, it) }
        val mediaUris = results.mapNotNull { it.uri }
        val errors = results.mapNotNull { it.error }

        if (mediaUris.isEmpty()) {
            return DeleteAttempt(reason = errors.joinToString("; ").take(140))
        }
        return try {
            DeleteAttempt(
                sender = MediaStore.createDeleteRequest(
                    context.contentResolver, mediaUris,
                ).intentSender
            )
        } catch (e: Throwable) {
            DeleteAttempt(reason = "createDeleteRequest:${e.message?.take(80)}")
        }
    }

    private data class ResolveResult(val uri: Uri? = null, val error: String? = null)

    /** 把 Picker / Document URI 转成可 delete 的 MediaStore URI,带诊断信息。 */
    private fun toMediaStoreUriDiag(context: Context, uri: Uri): ResolveResult {
        val segs = uri.pathSegments
        if (uri.authority == MediaStore.AUTHORITY && segs.firstOrNull() == "external") {
            return ResolveResult(uri = uri)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { MediaStore.getMediaUri(context, uri) }
                .getOrNull()?.let { return ResolveResult(uri = it) }
        }

        val ns = queryNameSize(context, uri)
            ?: return ResolveResult(error = "读不到 Picker URI 的 DISPLAY_NAME/SIZE")
        val (name, size) = ns

        // 先严格 (name + size) 匹配
        strictMatch(context, name, size)?.let { return ResolveResult(uri = it) }
        // 退到只匹配 name(SIZE 可能 Picker / MediaStore 略有出入)
        looseMatch(context, name)?.let { return ResolveResult(uri = it) }

        return ResolveResult(error = "MediaStore 查无 \"$name\"(size=$size)— 可能是云端图未索引")
    }

    private fun queryNameSize(context: Context, uri: Uri): Pair<String, Long>? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null,
        )?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getString(0) ?: return@use null
                val s = c.getLong(1)
                n to s
            } else null
        }
    }.getOrNull()

    private fun strictMatch(context: Context, name: String, size: Long): Uri? = runCatching {
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.DISPLAY_NAME} = ? AND ${MediaStore.Images.Media.SIZE} = ?",
            arrayOf(name, size.toString()),
            null,
        )?.use { c ->
            if (c.moveToFirst()) {
                val id = c.getLong(0)
                ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
            } else null
        }
    }.getOrNull()

    private fun looseMatch(context: Context, name: String): Uri? = runCatching {
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.DISPLAY_NAME} = ?",
            arrayOf(name),
            null,
        )?.use { c ->
            if (c.moveToFirst()) {
                val id = c.getLong(0)
                ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
            } else null
        }
    }.getOrNull()

    /** 当前是否已授予读取媒体的权限 —— UI 层据此决定 Switch 是否真打开。 */
    fun hasReadMediaPermission(context: Context): Boolean {
        return context.checkSelfPermission(requiredReadPermission()) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** 当前 SDK 该用哪个读媒体权限。 */
    fun requiredReadPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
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
