//! TrimShot 后端库:裁剪算法 + Tauri 命令接线。

mod commands;
mod crop;
mod image_io;

use image::RgbaImage;
use std::collections::HashMap;
use std::sync::Mutex;

/// 应用共享状态:已加载图片的全分辨率缓存(id → RGBA)。
///
/// 检测在全分辨率上运行(扫描很快),导出直接裁此缓存,无需重复解码。
pub struct AppState {
    pub images: Mutex<HashMap<String, RgbaImage>>,
}

/// 启动 TrimShot。
#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .manage(AppState {
            images: Mutex::new(HashMap::new()),
        })
        .invoke_handler(tauri::generate_handler![
            commands::load_image,
            commands::detect,
            commands::export_image,
            commands::default_out_dir,
            commands::expand_paths,
            commands::remove_image,
            commands::clear_images,
            commands::delete_file,
            commands::load_config,
            commands::save_config,
        ])
        .run(tauri::generate_context!())
        .expect("运行 TrimShot 失败");
}
