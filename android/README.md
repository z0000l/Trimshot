🌐 [简体中文](./README.md) | 🇺🇸 [English](./README_en-US.md)

# 裁图大师 Android

这是 TrimShot / 裁图大师的 Android 端实现，基于 Kotlin、Jetpack Compose 和 Material 3。它面向手机上的单张精修和小批量裁剪：选择图片后自动识别留白，进入编辑页用裁剪框、吸附、内缩/外扩和导出参数完成处理。

根项目说明见 [`../README.md`](../README.md)，Windows 端见 [`../windows`](../windows/)。

## 当前能力

- SAF 文件选择，多选添加图片。
- 图片队列、缩略图队列和队尾加号继续添加。
- 纯色裁剪与智能识别两种模式。
- 八手柄裁剪框、框内移动、双指缩放和平移。
- 吸附到主体边缘，可调内缩与外扩。
- 检测后自动把裁剪框放大到合适视图比例。
- PNG / JPG / WebP 导出到 `Pictures/TrimShot`。
- 明亮 / 深色主题手动切换。
- 导出后可尝试把源图移入系统回收站。

## 回收站说明

Android 端只使用公开系统接口处理源图回收：

- Android 11+：`MediaStore.createTrashRequest`
- 未来 API 37+：反射调用 `DocumentsContract.trashDocument`

应用不会 fallback 到 `deleteDocument` 或源 URI 的直接删除，因为那会绕过回收站并可能永久删除文件。部分 ColorOS / DocumentsProvider 场景无法把 SAF URI 映射到可回收的 MediaStore 项，系统会拒绝或无法确认进入回收站，这是平台限制。

## 环境要求

| 依赖 | 说明 |
|---|---|
| JDK 17+ | 推荐 JDK 21；仓库的 Gradle 配置以 Java 17 target 编译 |
| Android SDK | `compileSdk = 35`，需要 Android platform/build-tools |
| Gradle | 使用仓库自带 Wrapper |

可选脚本：

```powershell
cd android
pwsh scripts/setup-android-sdk.ps1
```

## 构建与测试

```powershell
cd android

# 纯 JVM 算法测试
.\gradlew.bat :core:test

# Release APK，当前使用 debug 签名便于本地安装
.\gradlew.bat :app:assembleRelease
```

产物：

```text
android/app/build/outputs/apk/release/app-release.apk
```

## 安装与签名冲突

当前 release 构建临时使用 debug keystore 签名。如果设备上已经安装了同包名 `com.trimshot` 但签名不同的 APK，Android / ColorOS 会提示“已安装签名冲突的应用”。

处理方式：

```powershell
adb uninstall com.trimshot
adb install -r app/build/outputs/apk/release/app-release.apk
```

如果要保留旧数据，必须用旧版本相同 keystore 重新签名；Android 不允许不同证书的同包名应用覆盖升级。

正式发布应改为自己的 release keystore，并保持后续版本签名一致。

## 工程结构

```text
android/
├── app/                    Android 应用模块
│   ├── src/main/kotlin/com/trimshot/
│   │   ├── MainActivity.kt           Compose 根入口、路由、选图和系统回收站请求
│   │   ├── data/                     图片加载、导出、队列类型
│   │   ├── ui/components/            裁剪画布
│   │   ├── ui/screens/               Home / Edit 屏
│   │   └── ui/theme/                 主题与 logo
│   └── build.gradle.kts
├── core/                   纯 Kotlin/JVM 裁剪算法模块
│   └── src/main/kotlin/com/trimshot/core/Crop.kt
└── scripts/                SDK 与版本辅助脚本
```

## 版本

版本号在 `app/build.gradle.kts` 中维护：

```kotlin
versionCode = 16
versionName = "0.15.3"
```

递增脚本：

```powershell
cd android
node scripts/bump.mjs patch
```

## 已知限制

- 编辑与导出基于降采样后的 Bitmap，移动端优先控制内存占用。
- 源图回收站受 Android/OEM Provider 能力限制，不能保证所有 URI 都可回收。
- 主题切换当前为会话内状态，后续可接入 DataStore 持久化。

## 著作权与署名

项目概念、产品构想、交互与视觉设计由项目发起人/维护者提出并主导。OpenAI Codex 与 Claude 作为 AI 辅助实现工具参与 Android 端代码生成、重构、排错和文档整理。除非另有书面约定，项目权利由项目发起人/维护者保留。

## 许可

见根目录 [`../LICENSE`](../LICENSE)：PolyForm Noncommercial License 1.0.0。
