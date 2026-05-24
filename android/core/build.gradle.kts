// 纯 Kotlin/JVM 模块 —— 裁剪算法 + 单元测试。
// 不依赖 Android SDK,所以只装 JDK 也能跑 `./gradlew :core:test`。
//
// 不锁严格 toolchain(否则 mise 管的 JDK 21 跟 toolchain 设 17 不匹配会找不到)。
// 直接用 PATH 上的 JDK(17 或更高都行),bytecode 编译成 17 与 Android app 一致。

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation(libs.junit)
}
