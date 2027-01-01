# Builds TVCleanzer Launcher on Windows: the same steps as build.sh (aapt2 + javac + d8 + apksigner),
# without Gradle. Needs JDK 17+ and the Android SDK (one platform, one build-tools).
#   powershell -ExecutionPolicy Bypass -File launcher\build.ps1
# Output: launcher\build\tvcleanzer-launcher.apk, copied to assets\launcher\ for the phone app.
#
# Unlike build.sh this never makes a new signing key by itself: an update signed with another key
# does not install over the launcher people already have. Bring launcher\signing\launcher.jks
# from the Mac; the APK's certificate is checked against the one every release was signed with.
param([switch]$AnyKey)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

$ReleaseCert = '3368f69f7bac7c1d6844ac7df1593d14b2d624753f48ba4a48fb594cf64b7ac3'

function Run {
  $exe = $args[0]
  $rest = @(); if ($args.Count -gt 1) { $rest = $args[1..($args.Count - 1)] }
  & $exe @rest
  if ($LASTEXITCODE -ne 0) { throw "$(Split-Path $exe -Leaf) failed (exit $LASTEXITCODE)" }
}

# Java
$jbin = ''
if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\javac.exe")) { $jbin = "$env:JAVA_HOME\bin\" }
elseif (-not (Get-Command javac -ErrorAction SilentlyContinue)) { throw 'JDK not found: set JAVA_HOME (JDK 17+).' }
$javac = "${jbin}javac.exe"; $jar = "${jbin}jar.exe"

# Android SDK
$sdk = $null
foreach ($c in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk")) {
  if ($c -and (Test-Path "$c\build-tools") -and (Test-Path "$c\platforms")) { $sdk = $c; break }
}
if (-not $sdk) { throw 'Android SDK not found. Set ANDROID_HOME.' }
$bt = (Get-ChildItem "$sdk\build-tools" -Directory |
  Sort-Object { [version](($_.Name -replace '[^0-9.]', '') -replace '^$', '0.0') } | Select-Object -Last 1).FullName
$platform = (Get-ChildItem "$sdk\platforms" -Directory | Where-Object { Test-Path "$($_.FullName)\android.jar" } |
  Sort-Object { [int](($_.Name -replace '[^0-9]', '') -replace '^$', '0') } | Select-Object -Last 1).FullName
$androidJar = "$platform\android.jar"
Write-Host "SDK: $sdk"; Write-Host "build-tools: $bt"; Write-Host "platform: $platform"

# Signing key: never created here
$ks = 'signing\launcher.jks'
$ksPass = if ($env:LAUNCHER_KS_PASS) { $env:LAUNCHER_KS_PASS } else { 'tvcleanzer-dev' }
if (-not (Test-Path $ks)) {
  throw "No $ks. Copy it from the Mac (launcher/signing/launcher.jks): with a new key the update will not install over the launcher people have."
}

if (Test-Path build) { Remove-Item build -Recurse -Force }
New-Item -ItemType Directory build\classes, build\dex | Out-Null

Run "$bt\aapt2.exe" compile --dir res -o build\res.zip
Run "$bt\aapt2.exe" link -o build\unsigned.apk -I $androidJar --manifest AndroidManifest.xml build\res.zip --auto-add-overlay

# --release 8 keeps java.* from the JDK (lambdas need its LambdaMetafactory);
# android.* comes from android.jar on the classpath. d8 desugars for API 21.
# The sources go in an argument file: the list is longer than a Windows command line.
$src = Get-ChildItem src -Recurse -Filter *.java | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' }
[IO.File]::WriteAllLines("$PWD\build\sources.txt", $src, (New-Object Text.UTF8Encoding($false)))
Run $javac --release 8 '-Xlint:-options' -encoding UTF-8 -classpath $androidJar -d build\classes '@build\sources.txt'
# the classes as one jar, for the same reason
Run $jar cf build\classes.jar -C build\classes .
Run "$bt\d8.bat" --min-api 21 --release --lib $androidJar --output build\dex build\classes.jar

# classes.dex into the APK under that very name (aapt keeps everything else as aapt2 wrote it)
Push-Location build\dex
try { Run "$bt\aapt.exe" add ..\unsigned.apk classes.dex | Out-Null } finally { Pop-Location }

Run "$bt\zipalign.exe" -p -f 4 build\unsigned.apk build\aligned.apk
Run "$bt\apksigner.bat" sign --ks $ks --ks-pass "pass:$ksPass" --key-pass "pass:$ksPass" --out build\tvcleanzer-launcher.apk build\aligned.apk
$certs = & "$bt\apksigner.bat" verify --print-certs build\tvcleanzer-launcher.apk
if ($LASTEXITCODE -ne 0) { throw 'apksigner verify failed' }
$digest = ($certs | Select-String 'SHA-256 digest:\s*([0-9a-fA-F]+)' | Select-Object -First 1).Matches[0].Groups[1].Value.ToLower()
if ($digest -ne $ReleaseCert -and -not $AnyKey) {
  throw "Signed with another key ($digest), not the release one. The APK stays in launcher\build and is NOT copied to assets."
}

New-Item -ItemType Directory ..\assets\launcher -Force | Out-Null
Copy-Item build\tvcleanzer-launcher.apk ..\assets\launcher\tvcleanzer-launcher.apk -Force
$ver = (Select-String -Path AndroidManifest.xml -Pattern 'versionName="([^"]+)"').Matches[0].Groups[1].Value
$kb = [math]::Round((Get-Item build\tvcleanzer-launcher.apk).Length / 1KB)
Write-Host "OK: launcher $ver, $kb KB, release key -> assets\launcher\tvcleanzer-launcher.apk" -ForegroundColor Green

# ── Chinese-Xiaomi HOME shim (com.bytv.launcher) ──────────────────────────────
# MIUI TV only lets whitelisted package names be HOME (PackageManagerService.chooseBestActivity /
# isThirdpartyHomeAllowed). com.bytv.launcher is on that list; this tiny no-UI app just forwards the
# Home button to the real launcher. Same signing key, no resources (label is a manifest literal).
if (Test-Path shim) {
  New-Item -ItemType Directory build\shim-classes, build\shim-dex -Force | Out-Null
  Run "$bt\aapt2.exe" link -o build\unsigned-shim.apk -I $androidJar --manifest shim\AndroidManifest.xml --auto-add-overlay
  $ssrc = Get-ChildItem shim\src -Recurse -Filter *.java | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' }
  [IO.File]::WriteAllLines("$PWD\build\shim-sources.txt", $ssrc, (New-Object Text.UTF8Encoding($false)))
  Run $javac --release 8 '-Xlint:-options' -encoding UTF-8 -classpath $androidJar -d build\shim-classes '@build\shim-sources.txt'
  Run $jar cf build\shim-classes.jar -C build\shim-classes .
  Run "$bt\d8.bat" --min-api 21 --release --lib $androidJar --output build\shim-dex build\shim-classes.jar
  Push-Location build\shim-dex
  try { Run "$bt\aapt.exe" add ..\unsigned-shim.apk classes.dex | Out-Null } finally { Pop-Location }
  Run "$bt\zipalign.exe" -p -f 4 build\unsigned-shim.apk build\aligned-shim.apk
  Run "$bt\apksigner.bat" sign --ks $ks --ks-pass "pass:$ksPass" --key-pass "pass:$ksPass" --out build\bytv-launcher.apk build\aligned-shim.apk
  Copy-Item build\bytv-launcher.apk ..\assets\launcher\bytv-launcher.apk -Force
  $skb = [math]::Round((Get-Item build\bytv-launcher.apk).Length / 1KB)
  Write-Host "OK: shim com.bytv.launcher, $skb KB -> assets\launcher\bytv-launcher.apk" -ForegroundColor Green
}
