// TrimShot Android — 多模块设置。
//   :core 纯 Kotlin/JVM,算法 + 单测,不依赖 Android SDK。
//   :app  Android 应用,Compose UI、Photo Picker、MediaStore。

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "TrimShot"

include(":core")
include(":app")
