<#
.SYNOPSIS
  One-command build of the whole Windows fork on a Windows PC.

.DESCRIPTION
  1. Builds the TV launcher APK (black boot screen) from launcher\src.
  2. Generates/brands the Flutter Windows runner.
  3. Builds the Windows exe and packs everything into dist\.

  Prerequisites (one time):
    - Flutter SDK (stable), `flutter doctor` shows Windows desktop support
    - Visual Studio 2022 with "Desktop development with C++"
    - JDK 17+ (javac and keytool on PATH)
    - Android SDK: pass -Bootstrap and the script installs the minimum itself

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\build-windows.ps1 -Bootstrap
.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\build-windows.ps1 -SkipLauncher
#>
[CmdletBinding()]
param(
    [switch] $Bootstrap,
    [switch] $SkipLauncher,
    [switch] $SkipTests
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

function Invoke-Step([string] $name, [scriptblock] $fn) {
    Write-Host ''
    Write-Host "== $name ==" -ForegroundColor Cyan
    & $fn
}

Invoke-Step '1/4  TV launcher APK (black dynamic boot screen)' {
    if ($SkipLauncher) {
        Write-Host '   skipped: using the APK already in assets\launcher\' -ForegroundColor Yellow
    } else {
        $launcherArgs = @()
        if ($Bootstrap) { $launcherArgs += '-Bootstrap' }
        & (Join-Path $PSScriptRoot 'tools\build_launcher.ps1') @launcherArgs
        if ($LASTEXITCODE -ne 0) { throw 'launcher APK build failed' }
    }
}

Invoke-Step '2/4  Windows runner + branding' {
    & (Join-Path $PSScriptRoot 'tools\windows_setup.ps1')
}

Invoke-Step '3/4  Flutter Windows build' {
    if (-not $SkipTests) {
        & flutter test
        if ($LASTEXITCODE -ne 0) { throw 'flutter test failed' }
    }
    & flutter build windows --release
    if ($LASTEXITCODE -ne 0) { throw 'flutter build windows failed' }
}

Invoke-Step '4/4  Package' {
    $rel = 'build\windows\x64\runner\Release'
    foreach ($dll in 'msvcp140.dll', 'vcruntime140.dll', 'vcruntime140_1.dll') {
        Copy-Item "$env:WINDIR\System32\$dll" $rel -ErrorAction SilentlyContinue
    }
    $ver = (Select-String -Path pubspec.yaml -Pattern '^version:\s*([0-9.]+)').Matches[0].Groups[1].Value
    New-Item -ItemType Directory -Force -Path 'dist' | Out-Null
    $dir = 'dist\TVCleanzer'
    Remove-Item $dir -Recurse -Force -ErrorAction SilentlyContinue
    Copy-Item $rel $dir -Recurse
    Copy-Item 'assets\launcher\tvcleanzer-launcher.apk' (Join-Path $dir 'TVCleanzer-Launcher.apk')
    Copy-Item 'assets\launcher\tvcleanzer-launcher.apk' 'dist\TVCleanzer-Launcher.apk'
    $zip = "dist\TVCleanzer-$ver-windows-x64.zip"
    Compress-Archive -Path $dir -DestinationPath $zip -Force
    Write-Host ''
    Write-Host "READY: $zip" -ForegroundColor Green
    Write-Host "READY: dist\TVCleanzer-Launcher.apk (for the TV)" -ForegroundColor Green
}

Write-Host ''
Write-Host 'Done. Open preview\splash-preview.html to see the new boot screen.' -ForegroundColor Green
