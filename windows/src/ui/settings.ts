// 设置弹层 —— 语言、主题、关于。

import { getVersion } from "@tauri-apps/api/app";
import { getLocale, setLocale } from "../i18n";
import type { Locale } from "../i18n";
import { getThemePref, setTheme } from "../theme";
import type { ThemePref } from "../types";

const modal = document.getElementById("settings-modal") as HTMLElement;
const langSeg = document.getElementById("settings-lang") as HTMLElement;
const themeSeg = document.getElementById("settings-theme") as HTMLElement;
const versionEl = document.getElementById("settings-version") as HTMLElement;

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
