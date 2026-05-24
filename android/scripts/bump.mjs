// 一键同步 android/app/build.gradle.kts 的 versionName + versionCode。
//
// 用法(在 android/ 目录):
//   node scripts/bump.mjs patch|minor|major
//
// 约定:feat → minor,fix / chore / docs / refactor / style / test → patch,
// 不兼容改动 → major(0.x 期间可酌情用 minor 代表破坏性变更)。
// versionCode 每次任何 bump 都 +1,与 versionName 解耦,保证 Play / OTA 升级单调递增。

import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const KIND = process.argv[2];
if (!["patch", "minor", "major"].includes(KIND)) {
  console.error("用法: node scripts/bump.mjs patch|minor|major");
  process.exit(1);
}

const HERE = dirname(fileURLToPath(import.meta.url));
const GRADLE = join(HERE, "..", "app", "build.gradle.kts");

function next(v) {
  const [a, b, c] = v.split(".").map(Number);
  if (KIND === "major") return `${a + 1}.0.0`;
  if (KIND === "minor") return `${a}.${b + 1}.0`;
  return `${a}.${b}.${c + 1}`;
}

let src = readFileSync(GRADLE, "utf8");

const nameMatch = src.match(/versionName\s*=\s*"([^"]+)"/);
const codeMatch = src.match(/versionCode\s*=\s*(\d+)/);
if (!nameMatch || !codeMatch) {
  console.error("无法解析 versionName / versionCode");
  process.exit(2);
}
const prevName = nameMatch[1];
const prevCode = Number(codeMatch[1]);
const nextName = next(prevName);
const nextCode = prevCode + 1;

src = src.replace(/versionName\s*=\s*"[^"]+"/, `versionName = "${nextName}"`);
src = src.replace(/versionCode\s*=\s*\d+/, `versionCode = ${nextCode}`);
writeFileSync(GRADLE, src);

console.log(`${prevName} (code ${prevCode}) → ${nextName} (code ${nextCode})`);
