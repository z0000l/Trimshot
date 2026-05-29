package com.trimshot.data

import android.graphics.Bitmap
import android.net.Uri
import com.trimshot.core.CropParams
import com.trimshot.core.CropRect
import com.trimshot.core.SnapData

private const val DEFAULT_EDGE_INSET = 4

/** 输出格式 —— 与 Windows 端 OutputConfig.format 三选一对齐。 */
enum class OutputFormat(val mime: String, val ext: String) {
    PNG("image/png", "png"),
    JPG("image/jpeg", "jpg"),
    WEBP("image/webp", "webp"),
}

/** 队列项状态徽标 —— 跟 Windows queue.status.* 五态对齐。 */
enum class ItemStatus { PENDING, READY, EXPORTING, EXPORTED, ERROR }

/**
 * 全局导出配置 —— 镜像 Windows `OutputConfig`(types.ts)。
 * @param naming 命名模板,支持 `{name}` 占位。
 */
data class OutputConfig(
    val format: OutputFormat = OutputFormat.PNG,
    val quality: Int = 90,
    val jpgBg: Int = 0xFFFFFFFF.toInt(), // ARGB
    val naming: String = "{name}_trimmed",
    val deleteOriginal: Boolean = true,
)

/**
 * 队列里的一张图。Bitmap 与 pixels 是降采样后的预览版,
 * 同时也用于检测和导出 —— Android 端没像 Windows 那样保留原图全分辨率
 * (移动端内存敏感,降到 1800px 长边足够日常使用)。
 */
data class QueueItem(
    val id: String, // = uri.toString(),稳定 key
    val uri: Uri,
    val name: String,
    val bitmap: Bitmap,
    val pixels: IntArray, // ARGB_8888 packed,直接喂给 :core
    val width: Int,
    val height: Int,
    val params: CropParams = CropParams(edgeInset = DEFAULT_EDGE_INSET),
    val rect: CropRect = CropRect(0, 0, width, height),
    val detected: Boolean = false,
    val sampledBg: Int = 0xFFFFFFFF.toInt(),
    val snap: SnapData? = null,
    val viewportRevision: Int = 0,
    val status: ItemStatus = ItemStatus.PENDING,
    val error: String? = null,
) {
    // IntArray 在 data class equals/hashCode 里要手写(默认按引用比较)。
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QueueItem) return false
        return id == other.id && status == other.status && rect == other.rect &&
            params == other.params && detected == other.detected &&
            sampledBg == other.sampledBg && error == other.error &&
            viewportRevision == other.viewportRevision && snap === other.snap
    }
    override fun hashCode(): Int = id.hashCode() * 31 + status.hashCode()
}
