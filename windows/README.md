# TrimShot — 图片留白裁剪工具(Windows)

把图片周围多余的纯色 / 透明留白快速、可视、可微调地裁掉。
Windows 端基于 **Tauri 2.x**(Rust 后端 + Vanilla TypeScript 前端)。

> 本目录是 Windows 端独立工程。Android 端见 `../android`(后续会话推进)。

---

## 当前进度

里程碑 **M1 → M6 全部完成**:

- **M1 算法核心** — `src-tauri/src/crop.rs`,模式 A(纯色 / 透明留白裁剪)
  纯函数实现,附 14 个单元测试。连通域分析取最大主体,自动丢弃远处的小孤岛
  (角标 / 水印 / 噪点)。
- **M2 单张闭环** — 拖入图片 → 自动检测 → 红框 + 压暗遮罩预览 → 八手柄
  微调 → 导出,端到端跑通。三栏布局、深浅双主题、文件队列、参数面板。
- **M3 编辑器缩放 / 平移** — 滚轮以光标为锚点缩放,中键 / 空格 / 空白处
  拖拽平移;底栏带 − % + 适应 控件;裁剪框拖拽与平移手势互不抢占。
- **M4 并发导出** — 批量导出走 4 路任务池,队列卡片实时显示「导出中」,
  进度条边导出边走。
- **M5 智能识别加强** — 模式 B 在 Sobel 之后加 3×3 形态学膨胀,
  再复用模式 A 的连通域分析,自动去噪。
- **M6 打磨** — 设置弹层(语言 / 主题 / 关于)、中英文 i18n 实时切换
  (全部可见文字都翻译)、配置持久化到 `%AppData%/com.trimshot.app/config.json`
  并自动从旧版 localStorage 迁移。

附加项(详见 git log):拖拽吸附到主体边界(Shift 暂停)、导出后可选
删除原图、中文名「裁图大师」、PolyForm Noncommercial 许可、
GitHub Actions 自动出绿色版。

---

## 环境要求

| 依赖 | 状态 | 说明 |
|------|------|------|
| Node.js ≥ 18 | 必须 | 前端构建 |
| WebView2 Runtime | Win11 自带 | Tauri 运行时 |
| Rust 工具链 | **需安装** | 见下 |
| MSVC C++ 生成工具 + Windows SDK | **需安装** | Tauri 在 Windows 上的链接器依赖 |

### 安装 Rust 与 MSVC 生成工具

二者缺一不可。**推荐方式**:

1. 下载并运行 [rustup-init.exe](https://rustup.rs)。
2. 安装程序会检测到缺少 Visual Studio C++ 生成工具,按提示让它**自动安装**即可
   (或手动安装 “Visual Studio Build Tools 2022” 并勾选 **“使用 C++ 的桌面开发”** 工作负载,
   该工作负载包含 MSVC 编译器与 Windows SDK)。
3. 安装完成后**重开终端**,验证:
   ```powershell
   rustc --version
   cargo --version
   ```

WebView2 Runtime 在 Windows 11 上已预装,无需额外安装。

---

## 开发运行

```powershell
# 1. 安装前端依赖(已执行过可跳过)
npm install

# 2. 生成应用图标(已生成,如需重做)
npm run icons

# 3. 一键启动开发环境(同时起 Vite 前端 + Tauri 窗口,带热更新)
npm run tauri:dev
```

首次 `tauri:dev` 会编译 Rust 依赖,需数分钟;之后增量编译很快。

> `npm run dev` 只起前端(浏览器里没有后端命令,投放 / 裁剪不可用),
> 完整应用请用 `npm run tauri:dev`。

### 运行算法单元测试

```powershell
cd src-tauri
cargo test
```

---

## 打包

默认产出**免安装绿色版** —— 单文件 exe,前端资源已编译进去:

```powershell
npm run tauri:build
```

产物:`src-tauri/target/release/TrimShot.exe`。复制到任何位置双击即用,
运行时只依赖 WebView2(Win10/11 已预装)。

如确实需要 MSI / NSIS 安装包:

```powershell
npm run tauri:build:installer
```

会额外产出 `src-tauri/target/release/bundle/{msi,nsis}/`(首次需联网下载 WiX / NSIS)。

---

## 项目结构

```
windows/
├── index.html              应用外壳骨架
├── src/                    前端(Vanilla TypeScript)
│   ├── main.ts             控制器:协调各模块与后端
│   ├── api.ts              Tauri 命令 / 对话框封装
│   ├── store.ts            中心状态
│   ├── types.ts            共享类型
│   ├── theme.ts            浅 / 深 / 跟随系统主题
│   ├── util.ts             通用小工具
│   ├── styles/             设计令牌 + 布局组件样式
│   └── ui/                 队列 / 编辑器 / 参数面板 / 投放区 / Toast
├── src-tauri/              后端(Rust)
│   ├── src/
│   │   ├── crop.rs         ★ 裁剪算法核心(纯函数 + 单元测试)
│   │   ├── image_io.rs     解码 / 降采样 / 编码
│   │   ├── commands.rs     Tauri 命令
│   │   └── lib.rs, main.rs 入口与接线
│   ├── icons/              应用图标
│   └── tauri.conf.json     Tauri 配置
└── scripts/gen-icons.mjs   零依赖图标生成器
```

---

## 裁剪算法说明

两端(Windows / Android)实现同一套语义,保证同图同参结果一致。

**模式 A(纯色 / 透明留白)**
1. 四角各取 5×5 采样,量化分桶取众数推断背景色;四角多为透明则判为透明背景。
2. 逐像素判定:与背景色的切比雪夫距离(归一化 0~100)≤ `fuzz` 即为留白;
   透明像素始终为留白。
3. 对内容掩码做 8 连通域标注,取面积最大的连通域作主体;
   合并面积 ≥ 主体一半的其它连通域(应对多块对等主体,如并排图标 / 多行文字);
   更小的孤岛(角标、水印、孤立噪点)被自动丢弃,得到内容包围盒。
4. 按 `padding` 外扩并钳制到图像边界。

**模式 B(智能识别)** — 灰度 Sobel 梯度幅值阈值化得到边缘掩码,
再做 3×3 形态学膨胀让稀疏边缘连成片,最后复用模式 A 的连通域分析
(取最大主体 + 合并对等分量),自动丢弃远处的小孤岛。
适用于背景含渐变 / 轻噪、主体有纹理或细节边缘的场景。

边界情况:整图皆背景 → 返回“未检测到主体”,界面提示且不崩溃;裁剪框有最小尺寸保护。

---

## 已知限制

- WebP 导出为无损;JPG 导出按所选背景色合成不透明底。
- 模式 B 在大图(数千万像素)上首次检测约 0.5~1s(debug 构建);
  release 构建快 5~10×,日常使用无感。
```
