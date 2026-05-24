package com.trimshot.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 从相册/Photo Picker 给的 Uri 解码 Bitmap,降采样到最长边 ≤ [PREVIEW_MAX_EDGE]
 * 避免大图 OOM(dev 文档 §3.3)。返回 ARGB_8888 + 软件分配(getPixels 才能拿到 IntArray)。
 *
 * 也兼带把 Bitmap 转成 :core 期望的 IntArray + 查询源文件名。
 */
object ImageLoader {

    /** 预览/检测/导出共用一份降采样后的 bitmap;1800px 长边在性能和细节间平衡。 */
    const val PREVIEW_MAX_EDGE = 1800

    suspend fun loadQueueItem(context: Context, uri: Uri): QueueItem = withContext(Dispatchers.IO) {
        val bitmap = decodeBitmap(context, uri)
        val pixels = toPixels(bitmap)
        val name = queryDisplayName(context, uri) ?: "image"
        QueueItem(
            id = uri.toString(),
            uri = uri,
            name = name,
            bitmap = bitmap,
            pixels = pixels,
            width = bitmap.width,
            height = bitmap.height,
            rect = com.trimshot.core.CropRect(0, 0, bitmap.width, bitmap.height),
        )
    }

    private fun decodeBitmap(context: Context, uri: Uri): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // SOFTWARE 分配 → 必然 ARGB_8888,getPixels 才能直接读到 IntArray。
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
            val w = info.size.width
            val h = info.size.height
            val longest = maxOf(w, h)
            if (longest > PREVIEW_MAX_EDGE) {
                val scale = PREVIEW_MAX_EDGE.toFloat() / longest
                decoder.setTargetSize(
                    (w * scale).toInt().coerceAtLeast(1),
                    (h * scale).toInt().coerceAtLeast(1),
                )
            }
        }
    }

    /** Bitmap → IntArray(ARGB_8888 packed),:core/Crop.kt 直接吃。 */
    fun toPixels(bitmap: Bitmap): IntArray {
        val px = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(px, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return px
    }

    /** 从 ContentResolver 查源文件名(显示用,与 Windows 端 `item.name` 对齐)。 */
    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null, null, null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }
}
