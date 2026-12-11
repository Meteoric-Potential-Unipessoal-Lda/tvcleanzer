<#
.SYNOPSIS
  Builds the Android TV launcher APK on Windows — no Gradle, no bash, no macOS.

.DESCRIPTION
  PowerShell port of the upstream launcher/build.sh:
  aapt2 compile/link -> javac -> d8 -> classes.dex into the APK -> zipalign -> apksigner.
  The result is copied to assets\launcher\tvcleanzer-launcher.apk, so the next
  `flutter build windows --release` embeds the NEW launcher into the Windows app.

  Requirements: JDK 17+ (javac, keytool on PATH) and an Android SDK with
  platforms;android-34 + build-tools;34.0.0. With -Bootstrap the script downloads
  the Google command-line tools into %LOCALAPPDATA%\Android\sdk and installs both.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File tools\build_launcher.ps1 -Bootstrap
#>
[CmdletBinding()]
param(
    [string] $SdkRoot = '',
    [switch] $Bootstrap,
    [string] $Keystore = '',
    [string] $StorePass = 'tvcleanzer-dev'
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
Set-Location $repo
$launcher = Join-Path $repo 'launcher'
$build    = Join-Path $launcher 'build'

function Get-SdkRoot {
    $candidates = @(
        $SdkRoot,
        $env:ANDROID_HOME,
        $env:ANDROID_SDK_ROOT,
        (Join-Path $env:LOCALAPPDATA 'Android\sdk'),
        'C:\Program Files (x86)\Android\android-sdk'
    ) | Where-Object { $_ }
    foreach ($c in $candidates) {
        if ((Test-Path (Join-Path $c 'build-tools')) -and (Test-Path (Join-Path $c 'platforms'))) { return $c }
    }
    return (Join-Path $env:LOCALAPPDATA 'Android\sdk')
}

function Get-SdkManager([string] $root) {
    $bin = Join-Path $root 'cmdline-tools'
    if (-not (Test-Path $bin)) { return $null }
    foreach ($d in (Get-ChildItem $bin -Directory)) {
        $candidate = Join-Path $d.FullName 'bin\sdkmanager.bat'
        if (Test-Path $candidate) { return $candidate }
    }
    return $null
}

function Install-Sdk([string] $root) {
    $mgr = Get-SdkManager $root
    if (-not $mgr) {
        Write-Host '  downloading Android command-line tools...'
        $tmp = Join-Path $env:TEMP 'tvc-cmdline-tools.zip'
        $url = 'https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip'
        Invoke-WebRequest -Uri $url -OutFile $tmp -UseBasicParsing
        $unpack = Join-Path $env:TEMP 'tvc-cmdline-tools'
        Remove-Item $unpack -Recurse -Force -ErrorAction SilentlyContinue
        Expand-Archive -Path $tmp -DestinationPath $unpack -Force
        $target = Join-Path $root 'cmdline-tools\latest'
        New-Item -ItemType Directory -Force -Path (Split-Path $target -Parent) | Out-Null
        Remove-Item $target -Recurse -Force -ErrorAction SilentlyContinue
        Move-Item (Join-Path $unpack 'cmdline-tools') $target
        $mgr = Get-SdkManager $root
        if (-not $mgr) { throw 'sdkmanager.bat not found after unpacking' }
    }
    Write-Host '  accepting SDK licenses...'
    (("y`n" * 40)) | & $mgr "--sdk_root=$root" --licenses 2>&1 | Out-Null
    Write-Host '  installing platforms;android-34 and build-tools;34.0.0...'
    & $mgr "--sdk_root=$root" 'platforms;android-34' 'build-tools;34.0.0' 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'sdkmanager install failed' }
}

function Test-Tool([string] $path, [string] $name) {
    if (-not (Test-Path $path)) { throw "$name not found at $path — run with -Bootstrap" }
}

# ── 1. SDK ──────────────────────────────────────────────────────────────────
$sdk = Get-SdkRoot
$havePlatform = Test-Path (Join-Path $sdk 'platforms\android-34\android.jar')
$btRoot = Join-Path $sdk 'build-tools'
$haveTools = (Test-Path $btRoot) -and (Get-ChildItem $btRoot -Directory -ErrorAction SilentlyContinue)
if ((-not $havePlatform) -or (-not $haveTools)) {
    if (-not $Bootstrap) { throw "Android SDK incomplete at $sdk — rerun with -Bootstrap" }
    # A preinstalled SDK (e.g. Program Files on CI runners) may have no sdkmanager.
    # In that case install our own copy under %LOCALAPPDATA% instead of fighting ACLs.
    if (-not (Get-SdkManager $sdk)) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\sdk' }
    Install-Sdk $sdk
}
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
if ($env:GITHUB_ENV) { Add-Content $env:GITHUB_ENV "ANDROID_HOME=$sdk" }

$bt = Get-ChildItem (Join-Path $sdk 'build-tools') -Directory | Sort-Object Name -Descending | Select-Object -First 1
$platform = Get-ChildItem (Join-Path $sdk 'platforms') -Directory -Filter 'android-*' | Sort-Object Name -Descending | Select-Object -First 1
$androidJar = Join-Path $platform.FullName 'android.jar'
$aapt2      = Join-Path $bt.FullName 'aapt2.exe'
$d8         = Join-Path $bt.FullName 'd8.bat'
$zipalign   = Join-Path $bt.FullName 'zipalign.exe'
$apksigner  = Join-Path $bt.FullName 'apksigner.bat'
Test-Tool $androidJar 'android.jar'
Test-Tool $aapt2      'aapt2.exe'
Test-Tool $d8         'd8.bat'
Test-Tool $zipalign   'zipalign.exe'
Test-Tool $apksigner  'apksigner.bat'
Write-Host "SDK: $sdk  |  build-tools: $($bt.Name)  |  platform: $($platform.Name)"

# ── 2. Compile resources + Java ─────────────────────────────────────────────
Remove-Item $build -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path (Join-Path $build 'classes'), (Join-Path $build 'dex') | Out-Null
$resZip    = Join-Path $build 'res.zip'
$unsigned  = Join-Path $build 'unsigned.apk'
$aligned   = Join-Path $build 'aligned.apk'
$signed    = Join-Path $build 'tvcleanzer-launcher.apk'

& $aapt2 compile --dir (Join-Path $launcher 'res') -o $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }
& $aapt2 link -o $unsigned -I $androidJar --manifest (Join-Path $launcher 'AndroidManifest.xml') $resZip --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

$sources = @(Get-ChildItem (Join-Path $launcher 'src') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
& javac --release 8 -Xlint:-options -encoding UTF-8 -classpath $androidJar -d (Join-Path $build 'classes') $sources
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

# Pass one JAR to d8 instead of hundreds of class paths: cmd.exe truncates long
# batch-file invocations on Windows, even though javac accepts the source list.
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$classJar = Join-Path $build 'classes.jar'
[System.IO.Compression.ZipFile]::CreateFromDirectory((Join-Path $build 'classes'), $classJar)
$d8Output = & $d8 --min-api 21 --release --lib $androidJar --output (Join-Path $build 'dex') $classJar 2>&1
$d8Exit = $LASTEXITCODE
if ($d8Output) { $d8Output | ForEach-Object { Write-Host $_ } }
if ($d8Exit -ne 0) {
    $details = ($d8Output -join "`n").Trim()
    if ($details) { Write-Host "::error title=D8 failure::$($details -replace '[\r\n]+', ' | ')" }
    throw "d8 failed (exit $d8Exit): $details"
}

# ── 3. classes.dex into the APK (no `zip` utility on Windows) ────────────────
$zip = [System.IO.Compression.ZipFile]::Open($unsigned, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    $old = $zip.GetEntry('classes.dex')
    if ($old) { $old.Delete() }
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
        $zip, (Join-Path $build 'dex\classes.dex'), 'classes.dex') | Out-Null
} finally { $zip.Dispose() }

# ── 4. Sign (the same dev key is committed in launcher\signing) ──────────────
if (-not $Keystore) { $Keystore = Join-Path $launcher 'signing\launcher.jks' }
if (-not (Test-Path $Keystore)) {
    New-Item -ItemType Directory -Force -Path (Split-Path $Keystore -Parent) | Out-Null
    & keytool -genkeypair -keystore $Keystore -alias launcher -keyalg RSA -keysize 2048 `
        -validity 10000 -storepass $StorePass -keypass $StorePass `
        -dname 'CN=TVCleanzer Launcher (Windows fork)' | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
    Write-Host "Created $Keystore — keep it: updates must use the same key."
}
& $zipalign -p -f 4 $unsigned $aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }
& $apksigner sign --ks $Keystore --ks-pass "pass:$StorePass" --key-pass "pass:$StorePass" --out $signed $aligned
if ($LASTEXITCODE -ne 0) { throw 'apksigner sign failed' }
& $apksigner verify $signed
if ($LASTEXITCODE -ne 0) { throw 'apksigner verify failed' }

# ── 5. Bundle into the Windows app ───────────────────────────────────────────
$assets = Join-Path $repo 'assets\launcher'
New-Item -ItemType Directory -Force -Path $assets | Out-Null
Copy-Item $signed (Join-Path $assets 'tvcleanzer-launcher.apk') -Force
Write-Host ''
Write-Host "OK  ->  $signed"
Write-Host "OK  ->  assets\launcher\tvcleanzer-launcher.apk  (embedded by flutter build windows)"
