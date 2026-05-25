package com.trimshot.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.trimshot.core.CropRect
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 编辑画布 —— 显示 bitmap + 红色裁剪框 + 框外压暗 + 八手柄拖拽。
 *
 * 设计与 Windows 端 `windows/src/ui/editor.ts` 对齐:
 *   - 落点离手柄 ≤ 24dp → 拖手柄改边
 *   - 落点在框内 → 整框平移
 *   - 落点在框外 → 不拦截事件(让外层手势接管,留作未来"空白拖图平移")
 *   - 双指捏合 → 缩放
 *
 * 压暗采用"画 4 个矩形"(上 / 下 / 左 / 右)而非 Path 布尔运算,稳定性更好。
 */
@Composable
fun CropOverlay(
    bitmap: Bitmap,
    cropRect: CropRect,
    onRectChange: (CropRect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val image: ImageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val imgW = bitmap.width.toFloat()
    val imgH = bitmap.height.toFloat()

    val density = LocalDensity.current
    val handleRadiusPx = with(density) { 6.dp.toPx() }
    val handleHitPx = with(density) { 24.dp.toPx() }
    val strokeWidthPx = with(density) { 2.dp.toPx() }

    var scaleUser by remember(bitmap) { mutableFloatStateOf(1f) }
    var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    // 把"图在画布上的位置 + scale"做成一个纯函数,Canvas 和 pointerInput 共用。
    fun transform(): ImageTransform {
        if (canvasSize.width == 0 || canvasSize.height == 0) {
            return ImageTransform(1f, 0f, 0f, imgW, imgH)
        }
        val fit = min(canvasSize.width / imgW, canvasSize.height / imgH)
        val s = fit * scaleUser
        val dw = imgW * s
        val dh = imgH * s
        val cx = (canvasSize.width - dw) / 2f + offset.x
        val cy = (canvasSize.height - dh) / 2f + offset.y
        return ImageTransform(s, cx, cy, dw, dh)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF111418))
            .clipToBounds()
            .onSizeChanged { canvasSize = it }
            // 第一层:八手柄 / 整框拖动(单指,落点决定模式;hit 不到框就放过给下一层)
            .pointerInput(bitmap, cropRect.x, cropRect.y, cropRect.width, cropRect.height) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 多指交给下一层 transformable
                    if (down.type != PointerType.Touch && down.type != PointerType.Mouse &&
                        down.type != PointerType.Stylus) return@awaitEachGesture

                    val t = transform()
                    val frame = rectToCanvas(cropRect, t)
                    val handle = pickHandle(down.position, frame, handleHitPx) ?: return@awaitEachGesture

                    val startRect = cropRect
                    var totalDx = 0f
                    var totalDy = 0f
                    down.consume()

                    while (true) {
                        val event = awaitPointerEvent()
                        val change: PointerInputChange = event.changes.firstOrNull { it.id == down.id }
                            ?: break
                        if (!change.pressed) break
                        val delta = change.positionChange()
                        totalDx += delta.x / t.scale
                        totalDy += delta.y / t.scale
                        onRectChange(
                            applyHandle(startRect, handle, totalDx, totalDy, bitmap.width, bitmap.height)
                        )
                        change.consume()
                    }
                }
            }
            // 第二层:双指捏合缩放 + 单指落空白处时平移整张图
            .pointerInput(bitmap) {
                detectTransformGestures { _, pan, zoom, _ ->
                    if (zoom != 1f) {
                        scaleUser = (scaleUser * zoom).coerceIn(0.5f, 8f)
                    }
                    if (pan != Offset.Zero) {
                        offset += pan
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val t = transform()

            // 1. 画图片
            drawImage(
                image = image,
                dstOffset = IntOffset(t.cx.roundToInt(), t.cy.roundToInt()),
                dstSize = IntSize(t.dw.roundToInt(), t.dh.roundToInt()),
            )

            val rx = t.cx + cropRect.x * t.scale
            val ry = t.cy + cropRect.y * t.scale
            val rw = cropRect.width * t.scale
            val rh = cropRect.height * t.scale

            // 2. 框外压暗 —— 4 个 rect 拼成环。注意只覆盖图本身的区域,不覆盖画布外。
            val maskColor = Color(0x80000000)
            val imgRight = t.cx + t.dw
            val imgBottom = t.cy + t.dh
            // 上:从图顶到裁剪框顶
            if (ry > t.cy) {
                drawRect(maskColor, topLeft = Offset(t.cx, t.cy), size = Size(t.dw, ry - t.cy))
            }
            // 下:从裁剪框底到图底
            if (ry + rh < imgBottom) {
                drawRect(maskColor, topLeft = Offset(t.cx, ry + rh),
                    size = Size(t.dw, imgBottom - (ry + rh)))
            }
            // 左:框 y 范围内,从图左到裁剪框左
            if (rx > t.cx) {
                drawRect(maskColor, topLeft = Offset(t.cx, ry), size = Size(rx - t.cx, rh))
            }
            // 右:框 y 范围内,从裁剪框右到图右
            if (rx + rw < imgRight) {
                drawRect(maskColor, topLeft = Offset(rx + rw, ry),
                    size = Size(imgRight - (rx + rw), rh))
            }

            // 3. 红框描边
            drawRect(
                color = CROP_RED,
                topLeft = Offset(rx, ry),
                size = Size(rw, rh),
                style = Stroke(width = strokeWidthPx),
            )

            // 4. 八手柄 —— 白底 + 红描边的圆点,Material 触屏推荐 ≥ 24dp 热区。
            for (pos in handlePositions(rx, ry, rw, rh)) {
                drawCircle(color = Color.White, radius = handleRadiusPx, center = pos)
                drawCircle(color = CROP_RED, radius = handleRadiusPx, center = pos,
                    style = Stroke(width = strokeWidthPx))
            }
        }
    }
}

// ---- 内部类型 + 工具 ----

private data class ImageTransform(
    /** 画布像素 / 原图像素 */
    val scale: Float,
    /** 图片左上角在画布的 x */
    val cx: Float,
    /** 图片左上角在画布的 y */
    val cy: Float,
    /** 图片在画布上的宽 */
    val dw: Float,
    /** 图片在画布上的高 */
    val dh: Float,
)

private data class FrameRect(val rx: Float, val ry: Float, val rw: Float, val rh: Float)

private enum class Handle { NW, N, NE, E, SE, S, SW, W, MOVE }

private fun rectToCanvas(r: CropRect, t: ImageTransform): FrameRect =
    FrameRect(t.cx + r.x * t.scale, t.cy + r.y * t.scale, r.width * t.scale, r.height * t.scale)

private fun handlePositions(rx: Float, ry: Float, rw: Float, rh: Float): List<Offset> = listOf(
    Offset(rx, ry),                  // NW
    Offset(rx + rw / 2f, ry),        // N
    Offset(rx + rw, ry),             // NE
    Offset(rx + rw, ry + rh / 2f),   // E
    Offset(rx + rw, ry + rh),        // SE
    Offset(rx + rw / 2f, ry + rh),   // S
    Offset(rx, ry + rh),             // SW
    Offset(rx, ry + rh / 2f),        // W
)

private fun pickHandle(p: Offset, f: FrameRect, hit: Float): Handle? {
    val positions = handlePositions(f.rx, f.ry, f.rw, f.rh)
    val order = arrayOf(Handle.NW, Handle.N, Handle.NE, Handle.E, Handle.SE, Handle.S, Handle.SW, Handle.W)
    var best: Handle? = null
    var bestDist = Float.MAX_VALUE
    for (i in positions.indices) {
        val d = distance(p, positions[i])
        if (d < bestDist) { bestDist = d; best = order[i] }
    }
    if (best != null && bestDist <= hit) return best
    // 没贴到手柄 → 看是否在框内,在 → MOVE
    if (p.x in f.rx..(f.rx + f.rw) && p.y in f.ry..(f.ry + f.rh)) return Handle.MOVE
    return null
}

private fun distance(a: Offset, b: Offset): Float {
    val dx = a.x - b.x; val dy = a.y - b.y
    return sqrt(dx * dx + dy * dy)
}

private const val MIN_SIZE = 8 // 原图像素

/** 按手柄类型把累积 (dx, dy) 应用到 startRect,返回钳制后的新 CropRect。 */
private fun applyHandle(
    start: CropRect,
    handle: Handle,
    dx: Float,
    dy: Float,
    imgW: Int,
    imgH: Int,
): CropRect {
    var left = start.x.toFloat()
    var top = start.y.toFloat()
    var right = (start.x + start.width).toFloat()
    var bottom = (start.y + start.height).toFloat()

    when (handle) {
        Handle.NW -> { left = start.x + dx; top = start.y + dy }
        Handle.N  -> { top = start.y + dy }
        Handle.NE -> { right = start.x + start.width + dx; top = start.y + dy }
        Handle.E  -> { right = start.x + start.width + dx }
        Handle.SE -> { right = start.x + start.width + dx; bottom = start.y + start.height + dy }
        Handle.S  -> { bottom = start.y + start.height + dy }
        Handle.SW -> { left = start.x + dx; bottom = start.y + start.height + dy }
        Handle.W  -> { left = start.x + dx }
        Handle.MOVE -> {
            left = start.x + dx; right = start.x + start.width + dx
            top = start.y + dy; bottom = start.y + start.height + dy
        }
    }

    val min = MIN_SIZE.coerceAtMost(minOf(imgW, imgH)).toFloat()

    if (handle == Handle.MOVE) {
        val w = right - left
        val h = bottom - top
        left = left.coerceIn(0f, (imgW - w).coerceAtLeast(0f))
        top = top.coerceIn(0f, (imgH - h).coerceAtLeast(0f))
        right = left + w
        bottom = top + h
    } else {
        left = left.coerceIn(0f, right - min)
        top = top.coerceIn(0f, bottom - min)
        right = right.coerceIn(left + min, imgW.toFloat())
        bottom = bottom.coerceIn(top + min, imgH.toFloat())
    }

    val x = left.roundToInt()
    val y = top.roundToInt()
    val w = (right - left).roundToInt().coerceAtLeast(1)
    val h = (bottom - top).roundToInt().coerceAtLeast(1)
    return CropRect(
        x = x.coerceIn(0, imgW - 1),
        y = y.coerceIn(0, imgH - 1),
        width = w.coerceAtMost(imgW - x),
        height = h.coerceAtMost(imgH - y),
    )
}

/** 与 Windows 端 `--crop: #FF3B30` 对齐。 */
private val CROP_RED = Color(0xFFFF3B30)
