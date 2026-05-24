package com.trimshot.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import android.graphics.Bitmap
import com.trimshot.core.CropRect
import kotlin.math.max
import kotlin.math.min

/**
 * 编辑画布 —— 显示 bitmap + 上方叠加红色裁剪框 + 框外压暗。
 *
 * M2 阶段实现:
 *   - 自动适应窗口(fit-to-canvas)
 *   - 双指捏合缩放,单指拖拽平移
 *   - 红框 + 压暗(框外灰幕,框内透显)
 *   - 八手柄拖拽留 M3
 *
 * 与 Windows 端 `windows/src/ui/editor.ts` 的编辑画布对齐,但 Android 用 Compose
 * Canvas 自绘整套 overlay(不像 Windows 用 DOM + CSS box-shadow)。
 */
@Composable
fun CropOverlay(
    bitmap: Bitmap,
    cropRect: CropRect,
    modifier: Modifier = Modifier,
) {
    val image: ImageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val imgW = bitmap.width.toFloat()
    val imgH = bitmap.height.toFloat()

    var scaleUser by remember(bitmap) { mutableFloatStateOf(1f) }
    var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF111418))
            .clipToBounds()
            .pointerInput(bitmap) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val next = (scaleUser * zoom).coerceIn(0.5f, 8f)
                    scaleUser = next
                    offset += pan
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // 计算把整张图 fit 到画布中央的 scale + 居中偏移。
            val canvasW = size.width
            val canvasH = size.height
            val fitScale = min(canvasW / imgW, canvasH / imgH)
            val scale = fitScale * scaleUser

            val drawW = imgW * scale
            val drawH = imgH * scale
            val cx = (canvasW - drawW) / 2f + offset.x
            val cy = (canvasH - drawH) / 2f + offset.y

            // 1. 画图片本身。
            drawImage(
                image = image,
                dstOffset = androidx.compose.ui.unit.IntOffset(cx.toInt(), cy.toInt()),
                dstSize = androidx.compose.ui.unit.IntSize(drawW.toInt(), drawH.toInt()),
            )

            // 2. 把裁剪框从原图坐标换算到画布坐标。
            val rx = cx + cropRect.x * scale
            val ry = cy + cropRect.y * scale
            val rw = cropRect.width * scale
            val rh = cropRect.height * scale

            // 3. 框外压暗 —— 用 difference 路径(整图 - 裁剪框)填半透明黑。
            val fullPath = Path().apply { addRect(Rect(Offset(cx, cy), Size(drawW, drawH))) }
            val cropPath = Path().apply { addRect(Rect(Offset(rx, ry), Size(rw, rh))) }
            val maskPath = Path().apply {
                op(fullPath, cropPath, PathOperation.Difference)
                fillType = PathFillType.NonZero
            }
            drawPath(maskPath, color = Color(0x80000000))

            // 4. 画红色描边。
            drawRect(
                color = CROP_RED,
                topLeft = Offset(rx, ry),
                size = Size(rw, rh),
                style = Stroke(width = 2.dp.toPx()),
            )
        }
    }
}

/** 与 Windows 端 `--crop: #FF3B30 / dark #FF5A4E` 对齐。 */
private val CROP_RED = Color(0xFFFF3B30)
