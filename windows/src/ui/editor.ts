// 中间编辑区:工具栏 + 画布 + 红色裁剪框(八手柄拖拽)+ 缩放 / 平移 + 内容边吸附。

import type { CropMode, CropParams, CropRect, Rgba, SnapData } from "../types";
import { clamp, hexToRgb, rgbToHex } from "../util";
import { onLocaleChange, t } from "../i18n";

export interface EditorHandlers {
  onModeChange(mode: CropMode): void;
  onFuzzChange(fuzz: number): void;
  onPaddingChange(padding: number): void;
  onBgColorChange(color: Rgba | null): void;
  onRedetect(): void;
  /** committed=true 表示拖拽结束(pointerup) */
  onRectChange(rect: CropRect, committed: boolean): void;
}

/** 裁剪框最小边长(原图像素) */
const MIN_SIZE = 8;
/** 适应窗口时画布四周保留的留白(CSS 像素) */
const STAGE_PAD = 16;
/** 单档缩放系数(滚轮一格 / 按钮一次) */
const ZOOM_STEP = 1.2;
/** 最大缩放:相对 1:1 与适应缩放中较大者的倍数 */
const MAX_ZOOM_FACTOR = 8;
/** 吸附触发的屏幕距离阈值(显示像素);转 image px 时除以 scale */
const SNAP_RANGE_PX = 10;
/** 后端 SnapData 中"该行/列无有效像素"的哨兵值(对应 Rust 的 u32::MAX) */
const SNAP_SENTINEL = 0xffffffff;

const stage = document.getElementById("editor-stage") as HTMLElement;
const view = document.getElementById("editor-view") as HTMLElement;
const imageEl = document.getElementById("editor-image") as HTMLImageElement;
const frame = document.getElementById("crop-frame") as HTMLElement;
const dimsEl = document.getElementById("crop-dims") as HTMLElement;
const messageEl = document.getElementById("editor-message") as HTMLElement;
const coordReadout = document.getElementById("coord-readout") as HTMLElement;
const sizeReadout = document.getElementById("size-readout") as HTMLElement;
const snapPill = document.getElementById("snap-pill") as HTMLElement;

const modeSeg = document.getElementById("mode-seg") as HTMLElement;
const redetectBtn = document.getElementById("redetect-btn") as HTMLButtonElement;
const fuzzSlider = document.getElementById("fuzz-slider") as HTMLInputElement;
const fuzzValue = document.getElementById("fuzz-value") as HTMLElement;
const paddingSlider = document.getElementById("padding-slider") as HTMLInputElement;
const paddingValue = document.getElementById("padding-value") as HTMLElement;
const bgColorInput = document.getElementById("bg-color") as HTMLInputElement;
const bgAutoBtn = document.getElementById("bg-auto") as HTMLButtonElement;

const zoomOutBtn = document.getElementById("zoom-out") as HTMLButtonElement;
const zoomInBtn = document.getElementById("zoom-in") as HTMLButtonElement;
const zoomPctBtn = document.getElementById("zoom-pct") as HTMLButtonElement;
const zoomFitBtn = document.getElementById("zoom-fit") as HTMLButtonElement;

let handlers: EditorHandlers;
let imgW = 1;
let imgH = 1;
let rect: CropRect = { x: 0, y: 0, width: 1, height: 1 };
/** 显示像素 / 原图像素 */
let scale = 1;
/** "适应窗口"对应的缩放值 */
let fitScaleVal = 1;
/** 画布左上角相对舞台的偏移(CSS 像素) */
let tx = 0;
let ty = 0;
/** true 时缩放跟随"适应窗口";用户手动缩放后变 false */
let fitMode = true;
let hasImage = false;
/** 是否按住空格(临时平移模式) */
let spaceHeld = false;
/** 是否正在平移拖拽 */
let panning = false;
let resizeRaf = 0;
/** 当前图片的吸附数据(null = 还没检测出来) */
let snap: SnapData | null = null;
/** 是否暂时关闭吸附(按住 Shift) */
let snapDisabled = false;

export function mountEditor(h: EditorHandlers): void {
  handlers = h;

  modeSeg.addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest(".seg__btn") as HTMLElement | null;
    if (btn?.dataset.mode) handlers.onModeChange(btn.dataset.mode as CropMode);
  });

  redetectBtn.addEventListener("click", () => handlers.onRedetect());

  fuzzSlider.addEventListener("input", () => {
    const v = Number(fuzzSlider.value);
    fuzzValue.textContent = String(v);
    setFill(fuzzSlider);
    handlers.onFuzzChange(v);
  });

  paddingSlider.addEventListener("input", () => {
    const v = Number(paddingSlider.value);
    paddingValue.textContent = `${v} px`;
    setFill(paddingSlider);
    handlers.onPaddingChange(v);
  });

  bgColorInput.addEventListener("input", () => {
    bgAutoBtn.classList.remove("is-active");
    const [r, g, b] = hexToRgb(bgColorInput.value);
    handlers.onBgColorChange([r, g, b, 255]);
  });

  bgAutoBtn.addEventListener("click", () => {
    bgAutoBtn.classList.add("is-active");
    handlers.onBgColorChange(null);
  });

  frame.addEventListener("pointerdown", onFramePointerDown);

  // 缩放 / 平移
  stage.addEventListener("wheel", onWheel, { passive: false });
  stage.addEventListener("pointerdown", onStagePointerDown);
  zoomInBtn.addEventListener("click", () => zoomStep(1));
  zoomOutBtn.addEventListener("click", () => zoomStep(-1));
  zoomPctBtn.addEventListener("click", () => zoomTo(1));
  zoomFitBtn.addEventListener("click", fitToWindow);

  window.addEventListener("keydown", onKeyDown);
  window.addEventListener("keyup", onKeyUp);
  window.addEventListener("blur", onBlur);
  window.addEventListener("resize", onResize);

  // 语言切换时刷新底部读数(裁剪坐标 / 输出 ...)。
  onLocaleChange(() => {
    if (hasImage) positionFrame();
  });
}

/** 切换显示一张图片。 */
export function setImage(opts: { preview: string; width: number; height: number }): void {
  imgW = Math.max(1, opts.width);
  imgH = Math.max(1, opts.height);
  hasImage = true;
  frame.hidden = false;
  fitMode = true; // 换图回到"适应窗口"
  snap = null; // 等下一次 setSnap 注入新图的吸附数据

  view.classList.add("is-switching");
  const reveal = () => view.classList.remove("is-switching");
  imageEl.onload = reveal;
  imageEl.src = opts.preview;
  // 兜底:onload 未触发也能恢复
  setTimeout(reveal, 420);

  relayout();
}

/** 由原图坐标矩形更新裁剪框。 */
export function setRect(r: CropRect): void {
  rect = clampRect(r);
  positionFrame();
}

/** 设置当前图片的吸附数据(detect 返回的 snap 字段;无数据时传 null)。 */
export function setSnap(s: SnapData | null): void {
  snap = s;
}

/** 同步工具栏控件到给定参数。 */
export function setParams(params: CropParams): void {
  for (const btn of modeSeg.querySelectorAll<HTMLElement>(".seg__btn")) {
    btn.classList.toggle("is-active", btn.dataset.mode === params.mode);
    btn.setAttribute("aria-selected", String(btn.dataset.mode === params.mode));
  }
  fuzzSlider.value = String(params.fuzz);
  fuzzValue.textContent = String(params.fuzz);
  setFill(fuzzSlider);
  paddingSlider.value = String(params.padding);
  paddingValue.textContent = `${params.padding} px`;
  setFill(paddingSlider);

  if (params.bgColor) {
    bgAutoBtn.classList.remove("is-active");
    bgColorInput.value = rgbToHex(params.bgColor[0], params.bgColor[1], params.bgColor[2]);
  } else {
    bgAutoBtn.classList.add("is-active");
  }
}

/** 自动模式下回显采样得到的背景色。 */
export function setSampledBg(rgba: Rgba): void {
  if (bgAutoBtn.classList.contains("is-active")) {
    bgColorInput.value = rgbToHex(rgba[0], rgba[1], rgba[2]);
  }
}

/** 显示 / 隐藏编辑区消息横幅。 */
export function showMessage(text: string | null): void {
  if (text) {
    messageEl.textContent = `⚠ ${text}`;
    messageEl.hidden = false;
  } else {
    messageEl.hidden = true;
  }
}

// ---- 布局与缩放 ----

function onResize(): void {
  if (resizeRaf) cancelAnimationFrame(resizeRaf);
  resizeRaf = requestAnimationFrame(() => {
    resizeRaf = 0;
    relayout();
  });
}

function stageSize(): { w: number; h: number } {
  return {
    w: Math.max(1, stage.clientWidth),
    h: Math.max(1, stage.clientHeight),
  };
}

/** 计算"适应窗口"缩放值。 */
function computeFitScale(): number {
  const { w, h } = stageSize();
  const s = Math.min((w - STAGE_PAD * 2) / imgW, (h - STAGE_PAD * 2) / imgH);
  return isFinite(s) && s > 0 ? s : 1;
}

/** 把缩放值钳制到允许区间。 */
function clampScale(s: number): number {
  const lo = Math.min(fitScaleVal, 1);
  const hi = Math.max(fitScaleVal, 1) * MAX_ZOOM_FACTOR;
  return clamp(s, lo, hi);
}

/** 重新计算缩放并铺排画布。 */
function relayout(): void {
  if (!hasImage) return;
  fitScaleVal = computeFitScale();
  scale = fitMode ? fitScaleVal : clampScale(scale);
  applyView();
}

/** 把当前 scale / tx / ty 写入 DOM,并钳制平移偏移。 */
function applyView(): void {
  const vw = imgW * scale;
  const vh = imgH * scale;
  const { w: sw, h: sh } = stageSize();
  // 小于视口则居中,大于视口则限制在可视范围内。
  tx = vw <= sw ? (sw - vw) / 2 : clamp(tx, sw - vw, 0);
  ty = vh <= sh ? (sh - vh) / 2 : clamp(ty, sh - vh, 0);
  view.style.width = `${vw}px`;
  view.style.height = `${vh}px`;
  view.style.left = `${tx}px`;
  view.style.top = `${ty}px`;
  stage.classList.toggle("is-pannable", vw > sw + 0.5 || vh > sh + 0.5);
  positionFrame();
  zoomPctBtn.textContent = `${Math.round(scale * 100)}%`;
}

/** 缩放到 target,保持舞台坐标 (ax, ay) 处的像素位置不动。 */
function setScaleAround(target: number, ax: number, ay: number): void {
  if (!hasImage) return;
  const next = clampScale(target);
  if (Math.abs(next - scale) < 1e-6) return;
  // 锚点处的原图坐标,缩放后必须仍落在同一屏幕位置。
  const ix = (ax - tx) / scale;
  const iy = (ay - ty) / scale;
  scale = next;
  fitMode = false;
  tx = ax - ix * scale;
  ty = ay - iy * scale;
  applyView();
}

/** 以舞台中心为锚点缩放一档。 */
function zoomStep(dir: 1 | -1): void {
  if (!hasImage) return;
  const { w, h } = stageSize();
  setScaleAround(scale * (dir > 0 ? ZOOM_STEP : 1 / ZOOM_STEP), w / 2, h / 2);
}

/** 以舞台中心为锚点缩放到指定值。 */
function zoomTo(target: number): void {
  if (!hasImage) return;
  const { w, h } = stageSize();
  setScaleAround(target, w / 2, h / 2);
}

/** 恢复"适应窗口"。 */
function fitToWindow(): void {
  if (!hasImage) return;
  fitMode = true;
  relayout();
}

function onWheel(e: WheelEvent): void {
  if (!hasImage || e.deltaY === 0) return;
  e.preventDefault();
  const r = stage.getBoundingClientRect();
  const factor = e.deltaY < 0 ? ZOOM_STEP : 1 / ZOOM_STEP;
  setScaleAround(scale * factor, e.clientX - r.left, e.clientY - r.top);
}

// ---- 平移 / 键盘修饰键 ----

function onStagePointerDown(e: PointerEvent): void {
  if (!hasImage || panning) return;
  const onFrame = !!(e.target as HTMLElement).closest("#crop-frame");
  const wantPan = e.button === 1 || (e.button === 0 && spaceHeld);
  // 中键 / 空格 → 任意位置平移;左键落在裁剪框外的空白 → 平移。
  if (!wantPan && !(e.button === 0 && !onFrame)) return;
  e.preventDefault();

  panning = true;
  stage.classList.add("is-panning");
  const startX = e.clientX;
  const startY = e.clientY;
  const baseTx = tx;
  const baseTy = ty;
  stage.setPointerCapture(e.pointerId);

  const onMove = (ev: PointerEvent): void => {
    tx = baseTx + (ev.clientX - startX);
    ty = baseTy + (ev.clientY - startY);
    applyView();
  };
  const onUp = (ev: PointerEvent): void => {
    panning = false;
    stage.classList.remove("is-panning");
    try {
      stage.releasePointerCapture(ev.pointerId);
    } catch {
      /* 指针已释放 */
    }
    stage.removeEventListener("pointermove", onMove);
    stage.removeEventListener("pointerup", onUp);
    stage.removeEventListener("pointercancel", onUp);
  };
  stage.addEventListener("pointermove", onMove);
  stage.addEventListener("pointerup", onUp);
  stage.addEventListener("pointercancel", onUp);
}

function onKeyDown(e: KeyboardEvent): void {
  // Shift:临时关闭吸附 + 弹出长驻提示条
  if (e.key === "Shift" && !snapDisabled) {
    snapDisabled = true;
    snapPill.hidden = false;
  }
  // 空格:临时平移模式
  if (e.code === "Space" && !spaceHeld) {
    const t = e.target as HTMLElement | null;
    if (t && (t.tagName === "INPUT" || t.tagName === "TEXTAREA")) return;
    spaceHeld = true;
    stage.classList.add("is-space");
    e.preventDefault(); // 阻止空格滚动 / 触发聚焦的按钮
  }
}

function onKeyUp(e: KeyboardEvent): void {
  if (e.key === "Shift") releaseShift();
  if (e.code === "Space") releaseSpace();
}

function onBlur(): void {
  // 焦点离开窗口时一并清掉修饰键状态,避免松手没被监听到。
  releaseSpace();
  releaseShift();
}

function releaseSpace(): void {
  if (!spaceHeld) return;
  spaceHeld = false;
  stage.classList.remove("is-space");
}

function releaseShift(): void {
  if (!snapDisabled) return;
  snapDisabled = false;
  snapPill.hidden = true;
}

// ---- 裁剪框拖拽 ----

function onFramePointerDown(e: PointerEvent): void {
  if (!hasImage) return;
  // 中键 / 按住空格 → 不抢事件,交给舞台平移。
  if (e.button !== 0 || spaceHeld) return;
  const target = e.target as HTMLElement;
  const handle = target.dataset.handle ?? "move";
  e.preventDefault();

  const startX = e.clientX;
  const startY = e.clientY;
  const start: CropRect = { ...rect };
  const handleEl = handle !== "move" ? target : null;
  handleEl?.classList.add("is-active");
  frame.setPointerCapture(e.pointerId);

  const onMove = (ev: PointerEvent): void => {
    const dx = (ev.clientX - startX) / scale;
    const dy = (ev.clientY - startY) / scale;
    rect = handle === "move" ? moveRect(start, dx, dy) : resizeRect(start, handle, dx, dy);
    positionFrame();
    handlers.onRectChange(rect, false);
  };
  const onUp = (ev: PointerEvent): void => {
    try {
      frame.releasePointerCapture(ev.pointerId);
    } catch {
      /* 指针已释放 */
    }
    handleEl?.classList.remove("is-active");
    frame.removeEventListener("pointermove", onMove);
    frame.removeEventListener("pointerup", onUp);
    frame.removeEventListener("pointercancel", onUp);
    handlers.onRectChange(rect, true);
  };
  frame.addEventListener("pointermove", onMove);
  frame.addEventListener("pointerup", onUp);
  frame.addEventListener("pointercancel", onUp);
}

function positionFrame(): void {
  frame.style.left = `${rect.x * scale}px`;
  frame.style.top = `${rect.y * scale}px`;
  frame.style.width = `${rect.width * scale}px`;
  frame.style.height = `${rect.height * scale}px`;
  dimsEl.textContent = `${rect.width} × ${rect.height}`;
  coordReadout.textContent =
    `${t("editor.coord")} (${rect.x}, ${rect.y}) → (${rect.x + rect.width}, ${rect.y + rect.height})`;
  sizeReadout.textContent = `${t("editor.output")} ${rect.width} × ${rect.height} px`;
}

function clampRect(r: CropRect): CropRect {
  const minW = Math.min(MIN_SIZE, imgW);
  const minH = Math.min(MIN_SIZE, imgH);
  const w = clamp(Math.round(r.width), minW, imgW);
  const h = clamp(Math.round(r.height), minH, imgH);
  const x = clamp(Math.round(r.x), 0, imgW - w);
  const y = clamp(Math.round(r.y), 0, imgH - h);
  return { x, y, width: w, height: h };
}

function setFill(slider: HTMLInputElement): void {
  const min = Number(slider.min || "0");
  const max = Number(slider.max || "100");
  const pct = max > min ? ((Number(slider.value) - min) / (max - min)) * 100 : 0;
  slider.style.setProperty("--fill", `${pct}%`);
}

// ---- 吸附 ----
//
// 后端 detect 返回的 SnapData 给出每一行最左/最右、每一列最上/最下的
// 有效像素位置。拖拽时落点离这些边界小于阈值就吸过去 —— 大留白里自由穿
// 过,接近内容时轻轻贴住。按住 Shift 全局禁用,松开恢复。

/** 在 SnapData 的某段索引区间内取最小有效像素位置(无内容返回 -1)。 */
function rangeMin(arr: number[], lo: number, hi: number): number {
  const a = Math.max(0, Math.floor(lo));
  const b = Math.min(arr.length, Math.ceil(hi));
  let best = -1;
  for (let i = a; i < b; i++) {
    const v = arr[i];
    if (v === SNAP_SENTINEL) continue;
    if (best < 0 || v < best) best = v;
  }
  return best;
}

function rangeMax(arr: number[], lo: number, hi: number): number {
  const a = Math.max(0, Math.floor(lo));
  const b = Math.min(arr.length, Math.ceil(hi));
  let best = -1;
  for (let i = a; i < b; i++) {
    const v = arr[i];
    if (v === SNAP_SENTINEL) continue;
    if (v > best) best = v;
  }
  return best;
}

/** 当前缩放下的吸附阈值,换算到原图像素。 */
function snapRangePx(): number {
  return SNAP_RANGE_PX / Math.max(scale, 1e-6);
}

/** 左边吸附到行内最左侧内容(若在阈值内)。 */
function snapLeft(pos: number, top: number, bottom: number): number {
  if (!snap || snapDisabled) return pos;
  const target = rangeMin(snap.rowMin, top, bottom);
  if (target < 0) return pos;
  return Math.abs(pos - target) < snapRangePx() ? target : pos;
}
function snapRight(pos: number, top: number, bottom: number): number {
  if (!snap || snapDisabled) return pos;
  const target = rangeMax(snap.rowMax, top, bottom);
  if (target < 0) return pos;
  // 右边界为开区间,目标 = 最右像素 + 1
  return Math.abs(pos - (target + 1)) < snapRangePx() ? target + 1 : pos;
}
function snapTop(pos: number, left: number, right: number): number {
  if (!snap || snapDisabled) return pos;
  const target = rangeMin(snap.colMin, left, right);
  if (target < 0) return pos;
  return Math.abs(pos - target) < snapRangePx() ? target : pos;
}
function snapBottom(pos: number, left: number, right: number): number {
  if (!snap || snapDisabled) return pos;
  const target = rangeMax(snap.colMax, left, right);
  if (target < 0) return pos;
  return Math.abs(pos - (target + 1)) < snapRangePx() ? target + 1 : pos;
}

function moveRect(start: CropRect, dx: number, dy: number): CropRect {
  let left = start.x + dx;
  let top = start.y + dy;
  let right = left + start.width;
  let bottom = top + start.height;

  // 整框平移:四条边各算一次吸附目标,X / Y 轴各选最近的应用一次。
  if (snap && !snapDisabled) {
    const r = snapRangePx();
    const sL = rangeMin(snap.rowMin, top, bottom);
    const sR = rangeMax(snap.rowMax, top, bottom);
    let dxAdj: number | null = null;
    if (sL >= 0 && Math.abs(left - sL) < r) dxAdj = sL - left;
    if (sR >= 0) {
      const cand = sR + 1 - right;
      if (Math.abs(cand) < r && (dxAdj === null || Math.abs(cand) < Math.abs(dxAdj))) {
        dxAdj = cand;
      }
    }
    if (dxAdj !== null) {
      left += dxAdj;
      right += dxAdj;
    }
    const sT = rangeMin(snap.colMin, left, right);
    const sB = rangeMax(snap.colMax, left, right);
    let dyAdj: number | null = null;
    if (sT >= 0 && Math.abs(top - sT) < r) dyAdj = sT - top;
    if (sB >= 0) {
      const cand = sB + 1 - bottom;
      if (Math.abs(cand) < r && (dyAdj === null || Math.abs(cand) < Math.abs(dyAdj))) {
        dyAdj = cand;
      }
    }
    if (dyAdj !== null) {
      top += dyAdj;
      bottom += dyAdj;
    }
  }

  return {
    x: clamp(Math.round(left), 0, imgW - start.width),
    y: clamp(Math.round(top), 0, imgH - start.height),
    width: start.width,
    height: start.height,
  };
}

function resizeRect(start: CropRect, handle: string, dx: number, dy: number): CropRect {
  let left = start.x;
  let top = start.y;
  let right = start.x + start.width;
  let bottom = start.y + start.height;
  if (handle.includes("w")) left = start.x + dx;
  if (handle.includes("e")) right = start.x + start.width + dx;
  if (handle.includes("n")) top = start.y + dy;
  if (handle.includes("s")) bottom = start.y + start.height + dy;

  // 仅对正在被拖的边吸附 —— 垂直边按当前竖向区间,水平边按当前横向区间。
  if (handle.includes("w")) left = snapLeft(left, top, bottom);
  if (handle.includes("e")) right = snapRight(right, top, bottom);
  if (handle.includes("n")) top = snapTop(top, left, right);
  if (handle.includes("s")) bottom = snapBottom(bottom, left, right);

  const minW = Math.min(MIN_SIZE, imgW);
  const minH = Math.min(MIN_SIZE, imgH);
  left = clamp(Math.round(left), 0, right - minW);
  top = clamp(Math.round(top), 0, bottom - minH);
  right = clamp(Math.round(right), left + minW, imgW);
  bottom = clamp(Math.round(bottom), top + minH, imgH);
  return { x: left, y: top, width: right - left, height: bottom - top };
}
