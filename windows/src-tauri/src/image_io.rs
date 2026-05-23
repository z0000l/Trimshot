//! 图像解码、降采样预览、按格式编码保存。

use base64::Engine;
use image::codecs::png::PngEncoder;
use image::{ImageEncoder, ImageFormat, RgbImage, RgbaImage};
use std::path::Path;

/// 解码图片文件为 RGBA8。
///
/// 用内容嗅探确定格式(而非文件扩展名),对扩展名错误的文件更稳健。
pub fn decode(path: &str) -> Result<RgbaImage, String> {
    let reader = image::ImageReader::open(path)
        .map_err(|e| format!("无法打开文件:{e}"))?
        .with_guessed_format()
        .map_err(|e| format!("无法识别图片格式:{e}"))?;
    let img = reader
        .decode()
        .map_err(|e| format!("解码失败(文件可能损坏或格式不支持):{e}"))?;
    Ok(img.to_rgba8())
}

/// 生成用于界面显示的降采样副本(最长边不超过 `max_edge`)。
///
/// 编辑预览用降采样图,既省内存也避免大图卡顿;最终导出仍走原图全分辨率。
pub fn make_preview(img: &RgbaImage, max_edge: u32) -> RgbaImage {
    let (w, h) = img.dimensions();
    let longest = w.max(h);
    if longest <= max_edge || longest == 0 {
        return img.clone();
    }
    let scale = max_edge as f32 / longest as f32;
    let nw = ((w as f32 * scale).round() as u32).max(1);
    let nh = ((h as f32 * scale).round() as u32).max(1);
    image::imageops::resize(img, nw, nh, image::imageops::FilterType::Triangle)
}

/// 把 RGBA 图编码为 PNG 并包装成 `data:` URL,供 webview `<img>` 直接显示。
pub fn encode_png_data_url(img: &RgbaImage) -> Result<String, String> {
    let mut buf: Vec<u8> = Vec::new();
    PngEncoder::new(&mut buf)
        .write_image(
            img.as_raw(),
            img.width(),
            img.height(),
            image::ExtendedColorType::Rgba8,
        )
        .map_err(|e| format!("预览编码失败:{e}"))?;
    let b64 = base64::engine::general_purpose::STANDARD.encode(&buf);
    Ok(format!("data:image/png;base64,{b64}"))
}

/// 输出格式。
#[derive(Debug, Clone, Copy)]
pub enum OutFormat {
    Png,
    Jpg,
    Webp,
}

impl OutFormat {
    /// 由字符串解析输出格式。
    pub fn parse(s: &str) -> Result<Self, String> {
        match s.to_ascii_lowercase().as_str() {
            "png" => Ok(Self::Png),
            "jpg" | "jpeg" => Ok(Self::Jpg),
            "webp" => Ok(Self::Webp),
            other => Err(format!("不支持的输出格式:{other}")),
        }
    }

    /// 对应的文件扩展名。
    pub fn ext(&self) -> &'static str {
        match self {
            Self::Png => "png",
            Self::Jpg => "jpg",
            Self::Webp => "webp",
        }
    }
}

/// 把 RGBA 子图按指定格式编码写入文件。
///
/// - PNG:保留 alpha 通道。
/// - WebP:无损编码(保留 alpha)。
/// - JPG:无 alpha,先按 `jpg_bg` 做背景填充合成,再按 `quality` 编码。
pub fn save_image(
    img: &RgbaImage,
    path: &Path,
    format: OutFormat,
    quality: u8,
    jpg_bg: [u8; 3],
) -> Result<(), String> {
    match format {
        OutFormat::Png => img
            .save_with_format(path, ImageFormat::Png)
            .map_err(|e| format!("PNG 保存失败:{e}")),
        OutFormat::Webp => img
            .save_with_format(path, ImageFormat::WebP)
            .map_err(|e| format!("WebP 保存失败:{e}")),
        OutFormat::Jpg => {
            let rgb = flatten_on_bg(img, jpg_bg);
            let file = std::fs::File::create(path)
                .map_err(|e| format!("无法创建文件:{e}"))?;
            let writer = std::io::BufWriter::new(file);
            let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(
                writer,
                quality.clamp(1, 100),
            );
            enc.encode_image(&rgb)
                .map_err(|e| format!("JPG 保存失败:{e}"))
        }
    }
}

/// 把含 alpha 的图按背景色合成为不透明 RGB(用于 JPG 导出)。
fn flatten_on_bg(img: &RgbaImage, bg: [u8; 3]) -> RgbImage {
    let (w, h) = img.dimensions();
    let mut out = RgbImage::new(w, h);
    for (x, y, p) in img.enumerate_pixels() {
        let a = p[3] as f32 / 255.0;
        let mix = |fg: u8, b: u8| {
            (fg as f32 * a + b as f32 * (1.0 - a))
                .round()
                .clamp(0.0, 255.0) as u8
        };
        out.put_pixel(
            x,
            y,
            image::Rgb([mix(p[0], bg[0]), mix(p[1], bg[1]), mix(p[2], bg[2])]),
        );
    }
    out
}
