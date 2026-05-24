// 纯 Kotlin/JVM 模块 —— 裁剪算法 + 单元测试。
// 不依赖 Android SDK,所以只装 JDK 也能跑 `./gradlew :core:test`。

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}

dependencies {
    testImplementation(libs.junit)
}
