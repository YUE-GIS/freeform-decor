<#
.SYNOPSIS
Build the Freeform Decor LSPosed module APK without Gradle or Python.

Chain: javac (--release 8) -> d8 -> aapt2 link -> add classes.dex -> zipalign -> apksigner.
Output: ffdecor.apk

.EXAMPLE
.\build.ps1
.\build.ps1 -Sdk "C:\Users\You\AppData\Local\Android\Sdk"
#>
param(
    [string]$Sdk = ""
)

$ErrorActionPreference = "Stop"

$Here = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not $Sdk) {
    $Sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME }
           elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
           elseif ($env:ANDROID_SDK) { $env:ANDROID_SDK }
           else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
}
if (-not (Test-Path $Sdk)) {
    throw "Android SDK not found at '$Sdk'. Set ANDROID_HOME or pass -Sdk <path>."
}

$BtRoot = Join-Path $Sdk "build-tools"
$Bt = Join-Path $BtRoot "34.0.0"
if (-not (Test-Path $Bt)) {
    $FoundBt = Get-ChildItem -Path $BtRoot -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -match '^(3[4-9]|[4-9]\d)\.' } |
        Sort-Object Name -Descending | Select-Object -First 1
    if ($FoundBt) { $Bt = $FoundBt.FullName }
}

$PlatformRoot = Join-Path $Sdk "platforms"
$Aj = Join-Path $PlatformRoot "android-34\android.jar"
if (-not (Test-Path $Aj)) {
    $FoundPl = Get-ChildItem -Path $PlatformRoot -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -match '^android-(3[4-9]|[4-9]\d)$' } |
        Sort-Object Name -Descending | Select-Object -First 1
    if ($FoundPl) { $Aj = Join-Path $FoundPl.FullName "android.jar" }
}

$BuildDir = Join-Path $Here "build"
$OutApk = Join-Path $Here "ffdecor.apk"
$Ks = Join-Path $Here "debug.keystore"

$Javac = (Get-Command javac -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source)
if (-not $Javac -and $env:JAVA_HOME) {
    $Candidate = Join-Path $env:JAVA_HOME "bin\javac.exe"
    if (Test-Path $Candidate) { $Javac = $Candidate }
}
if (-not $Javac) {
    throw "javac not found on PATH or JAVA_HOME."
}

$Aapt2 = Join-Path $Bt "aapt2.exe"
$Zipalign = Join-Path $Bt "zipalign.exe"
$D8 = Join-Path $Bt "d8.bat"
$Apksigner = Join-Path $Bt "apksigner.bat"

foreach ($f in @($Aapt2, $Zipalign, $D8, $Apksigner, $Aj)) {
    if (-not (Test-Path $f)) { throw "Missing required SDK file: $f (install build-tools 34.0.0+ and platforms/android-34+)" }
}

if (Test-Path $BuildDir) { Remove-Item -Recurse -Force $BuildDir }
$ClassesDir = Join-Path $BuildDir "classes"
$DexDir = Join-Path $BuildDir "dex"
New-Item -ItemType Directory -Force -Path $ClassesDir, $DexDir | Out-Null

$Sources = @(
    Get-ChildItem -Path (Join-Path $Here "src") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
    Get-ChildItem -Path (Join-Path $Here "stubs") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
)
if ($Sources.Count -eq 0) { throw "No Java sources found" }

Write-Host "> javac ($($Sources.Count) files)"
& $Javac --release 8 -nowarn -encoding UTF-8 -d $ClassesDir -cp $Aj @Sources
if ($LASTEXITCODE -ne 0) { throw "javac failed ($LASTEXITCODE)" }

$ComDir = Join-Path $ClassesDir "com"
$ClassFiles = @(Get-ChildItem -Path $ComDir -Recurse -Filter "*.class" | Select-Object -ExpandProperty FullName)
if ($ClassFiles.Count -eq 0) { throw "No compiled module classes found under $ComDir" }

Write-Host "> d8 ($($ClassFiles.Count) classes)"
& $D8 --lib $Aj --min-api 34 --output $DexDir @ClassFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed ($LASTEXITCODE)" }

$BaseApk = Join-Path $BuildDir "base.apk"
Write-Host "> aapt2 link"
& $Aapt2 link `
    -o $BaseApk `
    -I $Aj `
    --manifest (Join-Path $Here "AndroidManifest.xml") `
    -A (Join-Path $Here "assets") `
    --min-sdk-version 34 `
    --target-sdk-version 34 `
    --version-code 2 `
    --version-name "2.0"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed ($LASTEXITCODE)" }

$DexFile = Join-Path $DexDir "classes.dex"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$Zip = [System.IO.Compression.ZipFile]::Open($BaseApk, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($Zip, $DexFile, "classes.dex") | Out-Null
} finally {
    $Zip.Dispose()
}

$AlignedApk = Join-Path $BuildDir "aligned.apk"
Write-Host "> zipalign"
& $Zipalign -f 4 $BaseApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed ($LASTEXITCODE)" }

if (-not (Test-Path $Ks)) {
    Write-Host "> keytool (generating debug.keystore)"
    & keytool -genkeypair -keystore $Ks -storepass android -keypass android `
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=Android Debug,O=Android,C=US" -noprompt
    if ($LASTEXITCODE -ne 0) { throw "keytool failed ($LASTEXITCODE)" }
}

Write-Host "> apksigner"
& $Apksigner sign --ks $Ks --ks-pass pass:android --key-pass pass:android --out $OutApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner failed ($LASTEXITCODE)" }

$SizeKb = [Math]::Round((Get-Item $OutApk).Length / 1024.0, 1)
Write-Host "`nOK  $OutApk  ($SizeKb KB)" -ForegroundColor Green
