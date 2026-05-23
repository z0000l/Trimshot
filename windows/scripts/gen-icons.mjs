// 零依赖图标生成器:手写 PNG / ICO 编码,产出 Tauri 所需的应用图标。
// 设计:靛蓝圆角方底 + 白色裁剪角标(crop marks),呼应产品语义。
// 用法:node scripts/gen-icons.mjs

import { deflateSync } from "node:zlib";
import { writeFileSync, mkdirSync } from "node:fs";
import { fileURLToPath } from "node:url";

const ICON_DIR = fileURLToPath(new URL("../src-tauri/icons/", import.meta.url));
const ACCENT = [76, 111, 255]; // #4C6FFF
const WHITE = [255, 255, 255];

// ---- CRC32 ----
const crcTable = (() => {
  const t = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    t[n] = c >>> 0;
  }
  return t;
})();
function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) c = crcTable[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

// ---- PNG ----
function pngChunk(type, data) {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length);
  const typeBuf = Buffer.from(type, "ascii");
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(Buffer.concat([typeBuf, data])));
  return Buffer.concat([len, typeBuf, data, crc]);
}

// 判断浮点坐标是否在圆角方形内(圆角矩形 = 内缩矩形与圆盘的 Minkowski 和)。
function inRounded(x, y, size, rad) {
  const dx = Math.max(rad - x, x - (size - rad), 0);
  const dy = Math.max(rad - y, y - (size - rad), 0);
  return dx * dx + dy * dy <= rad * rad;
}

// 判断坐标是否落在两个对角裁剪角标上。
function inCropMarks(x, y, size) {
  const inset = size * 0.28;
  const t = size * 0.092;
  const arm = size * 0.24;
  const tl =
    (x >= inset && x <= inset + arm && y >= inset && y <= inset + t) ||
    (x >= inset && x <= inset + t && y >= inset && y <= inset + arm);
  const e = size - inset;
  const br =
    (x >= e - arm && x <= e && y >= e - t && y <= e) ||
    (x >= e - t && x <= e && y >= e - arm && y <= e);
  return tl || br;
}

// 单个采样点的颜色:透明 / 白角标 / 靛蓝底。
function sample(x, y, size) {
  const rad = size * 0.225;
  if (!inRounded(x, y, size, rad)) return null; // 透明
  if (inCropMarks(x, y, size)) return WHITE;
  return ACCENT;
}

// 生成 size×size 的 RGBA PNG,3×3 超采样做抗锯齿。
function makePng(size) {
  const raw = Buffer.alloc(size * (size * 4 + 1));
  let o = 0;
  for (let y = 0; y < size; y++) {
    raw[o++] = 0; // 行过滤器:none
    for (let x = 0; x < size; x++) {
      let opaque = 0;
      let sr = 0, sg = 0, sb = 0;
      for (let sy = 0; sy < 3; sy++) {
        for (let sx = 0; sx < 3; sx++) {
          const c = sample(x + (sx + 0.5) / 3, y + (sy + 0.5) / 3, size);
          if (c) {
            opaque++;
            sr += c[0];
            sg += c[1];
            sb += c[2];
          }
        }
      }
      const a = Math.round((opaque / 9) * 255);
      raw[o++] = opaque ? Math.round(sr / opaque) : 0;
      raw[o++] = opaque ? Math.round(sg / opaque) : 0;
      raw[o++] = opaque ? Math.round(sb / opaque) : 0;
      raw[o++] = a;
    }
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(size, 0);
  ihdr.writeUInt32BE(size, 4);
  ihdr[8] = 8; // bit depth
  ihdr[9] = 6; // color type: RGBA
  const idat = deflateSync(raw, { level: 9 });
  const sig = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  return Buffer.concat([
    sig,
    pngChunk("IHDR", ihdr),
    pngChunk("IDAT", idat),
    pngChunk("IEND", Buffer.alloc(0)),
  ]);
}

// 把一张 256×256 PNG 包成单条目 ICO(PNG 压缩条目,Windows Vista+ 支持)。
function makeIco(png256) {
  const header = Buffer.alloc(6);
  header.writeUInt16LE(0, 0); // reserved
  header.writeUInt16LE(1, 2); // type: icon
  header.writeUInt16LE(1, 4); // count
  const entry = Buffer.alloc(16);
  entry[0] = 0; // width 0 => 256
  entry[1] = 0; // height 0 => 256
  entry[2] = 0; // palette
  entry[3] = 0; // reserved
  entry.writeUInt16LE(1, 4); // color planes
  entry.writeUInt16LE(32, 6); // bits per pixel
  entry.writeUInt32LE(png256.length, 8); // size of image data
  entry.writeUInt32LE(22, 12); // offset = 6 + 16
  return Buffer.concat([header, entry, png256]);
}

mkdirSync(ICON_DIR, { recursive: true });

const png32 = makePng(32);
const png128 = makePng(128);
const png256 = makePng(256);

writeFileSync(ICON_DIR + "32x32.png", png32);
writeFileSync(ICON_DIR + "128x128.png", png128);
writeFileSync(ICON_DIR + "128x128@2x.png", png256);
writeFileSync(ICON_DIR + "icon.ico", makeIco(png256));

console.log("已生成图标:32x32.png / 128x128.png / 128x128@2x.png / icon.ico");
