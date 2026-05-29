package com.trimshot.core

/**
 * TrimShot 核心裁剪算法 —— Android 端实现。
 *
 * 与 Windows 端 `windows/src-tauri/src/crop.rs` 保持**完全等价的语义**:
 * 同一张图、同一参数,两端裁剪矩形必须一致(dev 文档 §4.1)。
 *
 * 纯函数、纯 Kotlin/JVM,不依赖 Android SDK ——
 * 上层把 Bitmap 像素读成 `IntArray` (ARGB_8888 packed) 后调用本模块。
 */

/** 像素打包工具 —— ARGB_8888(高字节 = A)。JIT 会自动内联,无需 `inline`。 */
internal fun aOf(p: Int): Int = (p ushr 24) and 0xFF
internal fun rOf(p: Int): Int = (p ushr 16) and 0xFF
internal fun gOf(p: Int): Int = (p ushr 8) and 0xFF
internal fun bOf(p: Int): Int = p and 0xFF
internal fun packArgb(a: Int, r: Int, g: Int, b: Int): Int =
    ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

enum class CropMode { SOLID, SMART }

/**
 * 裁剪参数。
 * @param fuzz 容差 0~100,越大越多接近背景色的像素算作留白。
 * @param padding 外扩像素,裁完后向四周保留的边距,>= 0。
 * @param edgeInset 智能识别/吸附时向内容内侧收紧的像素数,>= 0。设为 0 时保持与 Windows 端基础语义一致。
 * @param bgColor 手动指定背景色(ARGB_8888);null 表示自动采样四角。
 * @param mode 裁剪模式。
 */
data class CropParams(
    val fuzz: Float = 12f,
    val padding: Int = 0,
    val edgeInset: Int = 0,
    val bgColor: Int? = null,
    val mode: CropMode = CropMode.SOLID,
)

/** 裁剪矩形(原图像素坐标)。 */
data class CropRect(val x: Int, val y: Int, val width: Int, val height: Int) {
    companion object {
        fun full(w: Int, h: Int): CropRect = CropRect(0, 0, w, h)
    }
}

/**
 * 拖拽吸附数据 —— 每行 / 每列里所有"连续内容段"的边界。
 * 同心方框 / 平行线 / 多段都各自列出,而不是只取最外那条。
 */
data class SnapData(
    /** 长度 = 图高;每行所有内容段的左端点 x */
    val rowLeft: Array<IntArray>,
    /** 长度 = 图高;每行所有内容段的右端点(开区间,= 段尾 x + 1) */
    val rowRight: Array<IntArray>,
    /** 长度 = 图宽;每列所有内容段的上端点 y */
    val colTop: Array<IntArray>,
    /** 长度 = 图宽;每列所有内容段的下端点(开区间) */
    val colBottom: Array<IntArray>,
) {
    companion object {
        fun empty(w: Int, h: Int): SnapData = SnapData(
            rowLeft = Array(h) { IntArray(0) },
            rowRight = Array(h) { IntArray(0) },
            colTop = Array(w) { IntArray(0) },
            colBottom = Array(w) { IntArray(0) },
        )
    }
}

/**
 * 裁剪检测结果。
 *
 * @param detected 是否检测到主体。`false` 时 `rect` 是整图,UI 应提示用户。
 * @param rect 含 padding 的最终裁剪矩形(检测失败时为整图)。
 * @param contentRect 不含 padding 的紧致内容包围盒。
 * @param bgColor 实际采用的背景色(ARGB_8888)。
 * @param snap 拖拽吸附用的逐行 / 逐列内容段边界。
 */
data class CropResult(
    val detected: Boolean,
    val rect: CropRect,
    val contentRect: CropRect,
    val bgColor: Int,
    val snap: SnapData,
)

// =============================================================
// 公开入口
// =============================================================

/**
 * 根据参数检测裁剪矩形。
 *
 * @param pixels ARGB_8888 像素,长度必须 = w * h,行优先。
 */
fun detectCrop(pixels: IntArray, w: Int, h: Int, params: CropParams): CropResult {
    require(pixels.size == w * h) { "pixels.size(${pixels.size}) != w*h($w*$h)" }
    if (w == 0 || h == 0) {
        return CropResult(
            detected = false,
            rect = CropRect.full(w, h),
            contentRect = CropRect.full(w, h),
            bgColor = 0,
            snap = SnapData.empty(w, h),
        )
    }
    return when (params.mode) {
        CropMode.SOLID -> detectSolid(pixels, w, h, params)
        CropMode.SMART -> detectSmart(pixels, w, h, params)
    }
}

// =============================================================
// 模式 A:纯色 / 透明留白裁剪
// =============================================================

private fun detectSolid(pixels: IntArray, w: Int, h: Int, params: CropParams): CropResult {
    val bg = params.bgColor ?: inferBackground(pixels, w, h)
    val fuzz = params.fuzz.coerceIn(0f, 100f)

    val mask = BooleanArray(w * h)
    for (i in 0 until w * h) {
        if (!isBackground(pixels[i], bg, fuzz)) mask[i] = true
    }

    val bbox = dominantBbox(mask, w, h)
    val snap = snapData(mask, w, h, bbox)
    return if (bbox != null) {
        finalize(w, h, true, bbox.minX, bbox.minY, bbox.maxX, bbox.maxY, params.padding, 0, bg, snap)
    } else {
        finalize(w, h, false, 0, 0, 0, 0, params.padding, 0, bg, snap)
    }
}

// =============================================================
// 模式 B:Sobel 梯度 + 3×3 膨胀 + 连通域
// =============================================================

private fun detectSmart(pixels: IntArray, w: Int, h: Int, params: CropParams): CropResult {
    if (w < 3 || h < 3) return detectSolid(pixels, w, h, params)
    val bg = params.bgColor ?: inferBackground(pixels, w, h)
    val fuzz = params.fuzz.coerceIn(0f, 100f)
    val threshold = 8f + fuzz / 100f * 120f

    // 灰度(透明处 alpha 衰减归 0)。
    val lum = FloatArray(w * h)
    for (idx in 0 until w * h) {
        val p = pixels[idx]
        val a = aOf(p) / 255f
        lum[idx] = (0.299f * rOf(p) + 0.587f * gOf(p) + 0.114f * bOf(p)) * a
    }
    fun at(x: Int, y: Int): Float = lum[y * w + x]

    // Sobel 边缘掩码 —— 跳过最外一圈像素。
    val edges = BooleanArray(w * h)
    for (y in 1 until h - 1) {
        for (x in 1 until w - 1) {
            val gx = (at(x + 1, y - 1) + 2f * at(x + 1, y) + at(x + 1, y + 1)) -
                (at(x - 1, y - 1) + 2f * at(x - 1, y) + at(x - 1, y + 1))
            val gy = (at(x - 1, y + 1) + 2f * at(x, y + 1) + at(x + 1, y + 1)) -
                (at(x - 1, y - 1) + 2f * at(x, y - 1) + at(x + 1, y - 1))
            val mag = kotlin.math.sqrt(gx * gx + gy * gy)
            if (mag > threshold) edges[y * w + x] = true
        }
    }

    // 3×3 形态学膨胀:把稀疏边缘连成片,让连通域分析能识别"主体轮廓 + 纹理"为一块。
    val mask = dilate3x3(edges, w, h)

    val bbox = dominantBbox(mask, w, h)
    val snap = snapData(mask, w, h, bbox)
    return if (bbox != null) {
        finalize(
            w, h, true,
            bbox.minX, bbox.minY, bbox.maxX, bbox.maxY,
            params.padding, params.edgeInset, bg, snap,
        )
    } else {
        finalize(w, h, false, 0, 0, 0, 0, params.padding, params.edgeInset, bg, snap)
    }
}

// =============================================================
// 共用辅助
// =============================================================

private data class Bbox(val minX: Int, val minY: Int, val maxX: Int, val maxY: Int)

/** 由内容包围盒 + padding 组装最终结果。 */
@Suppress("LongParameterList")
private fun finalize(
    w: Int, h: Int, found: Boolean,
    minX: Int, minY: Int, maxX: Int, maxY: Int,
    padding: Int, edgeInset: Int, bg: Int, snap: SnapData,
): CropResult {
    if (!found) {
        return CropResult(
            detected = false,
            rect = CropRect.full(w, h),
            contentRect = CropRect.full(w, h),
            bgColor = bg,
            snap = snap,
        )
    }
    val content = CropRect(x = minX, y = minY, width = maxX - minX + 1, height = maxY - minY + 1)
    val inset = edgeInset.coerceAtLeast(0)
    val insetX = inset.coerceAtMost((maxX - minX).coerceAtLeast(0) / 2)
    val insetY = inset.coerceAtMost((maxY - minY).coerceAtLeast(0) / 2)
    val innerLeft = minX + insetX
    val innerTop = minY + insetY
    val innerRight = maxX - insetX
    val innerBottom = maxY - insetY
    val left = (innerLeft - padding).coerceAtLeast(0)
    val top = (innerTop - padding).coerceAtLeast(0)
    val right = (innerRight + padding).coerceAtMost(w - 1)
    val bottom = (innerBottom + padding).coerceAtMost(h - 1)
    val rect = CropRect(x = left, y = top, width = right - left + 1, height = bottom - top + 1)
    return CropResult(true, rect, content, bg, snap)
}

/**
 * 连通域分析:用并查集对掩码做 8 连通标注,取面积最大的连通域作主体,
 * 再合并面积 ≥ 主体一半的其它连通域(应对多块对等主体)。
 *
 * 远小于主体的孤岛(水印、角标、孤立噪点)被自动丢弃。
 * 返回 null 表示掩码全空。
 */
private fun dominantBbox(mask: BooleanArray, w: Int, h: Int): Bbox? {
    val n = w * h
    if (n == 0) return null

    val parent = IntArray(n) { it }
    fun find(start: Int): Int {
        var i = start
        while (parent[i] != i) {
            parent[i] = parent[parent[i]] // 路径减半
            i = parent[i]
        }
        return i
    }
    fun union(a: Int, b: Int) {
        val ra = find(a); val rb = find(b)
        if (ra != rb) {
            // 小索引作根 —— 结果与遍历顺序无关,稳定可测。
            if (ra < rb) parent[rb] = ra else parent[ra] = rb
        }
    }

    // 逐像素扫描,只与"已访问过"的邻居(左、上、左上、右上)合并 —— 8 连通。
    for (y in 0 until h) {
        for (x in 0 until w) {
            val idx = y * w + x
            if (!mask[idx]) continue
            if (x > 0 && mask[idx - 1]) union(idx, idx - 1)
            if (y > 0) {
                val up = idx - w
                if (mask[up]) union(idx, up)
                if (x > 0 && mask[up - 1]) union(idx, up - 1)
                if (x + 1 < w && mask[up + 1]) union(idx, up + 1)
            }
        }
    }

    // 按根聚合 (area, minX, minY, maxX, maxY)。
    val comps = HashMap<Int, IntArray>()
    for (y in 0 until h) {
        for (x in 0 until w) {
            val idx = y * w + x
            if (!mask[idx]) continue
            val root = find(idx)
            val e = comps.getOrPut(root) { intArrayOf(0, x, y, x, y) }
            e[0] += 1
            if (x < e[1]) e[1] = x
            if (y < e[2]) e[2] = y
            if (x > e[3]) e[3] = x
            if (y > e[4]) e[4] = y
        }
    }
    if (comps.isEmpty()) return null
    val maxArea = comps.values.maxOf { it[0] }
    val keep = kotlin.math.ceil(maxArea * 0.5).toInt()

    var minX = Int.MAX_VALUE; var minY = Int.MAX_VALUE
    var maxX = 0; var maxY = 0
    for (c in comps.values) {
        if (c[0] >= keep) {
            if (c[1] < minX) minX = c[1]
            if (c[2] < minY) minY = c[2]
            if (c[3] > maxX) maxX = c[3]
            if (c[4] > maxY) maxY = c[4]
        }
    }
    return Bbox(minX, minY, maxX, maxY)
}

/**
 * 由掩码与主体包围盒生成每行 / 每列里所有内容段的左右(上下)边界 —— 拖拽吸附用。
 * 只扫描 bbox 范围内的 mask 像素;主体外的小孤岛已被 dominantBbox 排除。
 */
private fun snapData(mask: BooleanArray, w: Int, h: Int, bbox: Bbox?): SnapData {
    val rowLeft = Array(h) { IntArray(0) }
    val rowRight = Array(h) { IntArray(0) }
    val colTop = Array(w) { IntArray(0) }
    val colBottom = Array(w) { IntArray(0) }
    if (bbox == null) return SnapData(rowLeft, rowRight, colTop, colBottom)

    val (loX, loY, hiX, hiY) = listOf(bbox.minX, bbox.minY, bbox.maxX, bbox.maxY)

    // 逐行扫描:每段连续 true 的起点 / 终点(开区间)都记下来。
    for (y in loY..hiY) {
        val left = ArrayList<Int>()
        val right = ArrayList<Int>()
        var inRun = false
        var runStart = 0
        val rowOff = y * w
        for (x in loX..hiX) {
            val on = mask[rowOff + x]
            if (on && !inRun) {
                inRun = true
                runStart = x
            } else if (!on && inRun) {
                inRun = false
                left.add(runStart)
                right.add(x)
            }
        }
        if (inRun) {
            left.add(runStart)
            right.add(hiX + 1)
        }
        rowLeft[y] = left.toIntArray()
        rowRight[y] = right.toIntArray()
    }

    // 逐列扫描,同理。
    for (x in loX..hiX) {
        val top = ArrayList<Int>()
        val bottom = ArrayList<Int>()
        var inRun = false
        var runStart = 0
        for (y in loY..hiY) {
            val on = mask[y * w + x]
            if (on && !inRun) {
                inRun = true
                runStart = y
            } else if (!on && inRun) {
                inRun = false
                top.add(runStart)
                bottom.add(y)
            }
        }
        if (inRun) {
            top.add(runStart)
            bottom.add(hiY + 1)
        }
        colTop[x] = top.toIntArray()
        colBottom[x] = bottom.toIntArray()
    }
    return SnapData(rowLeft, rowRight, colTop, colBottom)
}

/**
 * 3×3 形态学膨胀:任一 3×3 邻域内有 true → 中心点 true。
 */
private fun dilate3x3(mask: BooleanArray, w: Int, h: Int): BooleanArray {
    val out = BooleanArray(w * h)
    for (y in 0 until h) {
        for (x in 0 until w) {
            var hit = false
            sweep@ for (dy in -1..1) {
                val ny = y + dy
                if (ny < 0 || ny >= h) continue
                for (dx in -1..1) {
                    val nx = x + dx
                    if (nx < 0 || nx >= w) continue
                    if (mask[ny * w + nx]) {
                        hit = true
                        break@sweep
                    }
                }
            }
            if (hit) out[y * w + x] = true
        }
    }
    return out
}

/**
 * 对四个角各取一小块采样,推断背景色:
 *  - 四角多为透明 → 背景判定为透明 (a=0)。
 *  - 否则按 RGBA 高 4 位量化分桶取众数,返回该桶平均色。
 */
private fun inferBackground(pixels: IntArray, w: Int, h: Int): Int {
    val sw = minOf(5, w)
    val sh = minOf(5, h)
    val corners = arrayOf(
        intArrayOf(0, 0),
        intArrayOf(w - sw, 0),
        intArrayOf(0, h - sh),
        intArrayOf(w - sw, h - sh),
    )

    val buckets = HashMap<Int, LongArray>() // key -> [sumR,sumG,sumB,sumA,count]
    var transparent = 0
    var total = 0

    for ((cx, cy) in corners) {
        for (dy in 0 until sh) {
            for (dx in 0 until sw) {
                val p = pixels[(cy + dy) * w + (cx + dx)]
                total++
                val a = aOf(p); val r = rOf(p); val g = gOf(p); val b = bOf(p)
                if (a == 0) transparent++
                // 高 4 位量化 key,与 Rust 端一致。
                val key = ((r and 0xF0) shl 24) or
                    ((g and 0xF0) shl 16) or
                    ((b and 0xF0) shl 8) or
                    (a and 0xF0)
                val e = buckets.getOrPut(key) { LongArray(5) }
                e[0] += r; e[1] += g; e[2] += b; e[3] += a; e[4] += 1
            }
        }
    }

    if (total > 0 && transparent * 2 >= total) return 0 // 透明背景
    val best = buckets.values.maxByOrNull { it[4] } ?: return packArgb(255, 255, 255, 255)
    val c = best[4]
    return packArgb(
        a = (best[3] / c).toInt(),
        r = (best[0] / c).toInt(),
        g = (best[1] / c).toInt(),
        b = (best[2] / c).toInt(),
    )
}

/** 判定单个像素是否属于背景(留白)。 */
private fun isBackground(px: Int, bg: Int, fuzz: Float): Boolean {
    val pa = aOf(px)
    if (pa == 0) return true
    // 背景本身透明:按 alpha 判,alpha 越低越像留白。
    if (aOf(bg) == 0) {
        val alphaThresh = (fuzz / 100f * 255f + 0.5f).toInt()
        return pa <= alphaThresh
    }
    // 彩色背景:RGB 各通道差的最大值(切比雪夫距离),归一化到 0~100。
    val dr = kotlin.math.abs(rOf(px) - rOf(bg))
    val dg = kotlin.math.abs(gOf(px) - gOf(bg))
    val db = kotlin.math.abs(bOf(px) - bOf(bg))
    val dist = maxOf(dr, dg, db) / 255f * 100f
    return dist <= fuzz
}
