// TrimShot 前端入口与控制器:协调队列、编辑器、参数面板与后端命令。

import "./styles/app.css";

import * as config from "./config";
import {
  store,
  currentItem,
  findItem,
  saveOutput,
  reloadOutput,
  reloadDefaults,
  defaultsClone,
} from "./store";
import * as api from "./api";
import type { CropMode, CropRect, OutFormat, QueueItem, Rgba } from "./types";
import { initTheme, cycleTheme, themeLabel } from "./theme";
import { initI18n, onLocaleChange, t } from "./i18n";
import * as settings from "./ui/settings";
import { toast } from "./ui/toast";
import { mountQueue, renderQueue, setSelected, setItemStatus } from "./ui/queue";
import * as editor from "./ui/editor";
import * as inspector from "./ui/inspector";
import { mountDropzone } from "./ui/dropzone";
import { baseName, debounce, hexToRgb } from "./util";

/** 批量导出并发任务池上限 */
const EXPORT_CONCURRENCY = 4;

// ---- 外壳 DOM ----
const emptyState = document.getElementById("empty-state") as HTMLElement;
const workspace = document.getElementById("workspace") as HTMLElement;
const statusbar = document.getElementById("statusbar") as HTMLElement;
const themeToggle = document.getElementById("theme-toggle") as HTMLButtonElement;
const settingsBtn = document.getElementById("settings-btn") as HTMLButtonElement;
const progressFill = document.getElementById("progress-fill") as HTMLElement;
const progressText = document.getElementById("progress-text") as HTMLElement;
const autoAllBtn = document.getElementById("auto-all-btn") as HTMLButtonElement;
const resetAllBtn = document.getElementById("reset-all-btn") as HTMLButtonElement;
const exportCurrentBtn = document.getElementById("export-current-btn") as HTMLButtonElement;
const exportAllBtn = document.getElementById("export-all-btn") as HTMLButtonElement;
const deleteOriginalCheckbox = document.getElementById("delete-original") as HTMLInputElement;

let loading = false;
let previewRaf = 0;

/** 滑块连续变化时,防抖触发检测 */
const scheduleDetect = debounce(() => {
  const item = currentItem();
  if (item) void runDetect(item);
}, 80);

// ============ 初始化 ============

function init(): void {
  initI18n();
  initTheme();
  themeToggle.title = `主题:${themeLabel()}`;

  mountQueue({
    onSelect: (id) => void selectItem(id),
    onRemove: (id) => void removeItem(id),
    onAdd: () => void pickAndAdd(),
    onClear: () => void clearAll(),
  });
  editor.mountEditor({
    onModeChange,
    onFuzzChange,
    onPaddingChange,
    onBgColorChange,
    onRedetect,
    onRectChange,
  });
  inspector.mountInspector({
    onFormatChange,
    onQualityChange,
    onJpgBgChange,
    onNamingChange,
    onPickOutDir: () => void pickOutDir(),
    onApplyAll,
  });
  mountDropzone({ onFiles: (paths) => void addPaths(paths) });
  settings.mountSettings();

  themeToggle.addEventListener("click", () => {
    cycleTheme();
    themeToggle.title = `主题:${themeLabel()}`;
  });
  settingsBtn.addEventListener("click", () => settings.openSettings());
  autoAllBtn.addEventListener("click", () => void autoAll());
  resetAllBtn.addEventListener("click", () => void resetAll());
  exportCurrentBtn.addEventListener("click", () => void exportCurrent());
  exportAllBtn.addEventListener("click", () => void exportAll());

  deleteOriginalCheckbox.checked = store.output.deleteOriginal;
  deleteOriginalCheckbox.addEventListener("change", () => {
    store.output.deleteOriginal = deleteOriginalCheckbox.checked;
    saveOutput();
  });

  inspector.setOutput(store.output);
  updateStatusbar();

  // 语言切换时,主进度条文字也需要按新 locale 重渲。
  onLocaleChange(() => updateStatusbar());
}

// ============ 文件加载 ============

async function addPaths(rawPaths: string[]): Promise<void> {
  if (loading) return;
  loading = true;
  try {
    let paths: string[];
    try {
      paths = await api.expandPaths(rawPaths);
    } catch {
      paths = rawPaths;
    }
    if (paths.length === 0) {
      toast(t("toast.noFiles"), "info");
      return;
    }

    let added = 0;
    let failed = 0;
    for (const path of paths) {
      if (store.items.some((i) => i.id === path)) continue;
      try {
        store.items.push(await loadItem(path));
        added++;
      } catch (err) {
        failed++;
        console.error("加载失败", path, err);
      }
    }

    if (added === 0) {
      if (failed > 0) toast(t("toast.loadFail", { n: failed }), "error");
      return;
    }
    if (failed > 0) toast(t("toast.loadFailSkip", { n: failed }), "info");

    renderQueue(store.items, store.currentId);
    showWorkspace();
    if (store.currentId === null) {
      await selectItem(store.items[0].id);
    } else {
      updateStatusbar();
    }
  } finally {
    loading = false;
  }
}

async function loadItem(path: string): Promise<QueueItem> {
  const li = await api.loadImage(path);
  const previewEl = new Image();
  previewEl.src = li.preview;
  try {
    await previewEl.decode();
  } catch {
    /* decode 失败仍可继续 */
  }
  return {
    id: li.id,
    path: li.path,
    name: li.name,
    width: li.width,
    height: li.height,
    preview: li.preview,
    previewEl,
    params: defaultsClone(),
    rect: { x: 0, y: 0, width: li.width, height: li.height },
    detected: false,
    manual: false,
    sampledBg: [255, 255, 255, 255],
    snap: null,
    status: "pending",
  };
}

async function pickAndAdd(): Promise<void> {
  try {
    const paths = await api.pickFiles();
    if (paths.length) await addPaths(paths);
  } catch (err) {
    console.error("选择文件失败", err);
  }
}

// ============ 选择与检测 ============

async function selectItem(id: string): Promise<void> {
  if (id === store.currentId) return;
  const item = findItem(id);
  if (!item) return;

  store.currentId = id;
  setSelected(id);
  editor.setImage({ preview: item.preview, width: item.width, height: item.height });
  editor.setParams(item.params);
  editor.setRect(item.rect);
  editor.setSnap(item.snap);
  inspector.renderPreview(item);

  if (!item.detected && item.status === "pending") {
    await runDetect(item);
  } else {
    editor.showMessage(item.status === "error" && !item.manual ? t("editor.notDetected") : null);
    editor.setSampledBg(item.sampledBg);
    updateStatusbar();
  }
}

async function runDetect(item: QueueItem): Promise<void> {
  try {
    const result = await api.detectCrop(item.id, item.params);
    item.rect = result.rect;
    item.detected = result.detected;
    item.sampledBg = result.bgColor;
    item.snap = result.snap;
    item.manual = false;
    item.status = result.detected ? "ready" : "error";
    item.error = result.detected ? undefined : "未检测到主体";

    if (item.id === store.currentId) {
      editor.setRect(item.rect);
      editor.setSampledBg(item.sampledBg);
      editor.setSnap(item.snap);
      editor.showMessage(result.detected ? null : t("editor.notDetected"));
      inspector.renderPreview(item);
    }
    setItemStatus(item.id, item.status);
    updateStatusbar();
  } catch (err) {
    item.status = "error";
    item.error = String(err);
    setItemStatus(item.id, "error");
    if (item.id === store.currentId) {
      editor.showMessage(t("editor.detectFail", { err: String(err) }));
    }
    updateStatusbar();
  }
}

async function detectAll(): Promise<void> {
  for (const item of store.items) {
    await runDetect(item);
  }
}

// ============ 编辑器回调 ============

function onModeChange(mode: CropMode): void {
  const item = currentItem();
  if (!item) return;
  item.params.mode = mode;
  editor.setParams(item.params);
  void runDetect(item);
}

function onFuzzChange(fuzz: number): void {
  const item = currentItem();
  if (!item) return;
  item.params.fuzz = fuzz;
  scheduleDetect();
}

function onPaddingChange(padding: number): void {
  const item = currentItem();
  if (!item) return;
  item.params.padding = padding;
  scheduleDetect();
}

function onBgColorChange(color: Rgba | null): void {
  const item = currentItem();
  if (!item) return;
  item.params.bgColor = color;
  void runDetect(item);
}

function onRedetect(): void {
  const item = currentItem();
  if (!item) return;
  void runDetect(item);
}

function onRectChange(rect: CropRect, committed: boolean): void {
  const item = currentItem();
  if (!item) return;
  item.rect = rect;
  item.manual = true;
  if (item.status === "error") item.status = "ready";
  editor.showMessage(null);

  if (previewRaf) cancelAnimationFrame(previewRaf);
  previewRaf = requestAnimationFrame(() => {
    previewRaf = 0;
    inspector.renderPreview(item);
  });

  if (committed) {
    item.detected = true;
    setItemStatus(item.id, item.status);
    updateStatusbar();
  }
}

// ============ 参数面板回调 ============

function onFormatChange(format: OutFormat): void {
  store.output.format = format;
  saveOutput();
  inspector.setOutput(store.output);
  inspector.renderPreview(currentItem());
}

function onQualityChange(quality: number): void {
  store.output.quality = quality;
  saveOutput();
}

function onJpgBgChange(hex: string): void {
  store.output.jpgBg = hex;
  saveOutput();
  inspector.renderPreview(currentItem());
}

function onNamingChange(naming: string): void {
  store.output.naming = naming;
  saveOutput();
}

async function pickOutDir(): Promise<void> {
  try {
    const dir = await api.pickDirectory();
    if (dir) {
      store.output.outDir = dir;
      saveOutput();
      inspector.setOutput(store.output);
    }
  } catch (err) {
    console.error("选择目录失败", err);
  }
}

function onApplyAll(): void {
  const item = currentItem();
  if (!item || store.items.length === 0) return;
  const src = item.params;
  for (const it of store.items) {
    it.params = {
      fuzz: src.fuzz,
      padding: src.padding,
      mode: src.mode,
      bgColor: src.bgColor ? [...src.bgColor] : null,
    };
  }
  toast(t("toast.applyAll", { n: store.items.length }), "success");
  void detectAll();
}

// ============ 批量操作 ============

async function autoAll(): Promise<void> {
  if (store.items.length === 0) return;
  await detectAll();
  toast(t("toast.autoAll"), "success");
}

async function resetAll(): Promise<void> {
  if (store.items.length === 0) return;
  for (const it of store.items) {
    it.params = defaultsClone();
    it.manual = false;
  }
  const cur = currentItem();
  if (cur) editor.setParams(cur.params);
  await detectAll();
  toast(t("toast.resetAll"), "info");
}

// ============ 导出 ============

async function exportItem(item: QueueItem): Promise<string> {
  const out = store.output;
  item.status = "exporting";
  setItemStatus(item.id, "exporting");
  const outDir = out.outDir ?? (await api.defaultOutDir(item.path));
  const [r, g, b] = hexToRgb(out.jpgBg);
  const res = await api.exportImage({
    id: item.id,
    rect: item.rect,
    format: out.format,
    quality: out.quality,
    jpgBg: [r, g, b],
    outDir,
    fileName: buildFileName(out.naming, item.name),
    overwrite: false,
  });
  item.status = "exported";
  setItemStatus(item.id, "exported");

  // 可选:导出成功后删除源文件 + 从队列移除。
  if (out.deleteOriginal) {
    try {
      await api.deleteFile(item.path);
      await removeItem(item.id);
    } catch (err) {
      // 导出已成功,源删除失败 → 单独提示,不影响返回值。
      toast(t("toast.deleteFail", { name: item.name, err: String(err) }), "error", 4000);
    }
  }
  return res.path;
}

function buildFileName(template: string, name: string): string {
  const base = baseName(name);
  return template.replace(/\{name\}/g, base).trim() || base;
}

async function exportCurrent(): Promise<void> {
  const item = currentItem();
  if (!item) return;
  exportCurrentBtn.disabled = true;
  try {
    const path = await exportItem(item);
    updateStatusbar();
    toast(t("toast.exportOne", { name: item.name, path }), "success", 4200);
  } catch (err) {
    item.status = "error";
    setItemStatus(item.id, "error");
    toast(t("toast.exportFail", { err: String(err) }), "error");
  } finally {
    exportCurrentBtn.disabled = false;
  }
}

async function exportAll(): Promise<void> {
  if (store.items.length === 0) return;
  exportAllBtn.disabled = true;
  exportCurrentBtn.disabled = true;
  let ok = 0;
  let fail = 0;
  // 快照一份:启用"导出后删除原图"时 exportItem 会调用 removeItem 改 store.items,
  // 直接迭代会跳过元素。
  const items = [...store.items];

  // 并发任务池:EXPORT_CONCURRENCY 个 worker 抢同一个游标,
  // exportItem 的大头在 Rust 侧编码 / 写盘,各自独立 → 真并行加速。
  let cursor = 0;
  const worker = async (): Promise<void> => {
    while (cursor < items.length) {
      const i = cursor++;
      const item = items[i];
      try {
        await exportItem(item);
        ok++;
      } catch (err) {
        fail++;
        item.status = "error";
        setItemStatus(item.id, "error");
        console.error("导出失败", item.path, err);
      }
      updateStatusbar();
    }
  };
  await Promise.all(Array.from({ length: EXPORT_CONCURRENCY }, () => worker()));
  exportAllBtn.disabled = false;
  exportCurrentBtn.disabled = false;
  if (fail === 0) {
    toast(t("toast.exportAllOk", { n: ok }), "success", 4200);
  } else {
    toast(t("toast.exportAllMixed", { ok, fail }), ok > 0 ? "info" : "error");
  }
}

// ============ 队列增删 ============

async function removeItem(id: string): Promise<void> {
  const idx = store.items.findIndex((i) => i.id === id);
  if (idx < 0) return;
  store.items.splice(idx, 1);
  void api.removeImage(id).catch(() => undefined);

  if (store.currentId === id) {
    store.currentId = null;
    const next = store.items[Math.min(idx, store.items.length - 1)];
    renderQueue(store.items, null);
    if (next) {
      await selectItem(next.id);
    } else {
      showEmpty();
    }
  } else {
    renderQueue(store.items, store.currentId);
  }
  updateStatusbar();
}

async function clearAll(): Promise<void> {
  if (store.items.length === 0) return;
  store.items = [];
  store.currentId = null;
  void api.clearImages().catch(() => undefined);
  renderQueue(store.items, null);
  showEmpty();
  updateStatusbar();
}

// ============ 外壳 ============

function showWorkspace(): void {
  emptyState.hidden = true;
  workspace.hidden = false;
  statusbar.hidden = false;
}

function showEmpty(): void {
  emptyState.hidden = false;
  workspace.hidden = true;
  statusbar.hidden = true;
}

function updateStatusbar(): void {
  const total = store.items.length;
  const done = store.items.filter(
    (i) => i.status === "ready" || i.status === "exporting" || i.status === "exported",
  ).length;
  progressText.textContent = t("status.progress", { done, total });
  progressFill.style.width = total > 0 ? `${(done / total) * 100}%` : "0%";

  const empty = total === 0;
  autoAllBtn.disabled = empty;
  resetAllBtn.disabled = empty;
  exportCurrentBtn.disabled = empty;
  exportAllBtn.disabled = empty;
}

// 启动:先读配置文件(主题 / 语言 / 导出参数),再初始化 UI。
// 读盘失败也不阻塞 —— 用内置默认值继续。
void (async () => {
  await config.loadFromDisk();
  reloadOutput();
  reloadDefaults();
  init();
})();
