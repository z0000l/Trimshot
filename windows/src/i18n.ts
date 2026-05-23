// 简易 i18n 框架。默认 zh-CN(中文显示名"裁图大师"),en-US 同步翻译。
//
// 用法:
//   1. 启动时调用 initI18n();
//   2. HTML 元素加 `data-i18n="key"`  → applyDom 写入 textContent;
//      加 `data-i18n-title="key"`     → 写入 title 提示。
//   3. 代码里用 t("key", {n: 12}) 取当前语言文本(支持 {name} 插值)。
//   4. setLocale("en-US") 切换并持久化;
//      onLocaleChange((loc) => ...) 订阅切换事件以重渲染动态 UI。

import * as config from "./config";

export type Locale = "zh-CN" | "en-US";

type Dict = Record<string, string>;

const DICT: Record<Locale, Dict> = {
  "zh-CN": {
    "app.name": "裁图大师",
    "app.tagline": "图片留白裁剪工具",

    "topbar.theme": "切换主题",
    "topbar.settings": "设置",

    "settings.title": "设置",
    "settings.appearance": "外观",
    "settings.language": "语言",
    "settings.theme": "主题",
    "settings.theme.light": "浅色",
    "settings.theme.dark": "深色",
    "settings.theme.system": "跟随系统",
    "settings.defaults": "默认参数",
    "settings.mode": "模式",
    "settings.about": "关于",
    "settings.close": "关闭",

    // 空状态 / 投放
    "dropzone.title": "拖入图片，或点击选择",
    "dropzone.hint": "支持 PNG · JPG · WebP · BMP，可整文件夹拖入",
    "dropzone.pick": "选择文件",
    "overlay.drop": "松手即添加图片",
    "overlay.dropN": "松手即添加 {n} 项",

    // 队列
    "queue.title": "文件队列",
    "queue.add": "＋ 添加",
    "queue.addTitle": "添加图片",
    "queue.clear": "清空",
    "queue.clearTitle": "清空队列",
    "queue.removeTitle": "移除",
    "queue.removeOf": "移除 {name}",
    "queue.status.pending": "待处理",
    "queue.status.ready": "已就绪",
    "queue.status.exporting": "导出中…",
    "queue.status.exported": "已导出",
    "queue.status.error": "出错",

    // 编辑器
    "editor.mode.solid": "纯色裁剪",
    "editor.mode.smart": "智能识别",
    "editor.redetect": "↻ 重新检测",
    "editor.redetectTitle": "重新自动检测",
    "editor.fuzz": "容差",
    "editor.padding": "外扩",
    "editor.bgColor": "背景色",
    "editor.bgAuto": "自动",
    "editor.bgAutoTitle": "自动采样背景色",
    "editor.notDetected": "未检测到主体 —— 试着调高容差,或直接拖动裁剪框手动框选",
    "editor.coord": "裁剪坐标",
    "editor.coordEmpty": "裁剪坐标 —",
    "editor.output": "输出",
    "editor.outputEmpty": "输出 —",
    "editor.zoomOut": "缩小",
    "editor.zoomIn": "放大",
    "editor.zoom100": "恢复 100%",
    "editor.fit": "适应",
    "editor.fitTitle": "适应窗口",
    "editor.snapPaused": "已暂停吸附 — 松开 Shift 恢复",
    "editor.detectFail": "检测失败:{err}",

    // 参数面板
    "inspector.title": "导出预览",
    "inspector.previewEmpty": "裁剪后实时效果",
    "inspector.format": "格式",
    "inspector.quality": "质量",
    "inspector.jpgBg": "JPG 背景",
    "inspector.naming": "命名",
    "inspector.outDir": "输出目录",
    "inspector.outDirPlaceholder": "同源目录 / TrimShot",
    "inspector.outDirTitle": "选择输出目录",
    "inspector.outDirUnset": "未指定时:导出到各图同源目录下的 TrimShot 子文件夹",
    "inspector.applyAll": "应用参数到全部",

    // 状态栏
    "status.autoAll": "⚡ 全部自动裁",
    "status.resetAll": "↺ 全部重置",
    "status.progress": "{done} / {total} 已就绪",
    "status.deleteOriginal": "导出后删除原图",
    "status.deleteOriginalTitle": "勾选后,每次导出成功会立即删除对应的源文件",
    "status.exportCurrent": "导出当前",
    "status.exportAll": "导出全部",

    // Toast
    "toast.applyAll": "已把当前参数应用到 {n} 张",
    "toast.autoAll": "已对全部图片重新自动裁剪",
    "toast.resetAll": "已重置全部图片的参数",
    "toast.exportOne": "已导出 {name} → {path}",
    "toast.exportAllOk": "已导出全部 {n} 张",
    "toast.exportAllMixed": "导出完成:成功 {ok} 张,失败 {fail} 张",
    "toast.exportFail": "导出失败:{err}",
    "toast.deleteFail": "原图删除失败:{name} — {err}",
    "toast.noFiles": "未找到可用的图片文件",
    "toast.loadFail": "{n} 个文件无法加载",
    "toast.loadFailSkip": "{n} 个文件无法加载,已跳过",
  },
  "en-US": {
    "app.name": "TrimShot",
    "app.tagline": "Image whitespace trimmer",

    "topbar.theme": "Switch theme",
    "topbar.settings": "Settings",

    "settings.title": "Settings",
    "settings.appearance": "Appearance",
    "settings.language": "Language",
    "settings.theme": "Theme",
    "settings.theme.light": "Light",
    "settings.theme.dark": "Dark",
    "settings.theme.system": "Follow system",
    "settings.defaults": "Defaults",
    "settings.mode": "Mode",
    "settings.about": "About",
    "settings.close": "Close",

    "dropzone.title": "Drop images here, or click to pick",
    "dropzone.hint": "PNG · JPG · WebP · BMP supported · whole folders ok",
    "dropzone.pick": "Choose files",
    "overlay.drop": "Release to add image",
    "overlay.dropN": "Release to add {n} items",

    "queue.title": "Queue",
    "queue.add": "+ Add",
    "queue.addTitle": "Add images",
    "queue.clear": "Clear",
    "queue.clearTitle": "Clear queue",
    "queue.removeTitle": "Remove",
    "queue.removeOf": "Remove {name}",
    "queue.status.pending": "Pending",
    "queue.status.ready": "Ready",
    "queue.status.exporting": "Exporting…",
    "queue.status.exported": "Exported",
    "queue.status.error": "Error",

    "editor.mode.solid": "Solid trim",
    "editor.mode.smart": "Smart detect",
    "editor.redetect": "↻ Re-detect",
    "editor.redetectTitle": "Re-run auto detect",
    "editor.fuzz": "Fuzz",
    "editor.padding": "Padding",
    "editor.bgColor": "Background",
    "editor.bgAuto": "Auto",
    "editor.bgAutoTitle": "Auto-sample background color",
    "editor.notDetected": "No subject detected — try a higher fuzz, or drag the crop box manually",
    "editor.coord": "Crop",
    "editor.coordEmpty": "Crop —",
    "editor.output": "Output",
    "editor.outputEmpty": "Output —",
    "editor.zoomOut": "Zoom out",
    "editor.zoomIn": "Zoom in",
    "editor.zoom100": "Reset to 100%",
    "editor.fit": "Fit",
    "editor.fitTitle": "Fit to window",
    "editor.snapPaused": "Snap paused — release Shift to resume",
    "editor.detectFail": "Detection failed: {err}",

    "inspector.title": "Export preview",
    "inspector.previewEmpty": "Live crop preview",
    "inspector.format": "Format",
    "inspector.quality": "Quality",
    "inspector.jpgBg": "JPG bg",
    "inspector.naming": "Name",
    "inspector.outDir": "Output dir",
    "inspector.outDirPlaceholder": "Same folder / TrimShot",
    "inspector.outDirTitle": "Choose output directory",
    "inspector.outDirUnset": "Unset → exports go to a TrimShot/ subfolder next to each source image",
    "inspector.applyAll": "Apply to all",

    "status.autoAll": "⚡ Auto-crop all",
    "status.resetAll": "↺ Reset all",
    "status.progress": "{done} / {total} ready",
    "status.deleteOriginal": "Delete original after export",
    "status.deleteOriginalTitle": "When ticked, each successful export deletes its source file",
    "status.exportCurrent": "Export current",
    "status.exportAll": "Export all",

    "toast.applyAll": "Applied current params to {n} image(s)",
    "toast.autoAll": "Re-detected all images",
    "toast.resetAll": "Reset all image params",
    "toast.exportOne": "Exported {name} → {path}",
    "toast.exportAllOk": "Exported all {n} image(s)",
    "toast.exportAllMixed": "Export done: {ok} succeeded, {fail} failed",
    "toast.exportFail": "Export failed: {err}",
    "toast.deleteFail": "Failed to delete original: {name} — {err}",
    "toast.noFiles": "No usable image files found",
    "toast.loadFail": "{n} file(s) could not be loaded",
    "toast.loadFailSkip": "{n} file(s) could not be loaded, skipped",
  },
};

let current: Locale = "zh-CN";

type Listener = (locale: Locale) => void;
const listeners: Listener[] = [];

export function initI18n(): void {
  const saved = config.getValue<string>("locale");
  if (saved === "zh-CN" || saved === "en-US") current = saved;
  applyDom();
}

export function setLocale(locale: Locale): void {
  if (locale === current) return;
  current = locale;
  config.setValue("locale", locale);
  applyDom();
  for (const fn of listeners) fn(locale);
}

export function getLocale(): Locale {
  return current;
}

/** 订阅语言切换 —— 回调里可以重渲染动态 UI(队列状态、进度文字等)。 */
export function onLocaleChange(fn: Listener): () => void {
  listeners.push(fn);
  return () => {
    const i = listeners.indexOf(fn);
    if (i >= 0) listeners.splice(i, 1);
  };
}

/** 取当前语言文本;缺失时回退到 zh-CN,再缺失返回 key 自身。
 *  支持 `{name}` 占位插值:`t("toast.exportOne", { name, path })`。 */
export function t(key: string, params?: Record<string, string | number>): string {
  let s = DICT[current]?.[key] ?? DICT["zh-CN"]?.[key] ?? key;
  if (params) {
    for (const [k, v] of Object.entries(params)) {
      s = s.replace(new RegExp(`\\{${k}\\}`, "g"), String(v));
    }
  }
  return s;
}

/** 把 data-i18n / data-i18n-title 的占位写到 DOM,并同步 `<html lang>` 与 `<title>`。 */
function applyDom(): void {
  document.documentElement.lang = current;
  for (const el of document.querySelectorAll<HTMLElement>("[data-i18n]")) {
    const k = el.dataset.i18n;
    if (k) el.textContent = t(k);
  }
  for (const el of document.querySelectorAll<HTMLElement>("[data-i18n-title]")) {
    const k = el.dataset.i18nTitle;
    if (k) el.title = t(k);
  }
  document.title = t("app.name");
}
