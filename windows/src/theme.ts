// 主题管理:浅色 / 深色 / 跟随系统三态,偏好持久化到 localStorage。

import type { ThemePref } from "./types";

const STORE_KEY = "trimshot.theme";
const ORDER: ThemePref[] = ["light", "dark", "system"];

let pref: ThemePref = "system";
const media = window.matchMedia("(prefers-color-scheme: dark)");

/** 把当前偏好解析为实际生效的主题并写到 <html data-theme>。 */
function apply(): void {
  const effective = pref === "system" ? (media.matches ? "dark" : "light") : pref;
  document.documentElement.dataset.theme = effective;
}

/** 初始化:读取存储的偏好,监听系统主题变化。 */
export function initTheme(): void {
  const saved = localStorage.getItem(STORE_KEY) as ThemePref | null;
  if (saved && ORDER.includes(saved)) {
    pref = saved;
  }
  media.addEventListener("change", () => {
    if (pref === "system") apply();
  });
  apply();
}

/** 在 浅色 → 深色 → 跟随系统 之间循环切换,返回新偏好。 */
export function cycleTheme(): ThemePref {
  const next = ORDER[(ORDER.indexOf(pref) + 1) % ORDER.length];
  pref = next;
  localStorage.setItem(STORE_KEY, pref);
  apply();
  return pref;
}

export function getThemePref(): ThemePref {
  return pref;
}

/** 直接设置主题偏好(供设置面板用)。 */
export function setTheme(next: ThemePref): void {
  if (!ORDER.includes(next)) return;
  pref = next;
  try {
    localStorage.setItem(STORE_KEY, pref);
  } catch {
    /* 存储不可用 */
  }
  apply();
}

const LABELS: Record<ThemePref, string> = {
  light: "浅色主题",
  dark: "深色主题",
  system: "跟随系统",
};

export function themeLabel(): string {
  return LABELS[pref];
}
