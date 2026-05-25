package com.trimshot.data

import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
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

    /** 删除请求的结果 —— sender 非空表示要启动系统对话框;deleted 非空表示已直接删除。 */
    data class DeleteAttempt(
        val sender: IntentSender? = null,
        val deleted: List<Uri> = emptyList(),
        val pending: List<Uri> = emptyList(),
        val reason: String? = null,
    )

    /**
     * 删除用户通过 SAF 主动授权的源图。优先把可映射到 MediaStore 的图片交给
     * 系统回收站,以利用 ColorOS / 国产 ROM 的相册回收站;无法回收站化时才
     * fallback 到 SAF 直接删除。如果系统要求二次确认,返回 IntentSender。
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
                    DeleteAttempt(
                        sender = MediaStore.createTrashRequest(
                            context.contentResolver,
                            trashTargets.distinct(),
                            true,
                        ).intentSender,
                        pending = trashSources.distinct(),
                    )
                } catch (_: Throwable) {
                    // 回收站请求不可用时继续走 SAF 直接删除 fallback。
                    null
                }
                if (trashAttempt != null) return trashAttempt
            }
        }

        val deleted = mutableListOf<Uri>()
        val errors = mutableListOf<String>()
        var userAction: IntentSender? = null
        val pending = mutableListOf<Uri>()

        for (uri in uris) {
            when (val result = deleteDirectly(context, uri)) {
                DirectDeleteResult.Deleted -> deleted += uri
                is DirectDeleteResult.NeedsUserAction -> {
                    userAction = userAction ?: result.sender
                    pending += uri
                }
                is DirectDeleteResult.Failed -> errors += result.reason
            }
        }

        if (userAction != null) {
            return DeleteAttempt(sender = userAction, deleted = deleted, pending = pending.distinct())
        }

        if (deleted.isNotEmpty()) {
            return DeleteAttempt(deleted = deleted, reason = errors.joinToString("; ").take(140))
        }
        return DeleteAttempt(reason = errors.joinToString("; ").take(140).ifBlank { "无法删除源 URI" })
    }

    private sealed class DirectDeleteResult {
        object Deleted : DirectDeleteResult()
        data class NeedsUserAction(val sender: IntentSender) : DirectDeleteResult()
        data class Failed(val reason: String) : DirectDeleteResult()
    }

    private fun deleteDirectly(context: Context, uri: Uri): DirectDeleteResult {
        return try {
            val rows = context.contentResolver.delete(uri, null, null)
            if (rows > 0) DirectDeleteResult.Deleted else deleteDocumentUri(context, uri)
        } catch (e: SecurityException) {
            recoverableSender(e)?.let { DirectDeleteResult.NeedsUserAction(it) }
                ?: DirectDeleteResult.Failed("无删除权限:${e.message?.take(80)}")
        } catch (e: Throwable) {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                deleteDocumentUri(context, uri)
            } else {
                DirectDeleteResult.Failed("ContentResolver.delete:${e.message?.take(80)}")
            }
        }
    }

    private fun deleteDocumentUri(context: Context, uri: Uri): DirectDeleteResult {
        if (!DocumentsContract.isDocumentUri(context, uri)) {
            return DirectDeleteResult.Failed("ContentResolver.delete 返回 0")
        }
        return try {
            if (DocumentsContract.deleteDocument(context.contentResolver, uri)) {
                DirectDeleteResult.Deleted
            } else {
                DirectDeleteResult.Failed("DocumentsProvider 拒绝删除")
            }
        } catch (e: SecurityException) {
            recoverableSender(e)?.let { DirectDeleteResult.NeedsUserAction(it) }
                ?: DirectDeleteResult.Failed("DocumentsProvider 无删除权限:${e.message?.take(80)}")
        } catch (e: Throwable) {
            DirectDeleteResult.Failed("DocumentsContract.deleteDocument:${e.message?.take(80)}")
        }
    }

    @Suppress("NewApi")
    private fun recoverableSender(e: SecurityException): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return (e as? RecoverableSecurityException)?.userAction?.actionIntent?.intentSender
    }

    private fun toTrashUri(context: Context, uri: Uri): Uri? {
        if (isConcreteMediaUri(uri)) return uri
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching { MediaStore.getMediaUri(context, uri) }
            .getOrNull()
            ?.takeIf(::isConcreteMediaUri)
    }

    private fun isConcreteMediaUri(uri: Uri): Boolean {
        if (uri.authority != MediaStore.AUTHORITY) return false
        if (uri.pathSegments.firstOrNull() == "picker") return false
        return uri.lastPathSegment?.toLongOrNull() != null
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
