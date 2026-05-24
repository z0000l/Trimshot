# Set up Android SDK cmdline-tools + required components in one shot.
#
# What it does:
#   1. Downloads Android Command-line Tools into %LOCALAPPDATA%\Android\Sdk\cmdline-tools\latest\
#   2. Runs sdkmanager to install platform-tools + platforms;android-35 + build-tools;35.0.0
#   3. Auto-accepts all licenses
#   4. Writes android/local.properties (Gradle Android's standard SDK discovery)
#
# Prereqs: JDK 17+ available either on PATH or via $env:JAVA_HOME.
# Usage:
#   cd android
#   pwsh scripts/setup-android-sdk.ps1                       # PowerShell 7+ (recommended)
#   powershell -ExecutionPolicy Bypass -File scripts/setup-android-sdk.ps1   # Windows PowerShell 5.1
#
# Notes are kept in English so Windows PowerShell 5.1's GBK console doesn't mangle output.

$ErrorActionPreference = "Stop"

# Force UTF-8 console output (PS 5.1 defaults to ANSI).
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}
$OutputEncoding = [System.Text.Encoding]::UTF8

# ---- Config ----
$SdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$CmdlineUrl = "https://dl.google.com/android/repository/commandlinetools-win-13114758_latest.zip"
$Components = @(
    "platform-tools",
    "platforms;android-35",
    "build-tools;35.0.0"
)
# ---- ----

Write-Host "==> SDK root: $SdkRoot" -ForegroundColor Cyan

# Pick java.exe: prefer $JAVA_HOME (mise sets it even without PATH shims), then PATH.
$javaExe = $null
if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    $javaExe = "$env:JAVA_HOME\bin\java.exe"
} else {
    $cmd = Get-Command java -ErrorAction SilentlyContinue
    if ($cmd) { $javaExe = $cmd.Source }
}
if (-not $javaExe) {
    Write-Error "java not found. Set JAVA_HOME to a JDK 17+ install (mise users: 'mise install' from this dir)."
    exit 1
}

# java -version writes to stderr (Java historic quirk); merge + cast to strings
# so $ErrorActionPreference="Stop" doesn't trip on the NativeCommandError noise.
$prev = $ErrorActionPreference
$ErrorActionPreference = "Continue"
$javaLines = (& $javaExe -version 2>&1) | ForEach-Object { "$_" }
$ErrorActionPreference = $prev

$javaVerLine = $javaLines | Where-Object { $_ -match 'version "' } | Select-Object -First 1
$javaMajor = $null
if ($javaVerLine -match 'version "(\d+)') { $javaMajor = [int]$Matches[1] }
if (-not $javaMajor -or $javaMajor -lt 17) {
    Write-Error "JDK 17+ required (found: '$javaVerLine'). AGP 8 will reject older JDKs."
    exit 1
}
Write-Host "==> Using JDK $javaMajor at $javaExe" -ForegroundColor Green

# sdkmanager will resolve `java` from PATH; preempt by exporting JAVA_HOME's bin to PATH.
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"

# Skip download if cmdline-tools already installed.
$CmdlineDir = "$SdkRoot\cmdline-tools\latest"
$Sdkmanager = "$CmdlineDir\bin\sdkmanager.bat"

if (Test-Path $Sdkmanager) {
    Write-Host "==> cmdline-tools already present, skipping download" -ForegroundColor Yellow
} else {
    Write-Host "==> Downloading Android cmdline-tools (~150 MB)..." -ForegroundColor Cyan
    New-Item -ItemType Directory -Force -Path "$SdkRoot\cmdline-tools" | Out-Null
    $Zip = "$env:TEMP\android-cmdline-tools.zip"
    Invoke-WebRequest -Uri $CmdlineUrl -OutFile $Zip -UseBasicParsing
    Write-Host "==> Extracting..." -ForegroundColor Cyan
    Expand-Archive -Path $Zip -DestinationPath "$SdkRoot\cmdline-tools" -Force
    # ZIP layout is cmdline-tools/cmdline-tools/...; sdkmanager needs it renamed to /latest/.
    if (Test-Path "$SdkRoot\cmdline-tools\cmdline-tools") {
        Move-Item -Path "$SdkRoot\cmdline-tools\cmdline-tools" -Destination $CmdlineDir -Force
    }
    Remove-Item $Zip -Force
}

if (-not (Test-Path $Sdkmanager)) {
    Write-Error "sdkmanager missing at $Sdkmanager - download/extract failed"
    exit 1
}

# sdkmanager needs ANDROID_HOME at runtime.
$env:ANDROID_HOME = $SdkRoot
$env:ANDROID_SDK_ROOT = $SdkRoot

# ORDER MATTERS: accept licenses FIRST, then install components (otherwise
# sdkmanager silently skips packages whose licenses aren't yet on disk and
# still exits 0). Also: in Windows PowerShell 5.1, piping a string to a
# native command's stdin via `|` is unreliable for interactive prompts —
# write 'y' lines to a temp file and feed via Start-Process -RedirectStandardInput.
# ProcessStartInfo.ArgumentList only exists on .NET 5+/PowerShell 7+; on Windows
# PowerShell 5.1 (.NET Framework) we must use the legacy single-string Arguments
# field. Package names have ';' and other punctuation but no spaces, so a plain
# space-join is safe.
function Invoke-Sdkmanager {
    param([string]$ArgString, [string]$StdinFile = $null)
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $Sdkmanager
    $psi.Arguments = $ArgString
    $psi.UseShellExecute = $false
    $psi.RedirectStandardInput = [bool]$StdinFile
    $proc = [System.Diagnostics.Process]::Start($psi)
    if ($StdinFile) {
        $reader = [System.IO.File]::OpenText($StdinFile)
        try { $proc.StandardInput.Write($reader.ReadToEnd()) }
        finally { $reader.Close(); $proc.StandardInput.Close() }
    }
    $proc.WaitForExit()
    return $proc.ExitCode
}

Write-Host "==> Accepting SDK licenses (writing 'y' x 500 via stdin)..." -ForegroundColor Cyan
$yesFile = [System.IO.Path]::Combine($env:TEMP, "android-sdk-yes.txt")
Set-Content -Path $yesFile -Value (("y`r`n") * 500) -NoNewline -Encoding ASCII
$rc = Invoke-Sdkmanager -ArgString "--licenses" -StdinFile $yesFile
Remove-Item $yesFile -Force -ErrorAction SilentlyContinue
if ($rc -ne 0) {
    Write-Error "License acceptance failed (exit $rc)"
    exit $rc
}

# Sanity check: the licenses dir should now exist with several accepted entries.
$LicDir = "$SdkRoot\licenses"
if (-not (Test-Path $LicDir) -or @(Get-ChildItem $LicDir).Count -lt 1) {
    Write-Error "No accepted licenses found under $LicDir - check sdkmanager output above"
    exit 1
}
$licCount = @(Get-ChildItem $LicDir).Count
Write-Host "==> $licCount licenses accepted" -ForegroundColor Green

Write-Host "==> Installing SDK components: $($Components -join ', ')" -ForegroundColor Cyan
$rc = Invoke-Sdkmanager -ArgString ($Components -join " ")
if ($rc -ne 0) {
    Write-Error "sdkmanager failed to install components (exit $rc)"
    exit $rc
}

# Verify each component actually landed on disk.
$mustExist = @{
    "platform-tools" = "$SdkRoot\platform-tools\adb.exe"
    "platforms;android-35" = "$SdkRoot\platforms\android-35\android.jar"
    "build-tools;35.0.0" = "$SdkRoot\build-tools\35.0.0\aapt2.exe"
}
foreach ($k in $mustExist.Keys) {
    if (-not (Test-Path $mustExist[$k])) {
        Write-Error "Component '$k' missing - expected $($mustExist[$k]) but it's not there"
        exit 1
    }
}
Write-Host "==> All 3 components verified on disk" -ForegroundColor Green

# Write local.properties so Gradle Android finds the SDK without env vars.
$LocalProps = "sdk.dir=$($SdkRoot -replace '\\', '\\')`n"
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$LocalPropsPath = "$ProjectRoot\local.properties"
Set-Content -Path $LocalPropsPath -Value $LocalProps -NoNewline -Encoding ASCII
Write-Host "==> Wrote $LocalPropsPath" -ForegroundColor Green

Write-Host ""
Write-Host "All set. Next steps:" -ForegroundColor Green
Write-Host "  ./gradlew :core:test           # algorithm unit tests (JDK only)" -ForegroundColor Gray
Write-Host "  ./gradlew :app:assembleDebug   # debug APK" -ForegroundColor Gray
Write-Host "  ./gradlew :app:assembleRelease # release APK (debug-signed)" -ForegroundColor Gray
