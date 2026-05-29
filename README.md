🌐 [简体中文](./README.md) | 🇺🇸 [English](./README_en-US.md)

# 裁图大师 / TrimShot

裁图大师（TrimShot）是一款本地图片留白裁剪工具，用来把表情包、截图、图标、贴纸等图片周围多余的纯色或透明边缘快速裁掉。

项目目标很简单：拖入或选择图片后，自动识别主体边界，同时允许用户用可视化裁剪框、吸附和滑块做精修，再批量导出。

## 项目状态

| 平台 | 目录 | 技术栈 | 状态 |
|---|---|---|---|
| Windows | [`windows/`](./windows/) | Tauri 2 + Rust + TypeScript | 功能完整，支持批量、设置、i18n、绿色版构建 |
| Android | [`android/`](./android/) | Kotlin + Jetpack Compose | 可用，支持队列、手动微调、MediaStore 导出 |

两端独立实现，但裁剪算法语义保持一致：同一张图、同一组参数，应得到同样的裁剪矩形。

## 核心功能

- 自动裁掉纯色或透明留白。
- 智能识别模式：适合渐变、轻噪、非纯色背景。
- 可视化编辑：裁剪框、压暗遮罩、八手柄拖拽、缩放和平移。
- 吸附到主体边缘，并可微调内缩/外扩。
- 批量队列与批量导出。
- PNG / JPG / WebP 输出。
- 明亮 / 深色主题。
- 全程本地处理，不上传图片。

## 算法概要

TrimShot 提供两种检测模式：

1. 纯色裁剪：从四角采样背景色，按容差判断背景像素，再通过连通域分析取主体包围盒。
2. 智能识别：对灰度图做 Sobel 梯度检测和形态学膨胀，再复用连通域分析，降低噪点、水印或远处小孤岛对裁剪框的影响。

裁剪结果还可通过 `padding` 外扩、`edgeInset` 内缩和手动拖框继续调整。

## 快速开始

Windows：

```powershell
cd windows
npm install
npm run tauri:dev
```

Android：

```powershell
cd android
.\gradlew.bat :core:test :app:assembleRelease
```

更详细的环境和构建说明见：

- [Windows 中文 README](./windows/README.md)
- [Android 中文 README](./android/README.md)

## 目录结构

```text
.
├── android/                 Android 应用工程
├── windows/                 Windows / Tauri 应用工程
├── 01_DESIGN_REQUIREMENTS.md UI 与交互设计需求
├── 02_DEV_REQUIREMENTS.md   技术实现需求
└── LICENSE                  PolyForm Noncommercial 1.0.0
```

## 著作权与署名

项目概念、产品构想、交互与视觉设计由项目发起人/维护者提出并主导。OpenAI Codex 与 Claude 参与代码生成、重构、排错和文档整理，作为 AI 辅助实现工具使用。

除非另有书面约定，项目的人类创意表达、设计取舍、仓库组织与最终整合作品的权利由项目发起人/维护者保留；AI 工具不作为著作权主体列名。

## 许可

本项目采用 [PolyForm Noncommercial License 1.0.0](./LICENSE)。允许非商业用途使用、研究、修改和分发；商业用途需要另行取得授权。
