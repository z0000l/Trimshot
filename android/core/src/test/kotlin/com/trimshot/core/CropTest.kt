package com.trimshot.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 与 windows/src-tauri/src/crop.rs 的 #[cfg(test)] mod tests 一一对应,
 * 保证两端同图同参 → 同样的 CropRect。
 */
class CropTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int) =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    private val WHITE = argb(255, 255, 255, 255)
    private val BLACK = argb(255, 0, 0, 0)
    private val TRANS = 0

    /** 构造 w×h 图:先填 bg,再在 (rx, ry, rw, rh) 画 fg 实心矩形。 */
    private fun imgWithRect(w: Int, h: Int, bg: Int, rx: Int, ry: Int, rw: Int, rh: Int, fg: Int): IntArray {
        val px = IntArray(w * h) { bg }
        for (y in ry until ry + rh) {
            for (x in rx until rx + rw) px[y * w + x] = fg
        }
        return px
    }

    private fun solid(fuzz: Float, padding: Int) =
        CropParams(fuzz = fuzz, padding = padding, bgColor = null, mode = CropMode.SOLID)

    @Test fun `detects black square on white`() {
        val img = imgWithRect(100, 100, WHITE, 40, 40, 20, 20, BLACK)
        val r = detectCrop(img, 100, 100, solid(10f, 0))
        assertTrue(r.detected)
        assertEquals(CropRect(40, 40, 20, 20), r.rect)
        assertEquals(CropRect(40, 40, 20, 20), r.contentRect)
    }

    @Test fun `infers white background`() {
        val img = imgWithRect(80, 80, WHITE, 30, 30, 10, 10, argb(255, 10, 20, 30))
        val r = detectCrop(img, 80, 80, solid(10f, 0))
        assertEquals(WHITE, r.bgColor)
    }

    @Test fun `padding expands rect`() {
        val img = imgWithRect(100, 100, WHITE, 40, 40, 20, 20, BLACK)
        val r = detectCrop(img, 100, 100, solid(10f, 5))
        assertEquals(CropRect(35, 35, 30, 30), r.rect)
        // content_rect 不含 padding
        assertEquals(CropRect(40, 40, 20, 20), r.contentRect)
    }

    @Test fun `padding clamped to bounds`() {
        val img = imgWithRect(60, 60, WHITE, 25, 25, 10, 10, BLACK)
        val r = detectCrop(img, 60, 60, solid(10f, 999))
        assertEquals(CropRect(0, 0, 60, 60), r.rect)
    }

    @Test fun `all background reports not detected`() {
        val img = IntArray(50 * 50) { WHITE }
        val r = detectCrop(img, 50, 50, solid(10f, 0))
        assertFalse(r.detected)
        assertEquals(CropRect(0, 0, 50, 50), r.rect)
    }

    @Test fun `transparent background detected`() {
        val img = imgWithRect(64, 64, TRANS, 20, 16, 24, 32, argb(255, 200, 120, 40))
        val r = detectCrop(img, 64, 64, solid(10f, 0))
        assertTrue(r.detected)
        assertEquals(TRANS, r.bgColor)
        assertEquals(CropRect(20, 16, 24, 32), r.rect)
    }

    @Test fun `fuzz controls tolerance`() {
        // 背景白,主体浅灰 [250,250,250](差约 2%)
        val img = imgWithRect(40, 40, WHITE, 10, 10, 20, 20, argb(255, 250, 250, 250))
        // fuzz=0:浅灰算内容
        val r0 = detectCrop(img, 40, 40, solid(0f, 0))
        assertTrue(r0.detected)
        assertEquals(CropRect(10, 10, 20, 20), r0.contentRect)
        // fuzz=5:浅灰落入容差 → 全是背景
        val r5 = detectCrop(img, 40, 40, solid(5f, 0))
        assertFalse(r5.detected)
    }

    @Test fun `content touching edge`() {
        val img = imgWithRect(50, 50, WHITE, 0, 0, 20, 20, BLACK)
        val r = detectCrop(img, 50, 50, solid(10f, 0))
        assertTrue(r.detected)
        assertEquals(CropRect(0, 0, 20, 20), r.rect)
    }

    @Test fun `manual bg color overrides sampling`() {
        // 背景红,主体白。手动指定背景=红 → 裁出白色主体。
        val red = argb(255, 220, 30, 30)
        val img = imgWithRect(60, 60, red, 20, 20, 15, 15, WHITE)
        val r = detectCrop(img, 60, 60, solid(12f, 0).copy(bgColor = red))
        assertTrue(r.detected)
        assertEquals(CropRect(20, 20, 15, 15), r.contentRect)
    }

    @Test fun `smart mode detects subject on gradient`() {
        // 水平渐变背景 + 高对比棋盘格主体:纯色模式难,智能模式应框出。
        val w = 80; val h = 80
        val img = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v = (x * 2).coerceAtMost(255)
                img[y * w + x] = argb(255, v, v, v)
            }
        }
        for (y in 30 until 50) {
            for (x in 30 until 50) {
                img[y * w + x] = if ((x + y) % 2 == 0) argb(255, 255, 0, 0) else argb(255, 0, 0, 255)
            }
        }
        val r = detectCrop(img, w, h, CropParams(fuzz = 30f, padding = 0, mode = CropMode.SMART))
        assertTrue(r.detected)
        val cr = r.contentRect
        // 包围盒应落在棋盘格主体 (30..50) 附近
        assertTrue("x=${cr.x}", cr.x in 25..35)
        assertTrue("y=${cr.y}", cr.y in 25..35)
        assertTrue("${cr.width}x${cr.height}", cr.width >= 14 && cr.height >= 14)
    }

    @Test fun `smart edge inset tightens crop rect without changing content rect`() {
        val w = 100; val h = 100
        val img = imgWithRect(w, h, WHITE, 30, 30, 40, 40, BLACK)
        val r = detectCrop(
            img,
            w,
            h,
            CropParams(fuzz = 12f, padding = 0, edgeInset = 4, mode = CropMode.SMART),
        )
        assertTrue(r.detected)
        assertTrue("x ${r.rect.x} should be inside content ${r.contentRect.x}", r.rect.x > r.contentRect.x)
        assertTrue("y ${r.rect.y} should be inside content ${r.contentRect.y}", r.rect.y > r.contentRect.y)
        assertTrue("width ${r.rect.width} should be tighter than ${r.contentRect.width}", r.rect.width < r.contentRect.width)
        assertTrue("height ${r.rect.height} should be tighter than ${r.contentRect.height}", r.rect.height < r.contentRect.height)
    }

    @Test fun `zero sized image is safe`() {
        val r = detectCrop(IntArray(0), 0, 0, solid(10f, 0))
        assertFalse(r.detected)
    }

    @Test fun `picks main subject over far small island`() {
        // 200×200 白底:左上一个大主体 (10..90 × 10..90),右下角一个远处小孤岛 (180..192 × 180..192)。
        // 朴素包围盒会把两者连同中间一大片留白一起框住;连通域分析应只保留大主体。
        val w = 200; val h = 200
        val img = IntArray(w * h) { WHITE }
        for (y in 10 until 90) for (x in 10 until 90) img[y * w + x] = BLACK
        for (y in 180 until 192) for (x in 180 until 192) img[y * w + x] = BLACK
        val r = detectCrop(img, w, h, solid(10f, 0))
        assertTrue(r.detected)
        assertEquals(CropRect(10, 10, 80, 80), r.contentRect)
    }

    @Test fun `keeps comparable islands`() {
        // 两块面积相当的内容(并排图标 / 多行文字场景)应一起保留为联合包围盒。
        val w = 200; val h = 120
        val img = IntArray(w * h) { WHITE }
        for (y in 20 until 60) for (x in 20 until 70) img[y * w + x] = BLACK
        for (y in 20 until 60) for (x in 130 until 180) img[y * w + x] = BLACK
        val r = detectCrop(img, w, h, solid(10f, 0))
        assertTrue(r.detected)
        assertEquals(CropRect(20, 20, 160, 40), r.contentRect)
    }

    @Test fun `snap data records subject edges`() {
        // 80×80 白底,中间画 30..50 × 30..50 黑方块(填充)。
        val img = imgWithRect(80, 80, WHITE, 30, 30, 20, 20, BLACK)
        val r = detectCrop(img, 80, 80, solid(10f, 0))
        assertTrue(r.detected)
        // 一个填充矩形 → 每行 / 列只有 1 段内容。
        assertArrayEquals(intArrayOf(30), r.snap.rowLeft[40])
        assertArrayEquals(intArrayOf(50), r.snap.rowRight[40]) // 开区间
        assertArrayEquals(intArrayOf(30), r.snap.colTop[40])
        assertArrayEquals(intArrayOf(50), r.snap.colBottom[40])
        // 主体外的行 / 列:空表。
        assertEquals(0, r.snap.rowLeft[0].size)
        assertEquals(0, r.snap.rowRight[0].size)
        assertEquals(0, r.snap.colTop[0].size)
        assertEquals(0, r.snap.colBottom[0].size)
    }

    @Test fun `snap data captures all concentric edges`() {
        // 100×100 白底,三个同心方框(只画 1px 轮廓):外 20..80,中 35..65,内 45..55。
        val w = 100; val h = 100
        val img = IntArray(w * h) { WHITE }
        val frames = listOf(20 to 80, 35 to 65, 45 to 55)
        for ((lo, hi) in frames) {
            for (v in lo..hi) {
                img[lo * w + v] = BLACK // 上
                img[hi * w + v] = BLACK // 下
                img[v * w + lo] = BLACK // 左
                img[v * w + hi] = BLACK // 右
            }
        }
        val r = detectCrop(img, w, h, solid(10f, 0))
        assertTrue(r.detected)
        // 行 y=50 穿过三个方框的左右各 1 个像素 = 6 段;左边界应含全部 6 个。
        val left = r.snap.rowLeft[50].toList()
        for (expected in listOf(20, 35, 45, 55, 65, 80)) {
            assertTrue(
                "rowLeft[50] 应含 $expected(同心方框边),实际 $left",
                left.contains(expected),
            )
        }
    }
}
