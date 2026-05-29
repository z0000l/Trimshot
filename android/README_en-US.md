🌐 [简体中文](./README.md) | 🇺🇸 [English](./README_en-US.md)

# TrimShot Android

This is the Android implementation of TrimShot, built with Kotlin, Jetpack Compose, and Material 3. It focuses on mobile fine-tuning and small batch workflows: pick images, let the app detect whitespace, adjust the crop frame with handles, snapping, inner inset, and padding, then export.

For the full project overview, see [`../README_en-US.md`](../README_en-US.md). For the Windows app, see [`../windows`](../windows/).

## Features

- SAF image picker with multi-select.
- Image queue, thumbnail strip, and add tile at the end of the queue.
- Solid trim and smart detection modes.
- Eight-handle crop frame, frame move, pinch zoom, and pan.
- Snap-to-content edges with adjustable inner inset and outer padding.
- Initial auto-framing after detection.
- PNG / JPG / WebP export to `Pictures/TrimShot`.
- Manual light / dark theme toggle.
- Optional attempt to move source images to the system trash after export.

## Trash Behavior

The Android app only uses public system APIs for source-image trashing:

- Android 11+: `MediaStore.createTrashRequest`
- Future API 37+: reflective `DocumentsContract.trashDocument`

It does not fall back to `deleteDocument` or direct deletion of source URIs, because those paths may permanently delete files instead of moving them to trash. Some ColorOS / DocumentsProvider cases cannot map SAF URIs to trashable MediaStore items, so the system may reject or fail to verify the trash operation. That is a platform limitation.

## Requirements

| Dependency | Notes |
|---|---|
| JDK 17+ | JDK 21 recommended; Gradle compiles with Java 17 target |
| Android SDK | `compileSdk = 35`; Android platform/build-tools required |
| Gradle | Use the repository wrapper |

Optional setup script:

```powershell
cd android
pwsh scripts/setup-android-sdk.ps1
```

## Build and Test

```powershell
cd android

# Pure JVM algorithm tests
.\gradlew.bat :core:test

# Release APK, currently debug-signed for local installation
.\gradlew.bat :app:assembleRelease
```

Output:

```text
android/app/build/outputs/apk/release/app-release.apk
```

## Installation and Signature Conflicts

The current release build uses the debug keystore for convenience. If the device already has an app with package name `com.trimshot` but a different signing certificate, Android / ColorOS will report a signature conflict.

If old app data is not needed:

```powershell
adb uninstall com.trimshot
adb install -r app/build/outputs/apk/release/app-release.apk
```

If old app data must be preserved, rebuild with the same keystore used by the installed version. Android does not allow an app with the same package name and a different certificate to upgrade over an existing install.

For public releases, replace the temporary debug signing config with a stable release keystore and keep it for all future versions.

## Project Layout

```text
android/
├── app/                    Android app module
│   ├── src/main/kotlin/com/trimshot/
│   │   ├── MainActivity.kt           Compose root, routing, picker, trash request launcher
│   │   ├── data/                     image loading, export, queue types
│   │   ├── ui/components/            crop canvas
│   │   ├── ui/screens/               Home / Edit screens
│   │   └── ui/theme/                 theme and logo
│   └── build.gradle.kts
├── core/                   pure Kotlin/JVM crop algorithm module
│   └── src/main/kotlin/com/trimshot/core/Crop.kt
└── scripts/                SDK and version helper scripts
```

## Version

Version values live in `app/build.gradle.kts`:

```kotlin
versionCode = 16
versionName = "0.15.3"
```

Bump helper:

```powershell
cd android
node scripts/bump.mjs patch
```

## Known Limits

- Editing and export use a downsampled Bitmap to keep memory usage predictable on mobile.
- Source-image trashing depends on Android/OEM provider support and cannot be guaranteed for every URI.
- Theme toggling is currently session-local; it can be persisted with DataStore later.

## Copyright and Attribution

The project concept, product direction, interaction model, and visual design were initiated and directed by the project owner/maintainer. OpenAI Codex and Claude assisted with Android code generation, refactoring, debugging, and documentation as AI implementation tools. Unless separately agreed in writing, project rights are reserved by the project owner/maintainer.

## License

See [`../LICENSE`](../LICENSE): PolyForm Noncommercial License 1.0.0.
