// 应用中心状态。

import * as config from "./config";
import type { OutputConfig, QueueItem } from "./types";

function defaultOutput(): OutputConfig {
  return {
    format: "png",
    quality: 90,
    jpgBg: "#ffffff",
    naming: "{name}_trimmed",
    outDir: null,
    deleteOriginal: false,
  };
}

function loadOutput(): OutputConfig {
  const saved = config.getValue<Partial<OutputConfig>>("output");
  return saved ? { ...defaultOutput(), ...saved } : defaultOutput();
}

export const store: {
  items: QueueItem[];
  currentId: string | null;
  output: OutputConfig;
} = {
  items: [],
  currentId: null,
  // 占位默认,等 bootstrap 调用 reloadOutput() 再用 config 的值覆盖。
  output: defaultOutput(),
};

/** bootstrap 阶段(config 读盘完成后)用 config 内容刷新 output。 */
export function reloadOutput(): void {
  store.output = loadOutput();
}

/** 持久化导出配置到 config 文件。 */
export function saveOutput(): void {
  config.setValue("output", store.output as unknown as Record<string, unknown>);
}

export function currentItem(): QueueItem | null {
  return store.items.find((i) => i.id === store.currentId) ?? null;
}

export function findItem(id: string): QueueItem | null {
  return store.items.find((i) => i.id === id) ?? null;
}
