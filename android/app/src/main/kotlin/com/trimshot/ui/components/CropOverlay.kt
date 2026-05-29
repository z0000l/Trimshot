package com.trimshot.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.trimshot.core.CropRect
import com.trimshot.core.SnapData
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 编辑画布 —— 显示 bitmap + 红色裁剪框 + 框外压暗 + 八手柄拖拽。
 *
 * **手势分发**(单 [pointerInput] 自己 dispatch,避免两层并存抢事件):
 *   - down 落在手柄 ≤ 24dp → 拖手柄改对应边
 *   - down 落在框内 → 整框平移
 *   - down 落在框外 → 单指拖动 = 平移整图
 *   - 拖动过程中第二指落下 → 切到双指模式(捏合缩放 + centroid 平移)
 *   - 抬手退出
 *
 * 压暗采用"画 4 个矩形"(上 / 下 / 左 / 右)而非 Path 布尔运算,稳定性更好。
 */
@Composable
fun CropOverlay(
    bitmap: Bitmap,
    cropRect: CropRect,
    snapData: SnapData? = null,
    snapEnabled: Boolean = true,
    edgeInset: Int = 0,
    autoFrameKey: Any? = null,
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
    val snapRangeScreenPx = with(density) { 10.dp.toPx() }

    var scaleUser by remember(bitmap) { mutableFloatStateOf(1f) }
    var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
    var lastAutoFrameKey by remember(bitmap) { mutableStateOf<Any?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    // 用 rememberUpdatedState 让 pointerInput 块内部读到的 cropRect / onRectChange
    // 永远是最新版,避免 closure 抓 stale 数据(否则第一次拖完后续 onRectChange 失效)。
    val cropRectState = rememberUpdatedState(cropRect)
    val snapDataState = rememberUpdatedState(snapData)
    val snapEnabledState = rememberUpdatedState(snapEnabled)
    val edgeInsetState = rememberUpdatedState(edgeInset)
    val onRectChangeState = rememberUpdatedState(onRectChange)
    val accentColor = MaterialTheme.colorScheme.primary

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

    LaunchedEffect(bitmap, canvasSize, autoFrameKey) {
        if (canvasSize.width <= 0 || canvasSize.height <= 0) return@LaunchedEffect
        if (autoFrameKey == null || autoFrameKey == lastAutoFrameKey) return@LaunchedEffect
        val fit = min(canvasSize.width / imgW, canvasSize.height / imgH)
        if (fit <= 0f) return@LaunchedEffect

        val cropW = cropRect.width.coerceAtLeast(1).toFloat()
        val cropH = cropRect.height.coerceAtLeast(1).toFloat()
        val desiredScale = min(
            canvasSize.width * INITIAL_CROP_VIEWPORT_FRACTION / cropW,
            canvasSize.height * INITIAL_CROP_VIEWPORT_FRACTION / cropH,
        )
        val nextScaleUser = (desiredScale / fit).coerceIn(1f, MAX_INITIAL_AUTO_ZOOM)
        val scale = fit * nextScaleUser
        val baseCx = (canvasSize.width - imgW * scale) / 2f
        val baseCy = (canvasSize.height - imgH * scale) / 2f
        val cropCx = (cropRect.x + cropRect.width / 2f) * scale
        val cropCy = (cropRect.y + cropRect.height / 2f) * scale

        scaleUser = nextScaleUser
        offset = Offset(
            x = canvasSize.width / 2f - baseCx - cropCx,
            y = canvasSize.height / 2f - baseCy - cropCy,
        )
        lastAutoFrameKey = autoFrameKey
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF111418))
            .clipToBounds()
            .onSizeChanged { canvasSize = it }
            // 单层 pointerInput 自分发 —— key 只用 bitmap,cropRect 经 rememberUpdatedState 读到新值,
            // pointer input block 不会因为 rect 变化而中断当前 drag。
            .pointerInput(bitmap) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val t = transform()
                    val curRect = cropRectState.value
                    val frame = rectToCanvas(curRect, t)
                    val handle = pickHandle(down.position, frame, handleHitPx)
                    // handle 在 gesture 期间锁定,即便指头滑出手柄也保留模式 —— 防止"指头一抖就脱手"。

                    val startRect = curRect
                    var totalDx = 0f
                    var totalDy = 0f
                    down.consume()

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        if (pressed.size >= 2) {
                            // 双指 → 缩放 + 平移图(无论 down 时落在哪)
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            if (zoom != 1f) scaleUser = (scaleUser * zoom).coerceIn(0.5f, 8f)
                            if (pan != Offset.Zero) offset += pan
                            event.changes.forEach { if (it.pressed) it.consume() }
                            continue
                        }

                        // 单指
                        val change = pressed.first()
                        val delta = change.positionChange()

                        when {
                            handle != null -> {
                                // 手柄 / 整框拖动 —— 累积 delta 转回图坐标,从 startRect 重算
                                totalDx += delta.x / t.scale
                                totalDy += delta.y / t.scale
                                onRectChangeState.value(
                                    applyHandle(
                                        startRect, handle, totalDx, totalDy,
                                        bitmap.width, bitmap.height,
                                        SnapConfig(
                                            snap = snapDataState.value,
                                            enabled = snapEnabledState.value,
                                            range = snapRangeScreenPx / t.scale.coerceAtLeast(1e-6f),
                                            edgeInset = max(0, edgeInsetState.value),
                                        ),
                                    )
                                )
                            }
                            else -> {
                                // 框外单指 → 平移整图
                                offset += delta
                            }
                        }
                        change.consume()
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val t = transform()

            drawImage(
                image = image,
                dstOffset = IntOffset(t.cx.roundToInt(), t.cy.roundToInt()),
                dstSize = IntSize(t.dw.roundToInt(), t.dh.roundToInt()),
            )

            val rx = t.cx + cropRect.x * t.scale
            val ry = t.cy + cropRect.y * t.scale
            val rw = cropRect.width * t.scale
            val rh = cropRect.height * t.scale

            // 框外压暗 —— 4 个 rect 拼成环。
            val maskColor = Color(0x80000000)
            val imgRight = t.cx + t.dw
            val imgBottom = t.cy + t.dh
            if (ry > t.cy) {
                drawRect(maskColor, topLeft = Offset(t.cx, t.cy), size = Size(t.dw, ry - t.cy))
            }
            if (ry + rh < imgBottom) {
                drawRect(maskColor, topLeft = Offset(t.cx, ry + rh),
                    size = Size(t.dw, imgBottom - (ry + rh)))
            }
            if (rx > t.cx) {
                drawRect(maskColor, topLeft = Offset(t.cx, ry), size = Size(rx - t.cx, rh))
            }
            if (rx + rw < imgRight) {
                drawRect(maskColor, topLeft = Offset(rx + rw, ry),
                    size = Size(imgRight - (rx + rw), rh))
            }

            // 红框描边
            drawRect(
                color = accentColor,
                topLeft = Offset(rx, ry),
                size = Size(rw, rh),
                style = Stroke(width = strokeWidthPx),
            )

            // 八手柄(白底 + 红描边圆)
            for (pos in handlePositions(rx, ry, rw, rh)) {
                drawCircle(color = Color.White, radius = handleRadiusPx, center = pos)
                drawCircle(color = accentColor, radius = handleRadiusPx, center = pos,
                    style = Stroke(width = strokeWidthPx))
            }
        }
    }
}

// ---- 内部类型 + 工具 ----

private data class ImageTransform(
    val scale: Float,
    val cx: Float,
    val cy: Float,
    val dw: Float,
    val dh: Float,
)

private data class FrameRect(val rx: Float, val ry: Float, val rw: Float, val rh: Float)

private data class SnapConfig(
    val snap: SnapData?,
    val enabled: Boolean,
    val range: Float,
    val edgeInset: Int,
)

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
    if (p.x in f.rx..(f.rx + f.rw) && p.y in f.ry..(f.ry + f.rh)) return Handle.MOVE
    return null
}

private fun distance(a: Offset, b: Offset): Float {
    val dx = a.x - b.x; val dy = a.y - b.y
    return sqrt(dx * dx + dy * dy)
}

private const val MIN_SIZE = 8
private const val INITIAL_CROP_VIEWPORT_FRACTION = 0.72f
private const val MAX_INITIAL_AUTO_ZOOM = 4f

private fun applyHandle(
    start: CropRect,
    handle: Handle,
    dx: Float,
    dy: Float,
    imgW: Int,
    imgH: Int,
    snapConfig: SnapConfig,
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

    if (snapConfig.enabled && snapConfig.snap != null) {
        when (handle) {
            Handle.MOVE -> {
                val xAdj = nearestMoveAdjustment(
                    snap = snapConfig.snap,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    range = snapConfig.range,
                    edgeInset = snapConfig.edgeInset,
                    horizontal = true,
                )
                if (xAdj != null) {
                    left += xAdj
                    right += xAdj
                }
                val yAdj = nearestMoveAdjustment(
                    snap = snapConfig.snap,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    range = snapConfig.range,
                    edgeInset = snapConfig.edgeInset,
                    horizontal = false,
                )
                if (yAdj != null) {
                    top += yAdj
                    bottom += yAdj
                }
            }
            Handle.NW -> {
                left = nearestEdge(snapConfig.snap.rowLeft, left, top, bottom, snapConfig.range, snapConfig.edgeInset)
                top = nearestEdge(snapConfig.snap.colTop, top, left, right, snapConfig.range, snapConfig.edgeInset)
            }
            Handle.N -> top = nearestEdge(snapConfig.snap.colTop, top, left, right, snapConfig.range, snapConfig.edgeInset)
            Handle.NE -> {
                right = nearestEdge(snapConfig.snap.rowRight, right, top, bottom, snapConfig.range, -snapConfig.edgeInset)
                top = nearestEdge(snapConfig.snap.colTop, top, left, right, snapConfig.range, snapConfig.edgeInset)
            }
            Handle.E -> right = nearestEdge(snapConfig.snap.rowRight, right, top, bottom, snapConfig.range, -snapConfig.edgeInset)
            Handle.SE -> {
                right = nearestEdge(snapConfig.snap.rowRight, right, top, bottom, snapConfig.range, -snapConfig.edgeInset)
                bottom = nearestEdge(snapConfig.snap.colBottom, bottom, left, right, snapConfig.range, -snapConfig.edgeInset)
            }
            Handle.S -> bottom = nearestEdge(snapConfig.snap.colBottom, bottom, left, right, snapConfig.range, -snapConfig.edgeInset)
            Handle.SW -> {
                left = nearestEdge(snapConfig.snap.rowLeft, left, top, bottom, snapConfig.range, snapConfig.edgeInset)
                bottom = nearestEdge(snapConfig.snap.colBottom, bottom, left, right, snapConfig.range, -snapConfig.edgeInset)
            }
            Handle.W -> left = nearestEdge(snapConfig.snap.rowLeft, left, top, bottom, snapConfig.range, snapConfig.edgeInset)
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

private fun nearestMoveAdjustment(
    snap: SnapData,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    range: Float,
    edgeInset: Int,
    horizontal: Boolean,
): Float? {
    var best: Float? = null
    fun consider(candidate: Float) {
        if (best == null || abs(candidate) < abs(best!!)) best = candidate
    }
    if (horizontal) {
        val snappedLeft = nearestEdge(snap.rowLeft, left, top, bottom, range, edgeInset)
        if (snappedLeft != left) consider(snappedLeft - left)
        val snappedRight = nearestEdge(snap.rowRight, right, top, bottom, range, -edgeInset)
        if (snappedRight != right) consider(snappedRight - right)
    } else {
        val snappedTop = nearestEdge(snap.colTop, top, left, right, range, edgeInset)
        if (snappedTop != top) consider(snappedTop - top)
        val snappedBottom = nearestEdge(snap.colBottom, bottom, left, right, range, -edgeInset)
        if (snappedBottom != bottom) consider(snappedBottom - bottom)
    }
    return best
}

private fun nearestEdge(
    edges: Array<IntArray>,
    pos: Float,
    lo: Float,
    hi: Float,
    range: Float,
    inset: Int,
): Float {
    val idxLo = floor(lo).toInt().coerceIn(0, edges.size)
    val idxHi = ceil(hi).toInt().coerceIn(0, edges.size)
    var best = pos
    var bestDist = range
    for (i in idxLo until idxHi) {
        val list = edges[i]
        for (edge in list) {
            val snapped = (edge + inset).toFloat()
            val d = abs(pos - snapped)
            if (d < bestDist) {
                bestDist = d
                best = snapped
            }
        }
    }
    return best
}
