// 前端共享类型。字段命名与 Rust 端(serde camelCase)保持一致。

export type CropMode = "solid" | "smart";

export type Rgba = [number, number, number, number];

export interface CropParams {
  /** 容差 0~100 */
  fuzz: number;
  /** 外扩像素 >= 0 */
  padding: number;
  /** 手动背景色;null 表示自动采样 */
  bgColor: Rgba | null;
  mode: CropMode;
}

export interface CropRect {
  x: number;
  y: number;
  width: number;
  height: number;
}

/** 逐行 / 逐列的有效像素边界,供拖拽吸附使用。哨兵 0xFFFFFFFF = 该行/列无内容。 */
export interface SnapData {
  rowMin: number[];
  rowMax: number[];
  colMin: number[];
  colMax: number[];
}

export interface CropResult {
  detected: boolean;
  rect: CropRect;
  contentRect: CropRect;
  bgColor: Rgba;
  /** 后端生成的拖拽吸附数据。 */
  snap: SnapData;
}

/** 后端 load_image 返回的元信息 */
export interface LoadedImage {
  id: string;
  path: string;
  name: string;
  width: number;
  height: number;
  preview: string;
}

export type ItemStatus = "pending" | "ready" | "exporting" | "exported" | "error";

export type OutFormat = "png" | "jpg" | "webp";

/** 队列中的一张图片及其编辑状态 */
export interface QueueItem {
  id: string;
  path: string;
  name: string;
  width: number;
  height: number;
  /** 降采样预览图 data URL */
  preview: string;
  /** 已解码的预览图元素,供 canvas 绘制 */
  previewEl: HTMLImageElement;
  params: CropParams;
  /** 当前裁剪矩形(原图坐标) */
  rect: CropRect;
  detected: boolean;
  /** 用户是否手动调整过裁剪框 */
  manual: boolean;
  /** 自动采样得到的背景色(用于界面回显) */
  sampledBg: Rgba;
  /** 拖拽吸附数据(detect 完成后填充) */
  snap: SnapData | null;
  status: ItemStatus;
  error?: string;
}

/** 全局导出配置 */
export interface OutputConfig {
  format: OutFormat;
  /** JPG 质量 1~100 */
  quality: number;
  /** JPG 背景填充色,十六进制 */
  jpgBg: string;
  /** 命名模板,支持 {name} 占位 */
  naming: string;
  /** 输出目录;null 表示用各图同源目录下的 TrimShot 子文件夹 */
  outDir: string | null;
  /** 导出成功后是否删除源文件(并从队列移除) */
  deleteOriginal: boolean;
}

export type ThemePref = "light" | "dark" | "system";

export function defaultParams(): CropParams {
  return { fuzz: 12, padding: 0, bgColor: null, mode: "solid" };
}
