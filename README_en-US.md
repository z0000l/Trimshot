🌐 [简体中文](./README.md) | 🇺🇸 [English](./README_en-US.md)

# TrimShot

TrimShot is a local whitespace-trimming tool for images. It removes extra solid-color or transparent margins around memes, screenshots, icons, stickers, and other image assets.

The goal is a fast visual workflow: pick or drop images, let the app detect the subject bounds, fine-tune the crop frame with handles and snapping, then export one image or a whole queue.

## Project Status

| Platform | Directory | Stack | Status |
|---|---|---|---|
| Windows | [`windows/`](./windows/) | Tauri 2 + Rust + TypeScript | Feature-complete, with batch export, settings, i18n, and portable builds |
| Android | [`android/`](./android/) | Kotlin + Jetpack Compose | Usable, with queue editing, manual crop adjustment, and MediaStore export |

The two apps are implemented independently, but they follow the same crop algorithm semantics. The same image and the same parameters should produce the same crop rectangle.

## Features

- Trim solid-color or transparent whitespace automatically.
- Smart detection mode for gradients, light noise, and non-uniform backgrounds.
- Visual editor with crop frame, dimmed outside area, eight handles, zoom, and pan.
- Snap-to-content edges with inner inset and outer padding adjustment.
- Batch queue and batch export.
- PNG / JPG / WebP output.
- Light / dark theme.
- Fully local processing; images are not uploaded.

## Algorithm

TrimShot has two detection modes:

1. Solid trim: samples the four corners to infer the background color, classifies background pixels by tolerance, then finds the main subject bounds through connected-component analysis.
2. Smart detection: runs Sobel edge detection and morphological dilation on luminance, then reuses connected-component analysis to reduce the impact of small remote noise, watermarks, or badges.

The detected rectangle can be refined with `padding`, `edgeInset`, snapping, and manual crop-frame dragging.

## Quick Start

Windows:

```powershell
cd windows
npm install
npm run tauri:dev
```

Android:

```powershell
cd android
.\gradlew.bat :core:test :app:assembleRelease
```

More platform-specific details:

- [Windows README](./windows/README_en-US.md)
- [Android README](./android/README_en-US.md)

## Repository Layout

```text
.
├── android/                 Android app
├── windows/                 Windows / Tauri app
├── 01_DESIGN_REQUIREMENTS.md UI and interaction design requirements
├── 02_DEV_REQUIREMENTS.md   engineering requirements
└── LICENSE                  PolyForm Noncommercial 1.0.0
```

## Copyright and Attribution

The project concept, product direction, interaction model, and visual design were initiated and directed by the project owner/maintainer. OpenAI Codex and Claude assisted with code generation, refactoring, debugging, and documentation as AI implementation tools.

Unless separately agreed in writing, rights in the human-authored creative direction, design choices, repository organization, and final integrated work are reserved by the project owner/maintainer. AI tools are acknowledged as assistants and are not listed as copyright owners.

## License

This project is licensed under the [PolyForm Noncommercial License 1.0.0](./LICENSE). Noncommercial use, study, modification, and distribution are permitted; commercial use requires separate permission.
