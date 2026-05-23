// 设置弹层 —— 语言、主题、默认裁剪参数、关于。

import { getVersion } from "@tauri-apps/api/app";
import { getLocale, setLocale } from "../i18n";
import type { Locale } from "../i18n";
import { getThemePref, setTheme } from "../theme";
import { saveDefaults, store } from "../store";
import type { CropMode, ThemePref } from "../types";

const modal = document.getElementById("settings-modal") as HTMLElement;
const langSeg = document.getElementById("settings-lang") as HTMLElement;
const themeSeg = document.getElementById("settings-theme") as HTMLElement;
const versionEl = document.getElementById("settings-version") as HTMLElement;
const defaultModeSeg = document.getElementById("settings-default-mode") as HTMLElement;
const defaultFuzz = document.getElementById("settings-default-fuzz") as HTMLInputElement;
const defaultFuzzValue = document.getElementById("settings-default-fuzz-value") as HTMLElement;
const defaultPadding = document.getElementById("settings-default-padding") as HTMLInputElement;
const defaultPaddingValue = document.getElementById("settings-default-padding-value") as HTMLElement;

export function mountSettings(): void {
  // 关闭:点遮罩 / 点 ✕ / 按 Esc
  modal.addEventListener("click", (e) => {
    if ((e.target as HTMLElement).dataset.modalClose) closeSettings();
  });
  window.addEventListener("keydown", (e) => {
    if (e.key === "Escape" && !modal.hidden) closeSettings();
  });

  langSeg.addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest(".seg__btn") as HTMLElement | null;
    if (btn?.dataset.lang) {
      setLocale(btn.dataset.lang as Locale);
      syncLangSeg();
    }
  });
  themeSeg.addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest(".seg__btn") as HTMLElement | null;
    if (btn?.dataset.theme) {
      setTheme(btn.dataset.theme as ThemePref);
      syncThemeSeg();
    }
  });

  // 默认裁剪参数 —— 改这里影响"下一张加载的图片"的初始参数,以及"全部重置"。
  defaultModeSeg.addEventListener("click", (e) => {
    const btn = (e.target as HTMLElement).closest(".seg__btn") as HTMLElement | null;
    if (btn?.dataset.mode) {
      store.defaults.mode = btn.dataset.mode as CropMode;
      saveDefaults();
      syncDefaultModeSeg();
    }
  });
  defaultFuzz.addEventListener("input", () => {
    const v = Number(defaultFuzz.value);
    store.defaults.fuzz = v;
    defaultFuzzValue.textContent = String(v);
    setFill(defaultFuzz);
    saveDefaults();
  });
  defaultPadding.addEventListener("input", () => {
    const v = Number(defaultPadding.value);
    store.defaults.padding = v;
    defaultPaddingValue.textContent = `${v} px`;
    setFill(defaultPadding);
    saveDefaults();
  });

  // 版本号:从 Tauri 注入;非 Tauri 环境(纯 Vite 调试)用 fallback。
  getVersion()
    .then((v) => {
      versionEl.textContent = `v${v}`;
    })
    .catch(() => {
      versionEl.textContent = "v?";
    });
}

export function openSettings(): void {
  syncLangSeg();
  syncThemeSeg();
  syncDefaults();
  modal.hidden = false;
}

function closeSettings(): void {
  modal.hidden = true;
}

function syncLangSeg(): void {
  const cur = getLocale();
  for (const btn of langSeg.querySelectorAll<HTMLElement>(".seg__btn")) {
    btn.classList.toggle("is-active", btn.dataset.lang === cur);
  }
}

function syncThemeSeg(): void {
  const cur = getThemePref();
  for (const btn of themeSeg.querySelectorAll<HTMLElement>(".seg__btn")) {
    btn.classList.toggle("is-active", btn.dataset.theme === cur);
  }
}

function syncDefaults(): void {
  syncDefaultModeSeg();
  defaultFuzz.value = String(store.defaults.fuzz);
  defaultFuzzValue.textContent = String(store.defaults.fuzz);
  setFill(defaultFuzz);
  defaultPadding.value = String(store.defaults.padding);
  defaultPaddingValue.textContent = `${store.defaults.padding} px`;
  setFill(defaultPadding);
}

function syncDefaultModeSeg(): void {
  for (const btn of defaultModeSeg.querySelectorAll<HTMLElement>(".seg__btn")) {
    btn.classList.toggle("is-active", btn.dataset.mode === store.defaults.mode);
  }
}

function setFill(slider: HTMLInputElement): void {
  const min = Number(slider.min || "0");
  const max = Number(slider.max || "100");
  const pct = max > min ? ((Number(slider.value) - min) / (max - min)) * 100 : 0;
  slider.style.setProperty("--fill", `${pct}%`);
}
