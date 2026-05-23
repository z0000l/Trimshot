// 应用中心状态。

import * as config from "./config";
import type { CropParams, OutputConfig, QueueItem } from "./types";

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

/** 出厂默认的裁剪参数 —— 当 config 里没有用户自定义默认值时回落到这里。 */
function factoryDefaults(): CropParams {
  return { fuzz: 12, padding: 0, bgColor: null, mode: "solid" };
}

function loadOutput(): OutputConfig {
  const saved = config.getValue<Partial<OutputConfig>>("output");
  return saved ? { ...defaultOutput(), ...saved } : defaultOutput();
}

function loadDefaults(): CropParams {
  const saved = config.getValue<Partial<CropParams>>("defaults");
  return saved ? { ...factoryDefaults(), ...saved } : factoryDefaults();
}

export const store: {
  items: QueueItem[];
  currentId: string | null;
  output: OutputConfig;
  defaults: CropParams;
} = {
  items: [],
  currentId: null,
  // 占位默认,等 bootstrap 调用 reloadOutput / reloadDefaults 后再用 config 的值覆盖。
  output: defaultOutput(),
  defaults: factoryDefaults(),
};

/** bootstrap 阶段(config 读盘完成后)用 config 内容刷新 output。 */
export function reloadOutput(): void {
  store.output = loadOutput();
}

/** bootstrap 阶段刷新默认裁剪参数。 */
export function reloadDefaults(): void {
  store.defaults = loadDefaults();
}

/** 持久化导出配置到 config 文件。 */
export function saveOutput(): void {
  config.setValue("output", store.output as unknown as Record<string, unknown>);
}

/** 持久化默认裁剪参数到 config 文件。 */
export function saveDefaults(): void {
  config.setValue("defaults", store.defaults as unknown as Record<string, unknown>);
}

/** 深拷贝当前默认值,给新建队列项用 —— bgColor 是数组,必须拷贝引用安全。 */
export function defaultsClone(): CropParams {
  const d = store.defaults;
  return {
    fuzz: d.fuzz,
    padding: d.padding,
    mode: d.mode,
    bgColor: d.bgColor ? [d.bgColor[0], d.bgColor[1], d.bgColor[2], d.bgColor[3]] : null,
  };
}

export function currentItem(): QueueItem | null {
  return store.items.find((i) => i.id === store.currentId) ?? null;
}

export function findItem(id: string): QueueItem | null {
  return store.items.find((i) => i.id === id) ?? null;
}
