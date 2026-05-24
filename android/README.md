# 裁图大师 — Android 端

把图片周围多余的纯色 / 透明留白快速、可视、可微调地裁掉。
Android 端基于 **Kotlin + Jetpack Compose Material 3**。

> 与 Windows 端(Tauri)共用同一套裁剪算法**语义**,两端独立实现 —— 同一张图、
> 同一参数,裁剪矩形必须一致。Windows 端见 `../windows`。

---

## 当前进度

**Android M1 算法核心** —— `core/src/main/kotlin/com/trimshot/core/Crop.kt`,
模式 A(纯色 / 透明)+ 模式 B(Sobel+膨胀+连通域)纯函数实现,与 Windows 端
`windows/src-tauri/src/crop.rs` 一比一对应,附 15 个 JVM 单测。

后续里程碑(对照 dev 文档 §5):
- **M2 单张闭环** —— Photo Picker → Bitmap 解码 → 检测 → 红框 Compose 预览 → 导出
- **M3 手动微调框** —— 八手柄拖拽 + 手势缩放 / 平移
- **M4 批量** —— 队列 + 协程并发 + 进度
- **M5 模式 B** —— 已在 core 实现,M2/M3 接通 UI
- **M6 打磨** —— 设置面板、DataStore 持久化、主题、签名

---

## 环境要求

| 依赖 | 版本 / 状态 | 说明 |
|------|------------|------|
| JDK | 17(或更高 LTS) | Gradle 8 / AGP 8 必需 |
| Android Studio | Hedgehog (AGP 8.7+) 起 | 自动管理 SDK / Wrapper |
| Android SDK | API 35(targetSdk) | Android Studio 同步时拉取 |
| Android NDK | 不需要(纯 Kotlin) | abiFilters 仅用于产物命名 |

---

## 首次设置

1. **装 JDK 17+**(如已装 Android Studio,自带 Embedded JDK 即可)。
2. 用 **Android Studio Hedgehog+** 打开 `android/` 目录;IDE 会自动:
   - 下载 Gradle Wrapper(本目录暂未提交 `gradlew`,见下方"生成 Wrapper")。
   - 同步 Android Gradle Plugin、Kotlin、Compose BOM 等依赖。
   - 提示安装缺失的 Android SDK Platform 35。
3. 同步完成后选 `app` Run Configuration → 真机 / 模拟器即可运行。

### 生成 Gradle Wrapper(命令行用户)

仓库未提交 Wrapper 二进制。装好 Gradle 后(或用 Android Studio "Sync"
自动生成),在 `android/` 跑:

```bash
gradle wrapper --gradle-version 8.11.1
```

产出的 `gradlew` / `gradlew.bat` / `gradle/wrapper/gradle-wrapper.jar` /
`gradle/wrapper/gradle-wrapper.properties` 之后就能用 `./gradlew` 跑全部命令。

---

## 常用命令

```bash
# 跑算法单元测试(只需 JDK,不需要 Android SDK)
./gradlew :core:test

# 装到连接的设备 / 模拟器
./gradlew :app:installDebug

# 出 release APK(默认 debug 签名 —— 仅自用,见下方签名说明)
./gradlew :app:assembleRelease
# 产物:app/build/outputs/apk/release/app-release.apk
```

---

## 签名

默认 release 配置走 **debug 签名**(`signingConfig = signingConfigs.getByName("debug")`),
方便本地直接出 APK 装机自用。**正式发布要换成自己的 keystore**:

```kotlin
// app/build.gradle.kts
android {
    signingConfigs {
        create("release") {
            storeFile = file(System.getenv("TRIMSHOT_KEYSTORE") ?: "release.jks")
            storePassword = System.getenv("TRIMSHOT_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("TRIMSHOT_KEY_ALIAS")
            keyPassword = System.getenv("TRIMSHOT_KEY_PASSWORD")
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.getByName("release") }
    }
}
```

`.gitignore` 已经排除 `*.jks` / `*.keystore`,不会误入仓。

---

## 项目结构

```
android/
├── settings.gradle.kts        多模块声明
├── build.gradle.kts           根 build(只声明插件)
├── gradle.properties          Gradle JVM 参数 / AndroidX 开关
├── gradle/libs.versions.toml  版本目录
├── core/                      纯 Kotlin/JVM 模块
│   ├── build.gradle.kts
│   └── src/
│       ├── main/kotlin/com/trimshot/core/Crop.kt   ★ 算法核心
│       └── test/kotlin/com/trimshot/core/CropTest.kt
└── app/                       Android 应用模块
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── kotlin/com/trimshot/
        │   ├── TrimShotApp.kt       Application 入口
        │   ├── MainActivity.kt      Compose 主入口(M1 阶段最小骨架)
        │   └── ui/theme/Theme.kt    Material 3 主题(支持 Material You)
        └── res/                     图标 / 主题 / 字符串资源
```

---

## 裁剪算法说明

详见 `core/src/main/kotlin/com/trimshot/core/Crop.kt` 顶部 KDoc,
**与 `../windows/src-tauri/src/crop.rs` 完全等价**。单测断言两端相同的
预期裁剪矩形,作为跨端一致性验证。

---

## 已知限制

- M1 阶段 UI 是个最小占位(只显示一行标题),Photo Picker / 编辑屏 / 批量导出
  会在 M2~M6 逐步补齐。
- Gradle Wrapper 二进制(`gradle-wrapper.jar`)未入仓,首次需手工生成或让
  Android Studio 自动生成。
- release 默认走 debug 签名,正式发布需换 keystore(见上)。
