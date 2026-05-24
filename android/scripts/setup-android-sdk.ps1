# 一键装 Android SDK 命令行工具链 + 编译所需组件。
#
# 干什么:
#   1. 下载 Android Command-line Tools 到 %LOCALAPPDATA%\Android\Sdk\cmdline-tools\latest\
#   2. 用 sdkmanager 装 platform-tools + platforms;android-35 + build-tools;35.0.0
#   3. 自动接受所有 license
#   4. 写 android/local.properties 指 SDK 路径(Gradle Android 标准发现方式)
#
# 前提:JDK 17+(mise 已经管 JDK 21 → 满足)。
# 用法:
#   cd android
#   pwsh scripts/setup-android-sdk.ps1
#
# 大小:cmdline-tools ~150 MB,完整组件下完 ~1.5 GB。

$ErrorActionPreference = "Stop"

# ---- 配置 ----
$SdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$CmdlineUrl = "https://dl.google.com/android/repository/commandlinetools-win-13114758_latest.zip"
$Components = @(
    "platform-tools",
    "platforms;android-35",
    "build-tools;35.0.0"
)
# ---- ----

Write-Host "==> SDK 根目录:$SdkRoot" -ForegroundColor Cyan

# JDK 版本检查 —— AGP 8 要求 17+。
$javaVersion = (java -version 2>&1 | Select-String -Pattern 'version "(\d+)' | ForEach-Object { $_.Matches[0].Groups[1].Value }) | Select-Object -First 1
if (-not $javaVersion) {
    Write-Error "未找到 java,请先装 JDK 17+(mise install 即可)"
    exit 1
}
if ([int]$javaVersion -lt 17) {
    Write-Error "JDK 版本 $javaVersion 太老,AGP 8 要求 17+"
    exit 1
}
Write-Host "==> JDK $javaVersion ✓" -ForegroundColor Green

# 已经装过 cmdline-tools 就跳过下载。
$CmdlineDir = "$SdkRoot\cmdline-tools\latest"
$Sdkmanager = "$CmdlineDir\bin\sdkmanager.bat"

if (Test-Path $Sdkmanager) {
    Write-Host "==> cmdline-tools 已存在,跳过下载" -ForegroundColor Yellow
} else {
    Write-Host "==> 下载 Android cmdline-tools(~150 MB)..." -ForegroundColor Cyan
    New-Item -ItemType Directory -Force -Path "$SdkRoot\cmdline-tools" | Out-Null
    $Zip = "$env:TEMP\android-cmdline-tools.zip"
    Invoke-WebRequest -Uri $CmdlineUrl -OutFile $Zip -UseBasicParsing
    Write-Host "==> 解压..." -ForegroundColor Cyan
    Expand-Archive -Path $Zip -DestinationPath "$SdkRoot\cmdline-tools" -Force
    # 解压后是 cmdline-tools/cmdline-tools/(原名),要求改名为 latest/。
    if (Test-Path "$SdkRoot\cmdline-tools\cmdline-tools") {
        Move-Item -Path "$SdkRoot\cmdline-tools\cmdline-tools" -Destination $CmdlineDir -Force
    }
    Remove-Item $Zip -Force
}

if (-not (Test-Path $Sdkmanager)) {
    Write-Error "sdkmanager 没找到:$Sdkmanager —— 下载/解压可能失败"
    exit 1
}

# sdkmanager 需要 ANDROID_HOME。临时设给当前会话用。
$env:ANDROID_HOME = $SdkRoot
$env:ANDROID_SDK_ROOT = $SdkRoot

Write-Host "==> 装 SDK 组件:$($Components -join ', ')" -ForegroundColor Cyan
& $Sdkmanager $Components
if ($LASTEXITCODE -ne 0) {
    Write-Error "sdkmanager 装组件失败,退出码 $LASTEXITCODE"
    exit $LASTEXITCODE
}

Write-Host "==> 接受 SDK license..." -ForegroundColor Cyan
# `yes |` 在 PowerShell 里用循环模拟:每次 sdkmanager 问就回 y。
$yesInput = "y`r`n" * 200
$yesInput | & $Sdkmanager --licenses
if ($LASTEXITCODE -ne 0) {
    Write-Error "license 接受失败"
    exit $LASTEXITCODE
}

# 写 local.properties —— Gradle Android 标准的 SDK 路径发现方式。
$LocalProps = "sdk.dir=$($SdkRoot -replace '\\', '\\')`n"
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$LocalPropsPath = "$ProjectRoot\local.properties"
Set-Content -Path $LocalPropsPath -Value $LocalProps -NoNewline
Write-Host "==> 写入 $LocalPropsPath" -ForegroundColor Green

Write-Host ""
Write-Host "全部就绪。下一步:" -ForegroundColor Green
Write-Host "  ./gradlew :core:test           # 跑算法单测(只用 JDK)" -ForegroundColor Gray
Write-Host "  ./gradlew :app:assembleDebug   # 出 debug APK" -ForegroundColor Gray
Write-Host "  ./gradlew :app:assembleRelease # 出 release APK(debug 签名)" -ForegroundColor Gray
