//! Tauri 命令:前端通过 `invoke` 调用的后端接口。

use crate::crop::{self, CropParams, CropRect, CropResult};
use crate::image_io::{self, OutFormat};
use crate::AppState;
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use tauri::{AppHandle, Manager, State};

/// 编辑预览图最长边的上限(像素)。
const PREVIEW_MAX_EDGE: u32 = 1800;

/// 已加载图片返回给前端的元信息。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LoadedImage {
    /// 图片 id(即文件路径)。
    pub id: String,
    pub path: String,
    pub name: String,
    pub width: u32,
    pub height: u32,
    /// 降采样预览图(PNG data URL),供界面显示。
    pub preview: String,
}

/// 加载一张图片:解码、缓存全分辨率、返回元信息与预览。
#[tauri::command]
pub fn load_image(state: State<'_, AppState>, path: String) -> Result<LoadedImage, String> {
    let img = image_io::decode(&path)?;
    let (width, height) = img.dimensions();
    if width == 0 || height == 0 {
        return Err("图片尺寸为空".into());
    }

    let preview_img = image_io::make_preview(&img, PREVIEW_MAX_EDGE);
    let preview = image_io::encode_png_data_url(&preview_img)?;

    let name = Path::new(&path)
        .file_name()
        .map(|s| s.to_string_lossy().to_string())
        .unwrap_or_else(|| "image".to_string());

    let id = path.clone();
    state
        .images
        .lock()
        .map_err(|_| "内部状态错误".to_string())?
        .insert(id.clone(), img);

    Ok(LoadedImage { id, path, name, width, height, preview })
}

/// 对已加载图片运行裁剪检测。
#[tauri::command]
pub fn detect(
    state: State<'_, AppState>,
    id: String,
    params: CropParams,
) -> Result<CropResult, String> {
    let images = state
        .images
        .lock()
        .map_err(|_| "内部状态错误".to_string())?;
    let img = images.get(&id).ok_or_else(|| "图片未加载".to_string())?;
    Ok(crop::detect_crop(img, &params))
}

/// 导出请求。
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExportRequest {
    pub id: String,
    /// 最终裁剪矩形(原图坐标)。
    pub rect: CropRect,
    /// 输出格式:`png` | `jpg` | `webp`。
    pub format: String,
    /// JPG 质量 1~100(其他格式忽略)。
    pub quality: u8,
    /// JPG 背景填充色 `[r,g,b]`(其他格式忽略)。
    pub jpg_bg: [u8; 3],
    /// 输出目录。
    pub out_dir: String,
    /// 输出文件名(不含扩展名)。
    pub file_name: String,
    /// 为 true 时允许覆盖同名文件;否则自动追加序号。
    pub overwrite: bool,
}

/// 导出结果。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExportResult {
    /// 实际写入的文件完整路径。
    pub path: String,
}

/// 按给定矩形裁剪并导出图片。
#[tauri::command]
pub fn export_image(
    state: State<'_, AppState>,
    req: ExportRequest,
) -> Result<ExportResult, String> {
    let cropped = {
        let images = state
            .images
            .lock()
            .map_err(|_| "内部状态错误".to_string())?;
        let img = images.get(&req.id).ok_or_else(|| "图片未加载".to_string())?;
        let (iw, ih) = img.dimensions();

        // 钳制裁剪矩形到图像边界,保证非 0 面积。
        let x = req.rect.x.min(iw.saturating_sub(1));
        let y = req.rect.y.min(ih.saturating_sub(1));
        let w = req.rect.width.min(iw - x).max(1);
        let h = req.rect.height.min(ih - y).max(1);

        image::imageops::crop_imm(img, x, y, w, h).to_image()
    };

    let format = OutFormat::parse(&req.format)?;
    let ext = format.ext();

    std::fs::create_dir_all(&req.out_dir)
        .map_err(|e| format!("无法创建输出目录:{e}"))?;

    let mut out_path = PathBuf::from(&req.out_dir);
    out_path.push(format!("{}.{}", sanitize_file_name(&req.file_name), ext));
    if !req.overwrite {
        out_path = unique_path(out_path);
    }

    image_io::save_image(&cropped, &out_path, format, req.quality, req.jpg_bg)?;
    Ok(ExportResult { path: out_path.to_string_lossy().to_string() })
}

/// 给定图片路径,返回默认输出目录(同源目录下的 `TrimShot` 子文件夹)。
#[tauri::command]
pub fn default_out_dir(path: String) -> String {
    let p = Path::new(&path);
    let dir = p.parent().unwrap_or_else(|| Path::new("."));
    dir.join("TrimShot").to_string_lossy().to_string()
}

/// 展开拖入的路径:目录递归收集图片文件,文件原样保留。
///
/// 用于支持"整文件夹拖入"。结果按路径排序,保证顺序稳定。
#[tauri::command]
pub fn expand_paths(paths: Vec<String>) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for p in paths {
        collect_images(Path::new(&p), &mut out, 0);
    }
    out
}

/// 递归收集图片文件路径(限制深度,避免极端目录树)。
fn collect_images(path: &Path, out: &mut Vec<String>, depth: u32) {
    if depth > 16 {
        return;
    }
    if path.is_dir() {
        if let Ok(entries) = std::fs::read_dir(path) {
            let mut children: Vec<PathBuf> = entries.flatten().map(|e| e.path()).collect();
            children.sort();
            for c in children {
                collect_images(&c, out, depth + 1);
            }
        }
    } else if path.is_file() && is_image_ext(path) {
        out.push(path.to_string_lossy().to_string());
    }
}

/// 是否为受支持的图片扩展名。
fn is_image_ext(path: &Path) -> bool {
    matches!(
        path.extension()
            .and_then(|e| e.to_str())
            .map(|e| e.to_ascii_lowercase())
            .as_deref(),
        Some("png" | "jpg" | "jpeg" | "webp" | "bmp")
    )
}

/// 从缓存移除一张图片,释放内存。
#[tauri::command]
pub fn remove_image(state: State<'_, AppState>, id: String) -> Result<(), String> {
    state
        .images
        .lock()
        .map_err(|_| "内部状态错误".to_string())?
        .remove(&id);
    Ok(())
}

/// 清空图片缓存。
#[tauri::command]
pub fn clear_images(state: State<'_, AppState>) -> Result<(), String> {
    state
        .images
        .lock()
        .map_err(|_| "内部状态错误".to_string())?
        .clear();
    Ok(())
}

/// 删除源文件(导出后"删除原图"勾选触发)。
///
/// 仅做一次 `fs::remove_file`,失败原样回传 —— 前端给轻量提示即可,
/// 不视为导出失败。
#[tauri::command]
pub fn delete_file(path: String) -> Result<(), String> {
    std::fs::remove_file(&path).map_err(|e| format!("无法删除 {}:{e}", path))
}

// ---- 应用配置(写入 %AppData%/com.trimshot.app/config.json) ----

/// 读取应用配置 JSON。文件不存在时返回空对象。
#[tauri::command]
pub fn load_config(app: AppHandle) -> Result<serde_json::Value, String> {
    let path = config_path(&app)?;
    if !path.exists() {
        return Ok(serde_json::Value::Object(serde_json::Map::new()));
    }
    let s = std::fs::read_to_string(&path)
        .map_err(|e| format!("读取配置失败 {}:{e}", path.display()))?;
    serde_json::from_str(&s).map_err(|e| format!("配置 JSON 解析失败:{e}"))
}

/// 写入应用配置 JSON。前端发完整对象过来,后端覆盖。
#[tauri::command]
pub fn save_config(app: AppHandle, data: serde_json::Value) -> Result<(), String> {
    let path = config_path(&app)?;
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent).map_err(|e| format!("无法创建配置目录:{e}"))?;
    }
    let s = serde_json::to_string_pretty(&data).map_err(|e| format!("序列化失败:{e}"))?;
    std::fs::write(&path, s).map_err(|e| format!("写入配置失败 {}:{e}", path.display()))
}

fn config_path(app: &AppHandle) -> Result<PathBuf, String> {
    let dir = app
        .path()
        .app_data_dir()
        .map_err(|e| format!("无法定位应用数据目录:{e}"))?;
    Ok(dir.join("config.json"))
}

/// 清洗文件名:替换 Windows 非法字符,去掉首尾空白与点,防止路径穿越。
fn sanitize_file_name(name: &str) -> String {
    let cleaned: String = name
        .chars()
        .map(|c| {
            if matches!(c, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|') {
                '_'
            } else {
                c
            }
        })
        .collect();
    let trimmed = cleaned.trim().trim_matches('.').trim();
    if trimmed.is_empty() {
        "image".to_string()
    } else {
        trimmed.to_string()
    }
}

/// 若目标文件已存在,追加 ` (n)` 直到不冲突。
fn unique_path(path: PathBuf) -> PathBuf {
    if !path.exists() {
        return path;
    }
    let stem = path
        .file_stem()
        .map(|s| s.to_string_lossy().to_string())
        .unwrap_or_default();
    let ext = path
        .extension()
        .map(|s| s.to_string_lossy().to_string())
        .unwrap_or_default();
    let parent = path.parent().map(Path::to_path_buf).unwrap_or_default();
    for n in 1..100_000 {
        let candidate = parent.join(format!("{stem} ({n}).{ext}"));
        if !candidate.exists() {
            return candidate;
        }
    }
    path
}
