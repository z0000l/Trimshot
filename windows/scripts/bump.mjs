// 一键同步 windows/{package.json, src-tauri/Cargo.toml, src-tauri/Cargo.lock,
// src-tauri/tauri.conf.json} 四处的版本号。
//
// 约定:feat → minor,fix / chore / docs / refactor / style / test → patch,
// 不兼容改动 → major(0.x 期间可酌情用 minor 代表破坏性变更)。
//
// 用法(在 windows/ 目录):
//   node scripts/bump.mjs patch|minor|major
// 也可走 npm 别名:
//   npm run bump:patch / bump:minor / bump:major

import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const KIND = process.argv[2];
if (!["patch", "minor", "major"].includes(KIND)) {
  console.error("用法: node scripts/bump.mjs patch|minor|major");
  process.exit(1);
}

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = join(HERE, "..");

function next(v) {
  const [a, b, c] = v.split(".").map(Number);
  if (KIND === "major") return `${a + 1}.0.0`;
  if (KIND === "minor") return `${a}.${b + 1}.0`;
  return `${a}.${b}.${c + 1}`;
}

// 1. package.json
const pkgPath = join(ROOT, "package.json");
const pkg = JSON.parse(readFileSync(pkgPath, "utf8"));
const prev = pkg.version;
const v = next(prev);
pkg.version = v;
writeFileSync(pkgPath, JSON.stringify(pkg, null, 2) + "\n");

// 2. Cargo.toml —— 只替换首处 `version = "..."`(即 [package] 段)
const cargoPath = join(ROOT, "src-tauri/Cargo.toml");
const cargo = readFileSync(cargoPath, "utf8");
const cargoNext = cargo.replace(/^version\s*=\s*"[^"]+"/m, `version = "${v}"`);
if (cargoNext === cargo) {
  console.error("Cargo.toml: 未找到 version 字段");
  process.exit(2);
}
writeFileSync(cargoPath, cargoNext);

// 3. tauri.conf.json
const tauriPath = join(ROOT, "src-tauri/tauri.conf.json");
const tauri = JSON.parse(readFileSync(tauriPath, "utf8"));
tauri.version = v;
writeFileSync(tauriPath, JSON.stringify(tauri, null, 2) + "\n");

// 4. Cargo.lock —— 仅同步 trimshot 包(若 lock 已生成)
const lockPath = join(ROOT, "src-tauri/Cargo.lock");
if (existsSync(lockPath)) {
  const lock = readFileSync(lockPath, "utf8");
  const lockNext = lock.replace(
    /(\[\[package\]\]\s*\nname\s*=\s*"trimshot"\s*\nversion\s*=\s*)"[^"]+"/,
    `$1"${v}"`,
  );
  if (lockNext !== lock) writeFileSync(lockPath, lockNext);
}

console.log(`${prev} → ${v}`);
