// 应用中心状态。

import type { OutputConfig, QueueItem } from "./types";

const OUTPUT_KEY = "trimshot.output";

function loadOutput(): OutputConfig {
  const fallback: OutputConfig = {
    format: "png",
    quality: 90,
    jpgBg: "#ffffff",
    naming: "{name}_trimmed",
    outDir: null,
    deleteOriginal: false,
  };
  try {
    const raw = localStorage.getItem(OUTPUT_KEY);
    if (raw) {
      const saved = JSON.parse(raw) as Partial<OutputConfig>;
      return { ...fallback, ...saved };
    }
  } catch {
    /* 忽略损坏的存储 */
  }
  return fallback;
}

export const store: {
  items: QueueItem[];
  currentId: string | null;
  output: OutputConfig;
} = {
  items: [],
  currentId: null,
  output: loadOutput(),
};

/** 持久化导出配置(主题、默认参数的完整持久化在 M6)。 */
export function saveOutput(): void {
  try {
    localStorage.setItem(OUTPUT_KEY, JSON.stringify(store.output));
  } catch {
    /* 存储不可用时静默 */
  }
}

export function currentItem(): QueueItem | null {
  return store.items.find((i) => i.id === store.currentId) ?? null;
}

export function findItem(id: string): QueueItem | null {
  return store.items.find((i) => i.id === id) ?? null;
}
