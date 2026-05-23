// 简易 i18n 框架。默认 zh-CN(中文显示名"裁图大师"),en-US 留作占位。
//
// 用法:
//   1. 启动时调用 initI18n();
//   2. HTML 元素加 `data-i18n="key"`  → applyDom 写入 textContent;
//      加 `data-i18n-title="key"`     → 写入 title 提示。
//   3. 代码里用 t("key") 取当前语言文本;
//   4. setLocale("en-US") 切换并持久化(M6 加入 UI 切换器后填充翻译)。

const STORE_KEY = "trimshot.locale";

export type Locale = "zh-CN" | "en-US";

const DICT: Record<Locale, Record<string, string>> = {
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
    "settings.about": "关于",
    "settings.close": "关闭",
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
    "settings.about": "About",
    "settings.close": "Close",
  },
};

let current: Locale = "zh-CN";

export function initI18n(): void {
  const saved = localStorage.getItem(STORE_KEY);
  if (saved === "zh-CN" || saved === "en-US") current = saved;
  applyDom();
}

export function setLocale(locale: Locale): void {
  current = locale;
  try {
    localStorage.setItem(STORE_KEY, locale);
  } catch {
    /* 存储不可用 */
  }
  applyDom();
}

export function getLocale(): Locale {
  return current;
}

/** 取当前语言文本;缺失时回退到 zh-CN,再缺失返回 key 自身。 */
export function t(key: string): string {
  return DICT[current]?.[key] ?? DICT["zh-CN"]?.[key] ?? key;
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
