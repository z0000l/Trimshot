// Tauri 后端命令与系统对话框的封装。

import { invoke } from "@tauri-apps/api/core";
import { open } from "@tauri-apps/plugin-dialog";
import type { CropParams, CropResult, CropRect, LoadedImage } from "./types";

/** 解码并缓存一张图片,返回元信息与预览。 */
export function loadImage(path: string): Promise<LoadedImage> {
  return invoke<LoadedImage>("load_image", { path });
}

/** 对已加载图片运行裁剪检测。 */
export function detectCrop(id: string, params: CropParams): Promise<CropResult> {
  return invoke<CropResult>("detect", { id, params });
}

export interface ExportArgs {
  id: string;
  rect: CropRect;
  format: string;
  quality: number;
  jpgBg: [number, number, number];
  outDir: string;
  fileName: string;
  overwrite: boolean;
}

/** 按矩形裁剪并导出,返回写入的文件路径。 */
export function exportImage(args: ExportArgs): Promise<{ path: string }> {
  return invoke<{ path: string }>("export_image", { req: args });
}

/** 返回某图片的默认输出目录(同源目录 / TrimShot)。 */
export function defaultOutDir(path: string): Promise<string> {
  return invoke<string>("default_out_dir", { path });
}

/** 展开拖入的路径:目录递归收集图片。 */
export function expandPaths(paths: string[]): Promise<string[]> {
  return invoke<string[]>("expand_paths", { paths });
}

/** 从后端缓存移除一张图片。 */
export function removeImage(id: string): Promise<void> {
  return invoke("remove_image", { id });
}

/** 清空后端图片缓存。 */
export function clearImages(): Promise<void> {
  return invoke("clear_images", {});
}

/** 删除磁盘上的源文件(导出后"删除原图"勾选触发)。 */
export function deleteFile(path: string): Promise<void> {
  return invoke("delete_file", { path });
}

/** 读取应用配置 JSON(%AppData%/com.trimshot.app/config.json)。 */
export function loadConfig(): Promise<Record<string, unknown>> {
  return invoke<Record<string, unknown>>("load_config");
}

/** 写入应用配置 JSON(整体覆盖)。 */
export function saveConfig(data: Record<string, unknown>): Promise<void> {
  return invoke("save_config", { data });
}

const IMAGE_EXTS = ["png", "jpg", "jpeg", "webp", "bmp"];

/** 系统多选文件对话框,返回选中的图片路径。 */
export async function pickFiles(): Promise<string[]> {
  const result = await open({
    multiple: true,
    directory: false,
    title: "选择图片",
    filters: [{ name: "图片", extensions: IMAGE_EXTS }],
  });
  if (result == null) return [];
  return Array.isArray(result) ? result : [result];
}

/** 系统目录选择对话框。 */
export async function pickDirectory(): Promise<string | null> {
  const result = await open({
    multiple: false,
    directory: true,
    title: "选择输出目录",
  });
  return typeof result === "string" ? result : null;
}
