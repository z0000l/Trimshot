// 应用配置持久化 —— 替代分散在各模块里的 localStorage。
// 文件位置:%AppData%/com.trimshot.app/config.json(Windows)
//
// 启动时 main.ts 先 await loadFromDisk();各模块通过 getValue / setValue 读写。
// 写盘 fire-and-forget,失败仅 console.warn。
// 旧版 localStorage 内容会被一次性迁移进来。

import * as api from "./api";

type ConfigData = Record<string, unknown>;

let data: ConfigData = {};
let loaded = false;

/** 启动期调用一次:读盘 + 把旧版 localStorage 内容迁移进来。 */
export async function loadFromDisk(): Promise<void> {
  try {
    const raw = await api.loadConfig();
    if (raw && typeof raw === "object") data = raw as ConfigData;
  } catch (err) {
    console.warn("加载配置失败,使用默认值", err);
  }
  migrateLocalStorage();
  loaded = true;
}

/** 旧版 localStorage 内容并入 —— 不覆盖配置文件里已有值。 */
function migrateLocalStorage(): void {
  if (typeof localStorage === "undefined") return;
  try {
    const theme = localStorage.getItem("trimshot.theme");
    if (theme && data.theme === undefined) data.theme = theme;
    const locale = localStorage.getItem("trimshot.locale");
    if (locale && data.locale === undefined) data.locale = locale;
    const output = localStorage.getItem("trimshot.output");
    if (output && data.output === undefined) {
      try {
        data.output = JSON.parse(output);
      } catch {
        /* 忽略损坏的 JSON */
      }
    }
  } catch {
    /* 存储不可用 */
  }
}

export function getValue<T = unknown>(key: string): T | undefined {
  return data[key] as T | undefined;
}

/** 写一个 key + 立即触发持盘(fire-and-forget)。启动期前的写入会延迟到 loaded 后。 */
export function setValue(key: string, value: unknown): void {
  data[key] = value;
  if (!loaded) return; // 启动期未读盘完不要回写,避免覆盖磁盘内容
  void api.saveConfig(data).catch((err) => {
    console.warn("保存配置失败", err);
  });
}
