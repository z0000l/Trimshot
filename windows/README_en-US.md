🌐 [简体中文](./README.md) | 🇺🇸 [English](./README_en-US.md)

# TrimShot Windows

This is the Windows implementation of TrimShot, built with Tauri 2, Rust, and Vanilla TypeScript. It provides the full desktop workflow: drag images in, auto-detect crop bounds, fine-tune the crop frame, batch export, persist settings, and switch between Chinese and English UI.

For the full project overview, see [`../README_en-US.md`](../README_en-US.md). For the Android app, see [`../android`](../android/).

## Features

- Drag-and-drop files or select images through the system dialog.
- Image queue, thumbnails, status badges, and batch operations.
- Solid trim and smart detection modes.
- Red crop frame, dimmed outside area, and eight draggable handles.
- Mouse-wheel zoom; middle mouse, Space, or blank-area pan.
- Snap-to-content boundaries, with Shift to temporarily suspend snapping.
- PNG / JPG / WebP export.
- Four-worker concurrent batch export.
- Light / dark / follow-system theme.
- Live Chinese / English i18n switching.
- Settings persisted to `%AppData%/com.trimshot.app/config.json`.
- Portable single-file exe builds, plus optional MSI / NSIS installers.

## Requirements

| Dependency | Notes |
|---|---|
| Node.js 18+ | Frontend dependencies and Vite build |
| Rust toolchain | Tauri backend and image processing |
| MSVC C++ Build Tools | Required to link Tauri/Rust programs on Windows |
| WebView2 Runtime | Usually bundled with Windows 11 |

Recommended setup:

1. Install [rustup](https://rustup.rs).
2. Install Visual Studio Build Tools 2022 when prompted, with the “Desktop development with C++” workload.
3. Reopen the terminal and verify:

```powershell
rustc --version
cargo --version
node --version
```

## Development

```powershell
cd windows
npm install
npm run tauri:dev
```

`npm run dev` starts only the frontend page and cannot call Tauri backend commands. Use `npm run tauri:dev` for the full app.

## Tests

Rust crop algorithm tests:

```powershell
cd windows/src-tauri
cargo test
```

## Packaging

Portable single-file exe:

```powershell
cd windows
npm run tauri:build
```

Output:

```text
windows/src-tauri/target/release/TrimShot.exe
```

Installers:

```powershell
npm run tauri:build:installer
```

This also generates MSI / NSIS packages. The first installer build may need network access to download packaging tools.

## Project Layout

```text
windows/
├── index.html
├── src/                         frontend TypeScript
│   ├── main.ts                  controller entry
│   ├── api.ts                   Tauri command wrapper
│   ├── store.ts                 central state
│   ├── i18n.ts                  Chinese / English strings
│   ├── theme.ts                 theme switching
│   ├── styles/                  CSS tokens and layout
│   └── ui/                      queue, editor, settings, toast modules
├── src-tauri/                   Rust / Tauri backend
│   ├── src/
│   │   ├── crop.rs              crop algorithm and unit tests
│   │   ├── image_io.rs          decode, downsample, encode
│   │   ├── commands.rs          Tauri commands
│   │   └── lib.rs, main.rs
│   ├── icons/
│   └── tauri.conf.json
└── scripts/
    ├── bump.mjs                 version bump helper
    └── gen-icons.mjs            icon generator
```

## Algorithm

The Windows crop algorithm lives in `src-tauri/src/crop.rs`. It follows the same semantics as the Android `core` module.

- Solid trim: samples corner background color, filters background by tolerance, and finds the subject through connected-component analysis.
- Smart detection: Sobel edge detection, 3x3 dilation, and connected-component analysis.
- Small islands, watermarks, and remote badges are filtered out; comparable multi-subject regions are merged.
- The crop frame supports outer `padding` and manual override.

## Version

Windows version values live in:

- `windows/package.json`
- `windows/src-tauri/tauri.conf.json`

Current version:

```text
0.10.1
```

Bump helper:

```powershell
cd windows
npm run bump:patch
```

## Known Limits

- WebP export is lossless.
- JPG export flattens transparency against the configured background color.
- MSI / NSIS installer builds may need to download extra packaging tools.

## Copyright and Attribution

The project concept, product direction, interaction model, and visual design were initiated and directed by the project owner/maintainer. OpenAI Codex and Claude assisted with Windows code generation, refactoring, debugging, and documentation as AI implementation tools. Unless separately agreed in writing, project rights are reserved by the project owner/maintainer.

## License

See [`../LICENSE`](../LICENSE): PolyForm Noncommercial License 1.0.0.
