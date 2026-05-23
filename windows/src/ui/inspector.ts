// 右侧:导出预览(canvas 实时裁剪)+ 参数面板。

import type { OutFormat, OutputConfig, QueueItem } from "../types";
import { store } from "../store";
import { clamp } from "../util";
import { onLocaleChange, t } from "../i18n";

export interface InspectorHandlers {
  onFormatChange(format: OutFormat): void;
  onQualityChange(quality: number): void;
  onJpgBgChange(hex: string): void;
  onNamingChange(naming: string): void;
  onPickOutDir(): void;
  onApplyAll(): void;
}

/** 预览 canvas 内部尺寸上限,限制内存占用 */
const PREVIEW_CAP = 600;

const canvas = document.getElementById("preview-canvas") as HTMLCanvasElement;
const previewEmpty = document.getElementById("preview-empty") as HTMLElement;
const formatSeg = document.getElementById("format-seg") as HTMLElement;
const qualityRow = document.getElementById("quality-row") as HTMLElement;
const qualitySlider = document.getElementById("quality-slider") as HTMLInputElement;
const qualityValue = document.getElementById("quality-value") as HTMLElement;
const jpgbgRow = document.getElementById("jpgbg-row") as HTMLElement;
const jpgbgColor = document.getElementById("jpgbg-color") as HTMLInputElement;
const namingInput = document.getElementById("naming-input") as HTMLInputElement;
const outdirBtn = document.getElementById("outdir-btn") as HTMLButtonElement;
const outdirText = document.getElementById("outdir-text") as HTMLElement;
const applyAllBtn = document.getElementById("apply-all-btn") as HTMLButtonElement;

let handlers: InspectorHandlers;
/** 记最近一次 setOutput 的配置,供 i18n 切换时重新渲染。 */
let lastOutput: OutputConfig | null = null;

export function mountInspector(h: InspectorHandlers): void {
  handlers = h;

  formatSeg.addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest(".seg__btn") as HTMLElement | null;
    if (btn?.dataset.format) handlers.onFormatChange(btn.dataset.format as OutFormat);
  });

  qualitySlider.addEventListener("input", () => {
    const v = Number(qualitySlider.value);
    qualityValue.textContent = String(v);
    setFill(qualitySlider);
    handlers.onQualityChange(v);
  });

  jpgbgColor.addEventListener("input", () => handlers.onJpgBgChange(jpgbgColor.value));
  namingInput.addEventListener("input", () => handlers.onNamingChange(namingInput.value));
  outdirBtn.addEventListener("click", () => handlers.onPickOutDir());
  applyAllBtn.addEventListener("click", () => handlers.onApplyAll());

  // 语言切换时刷新动态字串(输出目录占位、title 提示)。
  onLocaleChange(() => {
    if (lastOutput) setOutput(lastOutput);
  });
}

/** 同步参数面板控件到给定配置。 */
export function setOutput(o: OutputConfig): void {
  lastOutput = o;
  for (const btn of formatSeg.querySelectorAll<HTMLElement>(".seg__btn")) {
    btn.classList.toggle("is-active", btn.dataset.format === o.format);
  }
  qualityRow.hidden = o.format !== "jpg";
  jpgbgRow.hidden = o.format !== "jpg";

  qualitySlider.value = String(o.quality);
  qualityValue.textContent = String(o.quality);
  setFill(qualitySlider);

  jpgbgColor.value = o.jpgBg;
  namingInput.value = o.naming;

  outdirText.textContent = o.outDir ?? t("inspector.outDirPlaceholder");
  outdirBtn.title = o.outDir ?? t("inspector.outDirUnset");
}

/** 重绘导出预览。 */
export function renderPreview(item: QueueItem | null): void {
  if (!item || !item.previewEl.complete || item.previewEl.naturalWidth === 0) {
    previewEmpty.hidden = false;
    return;
  }
  previewEmpty.hidden = true;

  const el = item.previewEl;
  const pf = el.naturalWidth / item.width; // 预览像素 / 原图像素
  const r = item.rect;
  const sx = clamp(r.x * pf, 0, el.naturalWidth - 1);
  const sy = clamp(r.y * pf, 0, el.naturalHeight - 1);
  const sw = clamp(r.width * pf, 1, el.naturalWidth - sx);
  const sh = clamp(r.height * pf, 1, el.naturalHeight - sy);

  const k = Math.min(1, PREVIEW_CAP / sw, PREVIEW_CAP / sh);
  const cw = Math.max(1, Math.round(sw * k));
  const ch = Math.max(1, Math.round(sh * k));
  canvas.width = cw;
  canvas.height = ch;

  const ctx = canvas.getContext("2d");
  if (!ctx) return;
  ctx.clearRect(0, 0, cw, ch);
  // JPG 无 alpha:预览也按背景填充色合成,所见即所得。
  if (store.output.format === "jpg") {
    ctx.fillStyle = store.output.jpgBg;
    ctx.fillRect(0, 0, cw, ch);
  }
  ctx.drawImage(el, sx, sy, sw, sh, 0, 0, cw, ch);
}

function setFill(slider: HTMLInputElement): void {
  const min = Number(slider.min || "0");
  const max = Number(slider.max || "100");
  const pct = max > min ? ((Number(slider.value) - min) / (max - min)) * 100 : 0;
  slider.style.setProperty("--fill", `${pct}%`);
}
