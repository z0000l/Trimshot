🌐 [简体中文](./README.md) | 🇺🇸 [English](./README_en-US.md)

# 裁图大师 Windows

这是 TrimShot / 裁图大师的 Windows 端实现，基于 Tauri 2、Rust 和 Vanilla TypeScript。它提供完整桌面工作流：拖入图片、自动裁剪、精修裁剪框、批量导出、设置持久化和中英文界面。

根项目说明见 [`../README.md`](../README.md)，Android 端见 [`../android`](../android/)。

## 当前能力

- 拖放文件或通过系统对话框选择图片。
- 图片队列、缩略图、状态徽标和批量操作。
- 纯色裁剪与智能识别两种模式。
- 红色裁剪框、框外压暗、八手柄拖拽。
- 滚轮缩放、中键 / 空格 / 空白处平移。
- 吸附到主体边界，支持 Shift 临时暂停吸附。
- PNG / JPG / WebP 导出。
- 四路并发批量导出。
- 明亮 / 深色 / 跟随系统主题。
- 中英文 i18n 实时切换。
- 配置保存到 `%AppData%/com.trimshot.app/config.json`。
- 绿色版单文件 exe 构建，也可构建 MSI / NSIS 安装包。

## 环境要求

| 依赖 | 说明 |
|---|---|
| Node.js 18+ | 前端依赖与 Vite 构建 |
| Rust toolchain | Tauri 后端与图像处理 |
| MSVC C++ Build Tools | Windows 上链接 Tauri/Rust 程序 |
| WebView2 Runtime | Windows 11 通常已内置 |

推荐安装方式：

1. 安装 [rustup](https://rustup.rs)。
2. 按提示安装 Visual Studio Build Tools 2022，并勾选“使用 C++ 的桌面开发”。
3. 重新打开终端并验证：

```powershell
rustc --version
cargo --version
node --version
```

## 开发运行

```powershell
cd windows
npm install
npm run tauri:dev
```

`npm run dev` 只启动前端页面，无法调用 Tauri 后端命令；完整应用请使用 `npm run tauri:dev`。

## 测试

Rust 裁剪算法单元测试：

```powershell
cd windows/src-tauri
cargo test
```

## 打包

绿色版单文件 exe：

```powershell
cd windows
npm run tauri:build
```

产物：

```text
windows/src-tauri/target/release/TrimShot.exe
```

安装包：

```powershell
npm run tauri:build:installer
```

会额外生成 MSI / NSIS 包。首次构建安装包可能需要联网下载对应工具。

## 工程结构

```text
windows/
├── index.html
├── src/                         前端 TypeScript
│   ├── main.ts                  控制器入口
│   ├── api.ts                   Tauri 命令封装
│   ├── store.ts                 中心状态
│   ├── i18n.ts                  中英文文案
│   ├── theme.ts                 主题切换
│   ├── styles/                  CSS 设计令牌与布局
│   └── ui/                      队列、编辑器、设置、提示等 UI 模块
├── src-tauri/                   Rust / Tauri 后端
│   ├── src/
│   │   ├── crop.rs              裁剪算法核心与单元测试
│   │   ├── image_io.rs          解码、降采样、编码
│   │   ├── commands.rs          Tauri 命令
│   │   └── lib.rs, main.rs
│   ├── icons/
│   └── tauri.conf.json
└── scripts/
    ├── bump.mjs                 版本号递增
    └── gen-icons.mjs            图标生成
```

## 算法说明

Windows 端算法位于 `src-tauri/src/crop.rs`。它与 Android `core` 模块保持同一语义。

- 纯色裁剪：四角采样背景色，按容差筛背景，连通域分析取主体。
- 智能识别：Sobel 边缘检测、3×3 膨胀、连通域分析。
- 小孤岛、水印、远处角标会被过滤；面积相近的多主体会合并。
- 裁剪框支持 `padding` 外扩和手动覆盖。

## 版本

Windows 版本号维护在：

- `windows/package.json`
- `windows/src-tauri/tauri.conf.json`

当前版本：

```text
0.10.1
```

递增脚本：

```powershell
cd windows
npm run bump:patch
```

## 已知限制

- WebP 导出为无损。
- JPG 导出会按用户设置的背景色合成不透明底。
- 构建 MSI / NSIS 安装包时可能需要额外下载打包工具。

## 著作权与署名

项目概念、产品构想、交互与视觉设计由项目发起人/维护者提出并主导。OpenAI Codex 与 Claude 作为 AI 辅助实现工具参与 Windows 端代码生成、重构、排错和文档整理。除非另有书面约定，项目权利由项目发起人/维护者保留。

## 许可

见根目录 [`../LICENSE`](../LICENSE)：PolyForm Noncommercial License 1.0.0。
