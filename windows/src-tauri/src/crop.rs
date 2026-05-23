//! TrimShot 核心裁剪算法。
//!
//! 两端(Windows / Android)实现同一套语义:同一张图、同一参数,
//! 裁剪矩形必须一致。本模块为纯函数,不依赖 Tauri,可独立单测。

use image::RgbaImage;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

/// 裁剪模式。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum CropMode {
    /// 模式 A:纯色 / 透明留白裁剪。
    #[default]
    Solid,
    /// 模式 B:基于梯度的智能主体识别。
    Smart,
}

/// 裁剪参数(两端一致暴露)。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CropParams {
    /// 容差,0~100。越大,越多接近背景色的像素被视为留白。
    pub fuzz: f32,
    /// 外扩像素,裁剪后向四周保留的边距,>= 0。
    pub padding: u32,
    /// 手动指定背景色 `[r, g, b, a]`;为 `None` 时自动采样四角。
    pub bg_color: Option<[u8; 4]>,
    /// 裁剪模式。
    #[serde(default)]
    pub mode: CropMode,
}

impl Default for CropParams {
    fn default() -> Self {
        Self {
            fuzz: 12.0,
            padding: 0,
            bg_color: None,
            mode: CropMode::Solid,
        }
    }
}

/// 裁剪矩形,坐标基于原图像素。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct CropRect {
    pub x: u32,
    pub y: u32,
    pub width: u32,
    pub height: u32,
}

impl CropRect {
    /// 整图矩形。
    fn full(w: u32, h: u32) -> Self {
        Self { x: 0, y: 0, width: w, height: h }
    }
}

/// 拖拽吸附用的逐行 / 逐列内容段边界。
///
/// 每行 / 每列里所有"连续内容段"的左右(上下)边都记录下来 —— 同心几个
/// 方框 / 多条平行线都能被识别为独立可贴的边,而不只贴最外那条。
/// 仅在 [`dominant_bbox`] 选出的主体范围内统计,远处的小孤岛不会污染数据。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SnapData {
    /// 长度 = 图高;每行所有内容段的左边界(端点像素 x)
    pub row_left: Vec<Vec<u32>>,
    /// 长度 = 图高;每行所有内容段的右边界(开区间,= 段尾像素 x + 1)
    pub row_right: Vec<Vec<u32>>,
    /// 长度 = 图宽;每列所有内容段的上边界
    pub col_top: Vec<Vec<u32>>,
    /// 长度 = 图宽;每列所有内容段的下边界(开区间)
    pub col_bottom: Vec<Vec<u32>>,
}

impl SnapData {
    fn empty(w: u32, h: u32) -> Self {
        Self {
            row_left: vec![Vec::new(); h as usize],
            row_right: vec![Vec::new(); h as usize],
            col_top: vec![Vec::new(); w as usize],
            col_bottom: vec![Vec::new(); w as usize],
        }
    }
}

/// 裁剪检测结果。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CropResult {
    /// 是否检测到主体。`false` 时 `rect` 为整图,UI 应提示用户。
    pub detected: bool,
    /// 含 padding 的最终裁剪矩形(检测失败时为整图)。
    pub rect: CropRect,
    /// 不含 padding 的紧致内容包围盒(供信息展示)。
    pub content_rect: CropRect,
    /// 实际采用的背景色 `[r, g, b, a]`。
    pub bg_color: [u8; 4],
    /// 拖拽吸附用的逐行 / 逐列有效像素边界。
    pub snap: SnapData,
}

/// 入口:根据参数检测裁剪矩形。
pub fn detect_crop(img: &RgbaImage, params: &CropParams) -> CropResult {
    let (w, h) = img.dimensions();
    if w == 0 || h == 0 {
        return CropResult {
            detected: false,
            rect: CropRect::full(w, h),
            content_rect: CropRect::full(w, h),
            bg_color: [0, 0, 0, 0],
            snap: SnapData::empty(w, h),
        };
    }
    match params.mode {
        CropMode::Solid => detect_solid(img, params),
        CropMode::Smart => detect_smart(img, params),
    }
}

/// 模式 A:纯色 / 透明留白裁剪。
fn detect_solid(img: &RgbaImage, params: &CropParams) -> CropResult {
    let (w, h) = img.dimensions();
    let bg = params.bg_color.unwrap_or_else(|| infer_background(img));
    let fuzz = params.fuzz.clamp(0.0, 100.0);
    let buf = img.as_raw();
    let wi = w as usize;
    let hi = h as usize;

    // 内容掩码:与背景色差异超过容差的像素为 true。
    let mut mask = vec![false; wi * hi];
    for y in 0..hi {
        let row = y * wi * 4;
        for x in 0..wi {
            let i = row + x * 4;
            let px = [buf[i], buf[i + 1], buf[i + 2], buf[i + 3]];
            if !is_background(px, bg, fuzz) {
                mask[y * wi + x] = true;
            }
        }
    }

    // 连通域分析:只取"主体",丢弃远处的小孤岛(水印 / 角标 / 孤立噪点)。
    let bbox = dominant_bbox(&mask, wi, hi);
    let snap = snap_data(&mask, wi, hi, bbox);
    match bbox {
        Some((min_x, min_y, max_x, max_y)) => {
            finalize(w, h, true, min_x, min_y, max_x, max_y, params.padding, bg, snap)
        }
        None => finalize(w, h, false, 0, 0, 0, 0, params.padding, bg, snap),
    }
}

/// 模式 B:基于灰度梯度幅值(Sobel)的智能主体识别 —— 基础版。
///
/// 适用于背景含渐变、轻微噪点的场景:平坦区域梯度近 0,
/// 主体边缘/纹理梯度高。后续里程碑可叠加形态学去噪与连通域分析。
fn detect_smart(img: &RgbaImage, params: &CropParams) -> CropResult {
    let (w, h) = img.dimensions();
    let bg = params.bg_color.unwrap_or_else(|| infer_background(img));
    // 太小的图无法做 3×3 卷积,退回纯色模式。
    if w < 3 || h < 3 {
        return detect_solid(img, params);
    }
    let fuzz = params.fuzz.clamp(0.0, 100.0);
    // fuzz 越大,梯度阈值越高,裁得越多(与纯色模式语义一致)。
    let threshold = 8.0 + fuzz / 100.0 * 120.0;

    let buf = img.as_raw();
    let wi = w as usize;
    let hi = h as usize;

    // 预计算灰度:透明处按 alpha 衰减归 0,使其计入留白。
    let mut lum = vec![0f32; wi * hi];
    for idx in 0..(wi * hi) {
        let i = idx * 4;
        let a = buf[i + 3] as f32 / 255.0;
        let r = buf[i] as f32;
        let g = buf[i + 1] as f32;
        let b = buf[i + 2] as f32;
        lum[idx] = (0.299 * r + 0.587 * g + 0.114 * b) * a;
    }
    let at = |x: usize, y: usize| -> f32 { lum[y * wi + x] };

    // Sobel 边缘掩码 —— 跳过最外一圈像素(无完整 3×3 邻域)。
    let mut edges = vec![false; wi * hi];
    for y in 1..(hi - 1) {
        for x in 1..(wi - 1) {
            let gx = (at(x + 1, y - 1) + 2.0 * at(x + 1, y) + at(x + 1, y + 1))
                - (at(x - 1, y - 1) + 2.0 * at(x - 1, y) + at(x - 1, y + 1));
            let gy = (at(x - 1, y + 1) + 2.0 * at(x, y + 1) + at(x + 1, y + 1))
                - (at(x - 1, y - 1) + 2.0 * at(x, y - 1) + at(x + 1, y - 1));
            let mag = (gx * gx + gy * gy).sqrt();
            if mag > threshold {
                edges[y * wi + x] = true;
            }
        }
    }

    // 形态学膨胀(3×3):缝合 Sobel 输出里断开的边缘片段,
    // 让连通域分析能把主体的轮廓 + 内部纹理识别为一整块。
    let mask = dilate_3x3(&edges, wi, hi);

    // 与模式 A 共用主体取舍:面积最大的连通域是主体,远处小孤岛丢弃。
    let bbox = dominant_bbox(&mask, wi, hi);
    let snap = snap_data(&mask, wi, hi, bbox);
    match bbox {
        Some((min_x, min_y, max_x, max_y)) => {
            finalize(w, h, true, min_x, min_y, max_x, max_y, params.padding, bg, snap)
        }
        None => finalize(w, h, false, 0, 0, 0, 0, params.padding, bg, snap),
    }
}

/// 由内容包围盒 + padding 组装最终结果。
#[allow(clippy::too_many_arguments)]
fn finalize(
    w: u32,
    h: u32,
    found: bool,
    min_x: u32,
    min_y: u32,
    max_x: u32,
    max_y: u32,
    padding: u32,
    bg: [u8; 4],
    snap: SnapData,
) -> CropResult {
    if !found {
        return CropResult {
            detected: false,
            rect: CropRect::full(w, h),
            content_rect: CropRect::full(w, h),
            bg_color: bg,
            snap,
        };
    }
    // 紧致内容包围盒(min/max 均为含端点像素索引)。
    let content = CropRect {
        x: min_x,
        y: min_y,
        width: max_x - min_x + 1,
        height: max_y - min_y + 1,
    };
    // 外扩 padding 并钳制到图像边界。
    let left = min_x.saturating_sub(padding);
    let top = min_y.saturating_sub(padding);
    let right = max_x.saturating_add(padding).min(w - 1);
    let bottom = max_y.saturating_add(padding).min(h - 1);
    let rect = CropRect {
        x: left,
        y: top,
        width: right - left + 1,
        height: bottom - top + 1,
    };
    CropResult {
        detected: true,
        rect,
        content_rect: content,
        bg_color: bg,
        snap,
    }
}

/// 连通域分析:从内容掩码中挑出"主体",返回其紧致包围盒。
///
/// 解决"多座内容孤岛"问题 —— 一张图里若有彼此远离的多块内容
/// (例如居中的表情包 + 底部一条红色按钮 / 角落水印),朴素的"全图
/// 非背景像素包围盒"会把它们连同中间一大片留白一起框住,结果四不像。
///
/// 做法:
/// 1. 用并查集对掩码做 8 连通域标注;
/// 2. 取面积最大的连通域为主体;
/// 3. 再合并面积达到主体一半及以上的其它连通域
///    (应对"多块对等主体",如并排图标、多行文字);
/// 4. 返回被选中连通域的联合包围盒。
///
/// 远小于主体的孤岛(水印、角标、孤立噪点)被自动丢弃。
/// 返回 `None` 表示掩码全空 —— 没有任何内容。
fn dominant_bbox(mask: &[bool], w: usize, h: usize) -> Option<(u32, u32, u32, u32)> {
    let n = w * h;
    if n == 0 {
        return None;
    }

    // 并查集:每个像素一个节点,合并相邻的内容像素。
    fn find(parent: &mut [u32], mut i: u32) -> u32 {
        while parent[i as usize] != i {
            let grand = parent[parent[i as usize] as usize];
            parent[i as usize] = grand; // 路径减半
            i = grand;
        }
        i
    }
    fn union(parent: &mut [u32], a: u32, b: u32) {
        let ra = find(parent, a);
        let rb = find(parent, b);
        if ra != rb {
            // 小索引作根 —— 结果与遍历顺序无关,稳定可测。
            if ra < rb {
                parent[rb as usize] = ra;
            } else {
                parent[ra as usize] = rb;
            }
        }
    }

    let mut parent: Vec<u32> = (0..n as u32).collect();

    // 逐像素扫描,只与"已访问过"的邻居(左、上、左上、右上)合并 —— 8 连通。
    for y in 0..h {
        for x in 0..w {
            let idx = y * w + x;
            if !mask[idx] {
                continue;
            }
            let cur = idx as u32;
            if x > 0 && mask[idx - 1] {
                union(&mut parent, cur, (idx - 1) as u32);
            }
            if y > 0 {
                let up = idx - w;
                if mask[up] {
                    union(&mut parent, cur, up as u32);
                }
                if x > 0 && mask[up - 1] {
                    union(&mut parent, cur, (up - 1) as u32);
                }
                if x + 1 < w && mask[up + 1] {
                    union(&mut parent, cur, (up + 1) as u32);
                }
            }
        }
    }

    // 按根聚合:(面积, min_x, min_y, max_x, max_y)。
    let mut comps: HashMap<u32, (u32, u32, u32, u32, u32)> = HashMap::new();
    for y in 0..h {
        for x in 0..w {
            let idx = y * w + x;
            if !mask[idx] {
                continue;
            }
            let root = find(&mut parent, idx as u32);
            let xu = x as u32;
            let yu = y as u32;
            let e = comps.entry(root).or_insert((0, xu, yu, xu, yu));
            e.0 += 1;
            e.1 = e.1.min(xu);
            e.2 = e.2.min(yu);
            e.3 = e.3.max(xu);
            e.4 = e.4.max(yu);
        }
    }

    let max_area = comps.values().map(|c| c.0).max()?;
    // 合并面积 ≥ 主体一半的连通域;更小的孤岛丢弃。
    let keep = ((max_area as f32) * 0.5).ceil() as u32;
    let mut min_x = u32::MAX;
    let mut min_y = u32::MAX;
    let mut max_x = 0u32;
    let mut max_y = 0u32;
    for c in comps.values() {
        if c.0 >= keep {
            min_x = min_x.min(c.1);
            min_y = min_y.min(c.2);
            max_x = max_x.max(c.3);
            max_y = max_y.max(c.4);
        }
    }
    Some((min_x, min_y, max_x, max_y))
}

/// 由掩码与主体包围盒生成"每行 / 每列里所有内容段的左右(上下)边界" —— 拖拽吸附用。
///
/// 只扫描 bbox 范围内的 mask 像素;主体外的小孤岛已被 [`dominant_bbox`] 排除。
/// bbox = None(无内容)时返回全空表。
fn snap_data(mask: &[bool], w: usize, h: usize, bbox: Option<(u32, u32, u32, u32)>) -> SnapData {
    let mut row_left: Vec<Vec<u32>> = vec![Vec::new(); h];
    let mut row_right: Vec<Vec<u32>> = vec![Vec::new(); h];
    let mut col_top: Vec<Vec<u32>> = vec![Vec::new(); w];
    let mut col_bottom: Vec<Vec<u32>> = vec![Vec::new(); w];

    let Some((min_x, min_y, max_x, max_y)) = bbox else {
        return SnapData { row_left, row_right, col_top, col_bottom };
    };
    let lo_x = min_x as usize;
    let hi_x = max_x as usize;
    let lo_y = min_y as usize;
    let hi_y = max_y as usize;

    // 逐行扫描:把每段连续 true 的起点 / 终点(开区间)都记下来。
    for y in lo_y..=hi_y {
        let row_off = y * w;
        let mut in_run = false;
        let mut run_start = 0u32;
        for x in lo_x..=hi_x {
            let on = mask[row_off + x];
            if on && !in_run {
                in_run = true;
                run_start = x as u32;
            } else if !on && in_run {
                in_run = false;
                row_left[y].push(run_start);
                row_right[y].push(x as u32); // 第一个 false 即开区间右端
            }
        }
        if in_run {
            row_left[y].push(run_start);
            row_right[y].push((hi_x + 1) as u32);
        }
    }

    // 逐列扫描,同理。
    for x in lo_x..=hi_x {
        let mut in_run = false;
        let mut run_start = 0u32;
        for y in lo_y..=hi_y {
            let on = mask[y * w + x];
            if on && !in_run {
                in_run = true;
                run_start = y as u32;
            } else if !on && in_run {
                in_run = false;
                col_top[x].push(run_start);
                col_bottom[x].push(y as u32);
            }
        }
        if in_run {
            col_top[x].push(run_start);
            col_bottom[x].push((hi_y + 1) as u32);
        }
    }

    SnapData { row_left, row_right, col_top, col_bottom }
}

/// 3×3 形态学膨胀:任一 3×3 邻域内有 `true` → 中心点设 `true`。
///
/// 用于平滑 Sobel 输出的稀疏边缘 —— 把零散的"边缘片段"连成片,
/// 让后续连通域分析可以识别主体的轮廓 + 内部纹理为一整块。
fn dilate_3x3(mask: &[bool], w: usize, h: usize) -> Vec<bool> {
    let mut out = vec![false; w * h];
    for y in 0..h {
        for x in 0..w {
            'sweep: for dy in -1i32..=1 {
                for dx in -1i32..=1 {
                    let ny = y as i32 + dy;
                    let nx = x as i32 + dx;
                    if ny >= 0
                        && ny < h as i32
                        && nx >= 0
                        && nx < w as i32
                        && mask[ny as usize * w + nx as usize]
                    {
                        out[y * w + x] = true;
                        break 'sweep;
                    }
                }
            }
        }
    }
    out
}

/// 对四个角各取一小块采样,推断背景色。
///
/// - 四角多为透明 → 背景判定为"透明" `[0,0,0,0]`。
/// - 否则量化分桶取众数桶,返回该桶的平均色(对轻微噪点更稳健)。
fn infer_background(img: &RgbaImage) -> [u8; 4] {
    let (w, h) = img.dimensions();
    let sw = 5u32.min(w);
    let sh = 5u32.min(h);
    let corners = [
        (0u32, 0u32),
        (w - sw, 0),
        (0, h - sh),
        (w - sw, h - sh),
    ];

    // key = 颜色高位量化值;value = (sum_r, sum_g, sum_b, sum_a, count)
    let mut buckets: HashMap<[u8; 4], (u64, u64, u64, u64, u32)> = HashMap::new();
    let mut transparent = 0u32;
    let mut total = 0u32;

    for &(cx, cy) in &corners {
        for dy in 0..sh {
            for dx in 0..sw {
                let px = img.get_pixel(cx + dx, cy + dy).0;
                total += 1;
                if px[3] == 0 {
                    transparent += 1;
                }
                let key = [
                    px[0] & 0xF0,
                    px[1] & 0xF0,
                    px[2] & 0xF0,
                    px[3] & 0xF0,
                ];
                let e = buckets.entry(key).or_insert((0, 0, 0, 0, 0));
                e.0 += px[0] as u64;
                e.1 += px[1] as u64;
                e.2 += px[2] as u64;
                e.3 += px[3] as u64;
                e.4 += 1;
            }
        }
    }

    // 四角半数以上透明 → 透明背景。
    if total > 0 && transparent * 2 >= total {
        return [0, 0, 0, 0];
    }
    buckets
        .into_values()
        .max_by_key(|v| v.4)
        .map(|(r, g, b, a, c)| {
            let c = c as u64;
            [
                (r / c) as u8,
                (g / c) as u8,
                (b / c) as u8,
                (a / c) as u8,
            ]
        })
        .unwrap_or([255, 255, 255, 255])
}

/// 判定单个像素是否属于背景(留白)。
#[inline]
fn is_background(px: [u8; 4], bg: [u8; 4], fuzz: f32) -> bool {
    // 完全透明的像素始终视为留白。
    if px[3] == 0 {
        return true;
    }
    // 背景本身为透明:按 alpha 判定,alpha 越低越像留白。
    if bg[3] == 0 {
        let alpha_thresh = (fuzz / 100.0 * 255.0).round() as i32;
        return (px[3] as i32) <= alpha_thresh;
    }
    // 彩色背景:RGB 各通道差的最大值(切比雪夫距离),归一化到 0~100。
    let dr = (px[0] as i32 - bg[0] as i32).abs();
    let dg = (px[1] as i32 - bg[1] as i32).abs();
    let db = (px[2] as i32 - bg[2] as i32).abs();
    let dist = dr.max(dg).max(db) as f32 / 255.0 * 100.0;
    dist <= fuzz
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::{Rgba, RgbaImage};

    /// 构造 `w×h` 图:先填 `bg`,再在 `(rx,ry,rw,rh)` 画 `fg` 实心矩形。
    fn img_with_rect(
        w: u32,
        h: u32,
        bg: [u8; 4],
        rx: u32,
        ry: u32,
        rw: u32,
        rh: u32,
        fg: [u8; 4],
    ) -> RgbaImage {
        let mut img = RgbaImage::from_pixel(w, h, Rgba(bg));
        for y in ry..(ry + rh) {
            for x in rx..(rx + rw) {
                img.put_pixel(x, y, Rgba(fg));
            }
        }
        img
    }

    fn solid(fuzz: f32, padding: u32) -> CropParams {
        CropParams { fuzz, padding, bg_color: None, mode: CropMode::Solid }
    }

    #[test]
    fn detects_black_square_on_white() {
        let img = img_with_rect(100, 100, [255, 255, 255, 255], 40, 40, 20, 20, [0, 0, 0, 255]);
        let r = detect_crop(&img, &solid(10.0, 0));
        assert!(r.detected);
        assert_eq!(r.rect, CropRect { x: 40, y: 40, width: 20, height: 20 });
        assert_eq!(r.content_rect, CropRect { x: 40, y: 40, width: 20, height: 20 });
    }

    #[test]
    fn infers_white_background() {
        let img = img_with_rect(80, 80, [255, 255, 255, 255], 30, 30, 10, 10, [10, 20, 30, 255]);
        let r = detect_crop(&img, &solid(10.0, 0));
        assert_eq!(r.bg_color, [255, 255, 255, 255]);
    }

    #[test]
    fn padding_expands_rect() {
        let img = img_with_rect(100, 100, [255, 255, 255, 255], 40, 40, 20, 20, [0, 0, 0, 255]);
        let r = detect_crop(&img, &solid(10.0, 5));
        assert_eq!(r.rect, CropRect { x: 35, y: 35, width: 30, height: 30 });
        // content_rect 不含 padding
        assert_eq!(r.content_rect, CropRect { x: 40, y: 40, width: 20, height: 20 });
    }

    #[test]
    fn padding_clamped_to_bounds() {
        let img = img_with_rect(60, 60, [255, 255, 255, 255], 25, 25, 10, 10, [0, 0, 0, 255]);
        // padding 巨大 → 裁剪矩形被钳制为整图
        let r = detect_crop(&img, &solid(10.0, 999));
        assert_eq!(r.rect, CropRect { x: 0, y: 0, width: 60, height: 60 });
    }

    #[test]
    fn all_background_reports_not_detected() {
        let img = RgbaImage::from_pixel(50, 50, Rgba([255, 255, 255, 255]));
        let r = detect_crop(&img, &solid(10.0, 0));
        assert!(!r.detected);
        assert_eq!(r.rect, CropRect { x: 0, y: 0, width: 50, height: 50 });
    }

    #[test]
    fn transparent_background_detected() {
        let img = img_with_rect(64, 64, [0, 0, 0, 0], 20, 16, 24, 32, [200, 120, 40, 255]);
        let r = detect_crop(&img, &solid(10.0, 0));
        assert!(r.detected);
        assert_eq!(r.bg_color, [0, 0, 0, 0]);
        assert_eq!(r.rect, CropRect { x: 20, y: 16, width: 24, height: 32 });
    }

    #[test]
    fn fuzz_controls_tolerance() {
        // 背景白,主体是接近白的浅灰 [250,250,250](差约 2%)
        let img = img_with_rect(40, 40, [255, 255, 255, 255], 10, 10, 20, 20, [250, 250, 250, 255]);
        // fuzz=0:浅灰算作内容
        let r0 = detect_crop(&img, &solid(0.0, 0));
        assert!(r0.detected);
        assert_eq!(r0.content_rect, CropRect { x: 10, y: 10, width: 20, height: 20 });
        // fuzz=5:浅灰落入容差 → 全是背景
        let r5 = detect_crop(&img, &solid(5.0, 0));
        assert!(!r5.detected);
    }

    #[test]
    fn content_touching_edge() {
        let img = img_with_rect(50, 50, [255, 255, 255, 255], 0, 0, 20, 20, [0, 0, 0, 255]);
        let r = detect_crop(&img, &solid(10.0, 0));
        assert!(r.detected);
        assert_eq!(r.rect, CropRect { x: 0, y: 0, width: 20, height: 20 });
    }

    #[test]
    fn manual_bg_color_overrides_sampling() {
        // 背景红,主体白。手动指定背景=红 → 裁出白色主体。
        let img = img_with_rect(60, 60, [220, 30, 30, 255], 20, 20, 15, 15, [255, 255, 255, 255]);
        let mut p = solid(12.0, 0);
        p.bg_color = Some([220, 30, 30, 255]);
        let r = detect_crop(&img, &p);
        assert!(r.detected);
        assert_eq!(r.content_rect, CropRect { x: 20, y: 20, width: 15, height: 15 });
    }

    #[test]
    fn smart_mode_detects_subject_on_gradient() {
        // 水平渐变背景 + 高对比棋盘格主体:纯色模式难,智能模式应框出。
        let mut img = RgbaImage::new(80, 80);
        for y in 0..80u32 {
            for x in 0..80u32 {
                let v = (x * 2) as u8;
                img.put_pixel(x, y, Rgba([v, v, v, 255]));
            }
        }
        for y in 30..50u32 {
            for x in 30..50u32 {
                let c = if (x + y) % 2 == 0 {
                    [255, 0, 0, 255]
                } else {
                    [0, 0, 255, 255]
                };
                img.put_pixel(x, y, Rgba(c));
            }
        }
        let p = CropParams { fuzz: 30.0, padding: 0, bg_color: None, mode: CropMode::Smart };
        let r = detect_crop(&img, &p);
        assert!(r.detected);
        let cr = r.content_rect;
        // 包围盒应落在棋盘格主体 (30..50) 附近
        assert!(cr.x >= 25 && cr.x <= 35, "x={}", cr.x);
        assert!(cr.y >= 25 && cr.y <= 35, "y={}", cr.y);
        assert!(cr.width >= 14 && cr.height >= 14, "{}×{}", cr.width, cr.height);
    }

    #[test]
    fn zero_sized_image_is_safe() {
        let img = RgbaImage::new(0, 0);
        let r = detect_crop(&img, &solid(10.0, 0));
        assert!(!r.detected);
    }

    #[test]
    fn picks_main_subject_over_far_small_island() {
        // 200×200 白底:左上一个大主体 (10,10,80×80),右下角一个远处小孤岛 (180,180,12×12)。
        // 朴素包围盒会把两者连同中间一大片留白一起框住;连通域分析应只保留大主体。
        let mut img = RgbaImage::from_pixel(200, 200, Rgba([255, 255, 255, 255]));
        for y in 10..90u32 {
            for x in 10..90u32 {
                img.put_pixel(x, y, Rgba([0, 0, 0, 255]));
            }
        }
        for y in 180..192u32 {
            for x in 180..192u32 {
                img.put_pixel(x, y, Rgba([0, 0, 0, 255]));
            }
        }
        let r = detect_crop(&img, &solid(10.0, 0));
        assert!(r.detected);
        assert_eq!(r.content_rect, CropRect { x: 10, y: 10, width: 80, height: 80 });
    }

    #[test]
    fn snap_data_records_subject_edges() {
        // 80×80 白底,中间画 30..50 × 30..50 黑方块(填充)。
        let img = img_with_rect(80, 80, [255, 255, 255, 255], 30, 30, 20, 20, [0, 0, 0, 255]);
        let r = detect_crop(&img, &solid(10.0, 0));
        assert!(r.detected);
        // 一个填充矩形 → 每行 / 列只有 1 段内容。
        assert_eq!(r.snap.row_left[40], vec![30u32]);
        assert_eq!(r.snap.row_right[40], vec![50u32]); // 开区间
        assert_eq!(r.snap.col_top[40], vec![30u32]);
        assert_eq!(r.snap.col_bottom[40], vec![50u32]);
        // 主体外的行 / 列:空表。
        assert!(r.snap.row_left[0].is_empty());
        assert!(r.snap.row_right[0].is_empty());
        assert!(r.snap.col_top[0].is_empty());
        assert!(r.snap.col_bottom[0].is_empty());
    }

    #[test]
    fn snap_data_captures_all_concentric_edges() {
        // 100×100 白底,三个同心方框(只画 1px 轮廓):
        //   外 20..80,中 35..65,内 45..55。
        // 每个方框是独立连通域;dominant_bbox 取外框,snap 数据需把
        // 中框 / 内框的边也记下,让用户能逐一贴每一道边。
        let mut img = RgbaImage::from_pixel(100, 100, Rgba([255, 255, 255, 255]));
        let frames = [(20u32, 80u32), (35, 65), (45, 55)];
        for &(lo, hi) in &frames {
            for v in lo..=hi {
                img.put_pixel(v, lo, Rgba([0, 0, 0, 255])); // 上
                img.put_pixel(v, hi, Rgba([0, 0, 0, 255])); // 下
                img.put_pixel(lo, v, Rgba([0, 0, 0, 255])); // 左
                img.put_pixel(hi, v, Rgba([0, 0, 0, 255])); // 右
            }
        }
        let r = detect_crop(&img, &solid(10.0, 0));
        assert!(r.detected);
        // 行 y=50 穿过三个方框的左右各 1 个像素 = 6 段;左边界应含全部 6 个。
        let left = &r.snap.row_left[50];
        for &expected in &[20u32, 35, 45, 55, 65, 80] {
            assert!(
                left.contains(&expected),
                "row_left[50] 应含 {}(同心方框边),实际 {:?}",
                expected,
                left,
            );
        }
    }

    #[test]
    fn keeps_comparable_islands() {
        // 两块面积相当的内容(并排图标 / 多行文字场景)应一起保留为联合包围盒。
        let mut img = RgbaImage::from_pixel(200, 120, Rgba([255, 255, 255, 255]));
        for y in 20..60u32 {
            for x in 20..70u32 {
                img.put_pixel(x, y, Rgba([0, 0, 0, 255]));
            }
        }
        for y in 20..60u32 {
            for x in 130..180u32 {
                img.put_pixel(x, y, Rgba([0, 0, 0, 255]));
            }
        }
        let r = detect_crop(&img, &solid(10.0, 0));
        assert!(r.detected);
        assert_eq!(r.content_rect, CropRect { x: 20, y: 20, width: 160, height: 40 });
    }
}
