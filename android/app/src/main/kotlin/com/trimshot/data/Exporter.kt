package com.trimshot.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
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
