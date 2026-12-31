# Релиз TVCleanzer на GitHub: приложение на телефонах смотрит последний релиз и предлагает обновление.
# Запуск:  powershell -ExecutionPolicy Bypass -File tools\release\github_release.ps1 -Version 1.3.351
# Нужны: Downloads\TVCleanzer-<версия>.apk и tools\release\notes_<версия>.md; код уже отправлен (git push).
# Вход берётся тот же, которым git отправляет код (git credential); на экран он не выводится.
param([Parameter(Mandatory = $true)][string]$Version)
$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$repo = 'Meteoric-Potential-Unipessoal-Lda/tvcleanzer'
$root = Resolve-Path (Join-Path $PSScriptRoot '..\..')
$down = Join-Path $env:USERPROFILE 'Downloads'
$apk = Join-Path $down "TVCleanzer-$Version.apk"
$launcher = Join-Path $root 'launcher\build\tvcleanzer-launcher.apk'
$notes = Join-Path $PSScriptRoot "notes_$Version.md"
foreach ($f in $apk, $launcher, $notes) { if (-not (Test-Path $f)) { Write-Host "STOP: нет файла $f" -ForegroundColor Red; exit 1 } }
Set-Location $root
git fetch -q origin
$sha = (git rev-parse HEAD).Trim()
if ((git branch -r --contains $sha | Measure-Object).Count -eq 0) { Write-Host 'STOP: код этой версии ещё не на GitHub (git push)' -ForegroundColor Red; exit 1 }
$cred = "protocol=https`nhost=github.com`n`n" | git credential fill
$token = ($cred | Where-Object { $_ -like 'password=*' }) -replace '^password=', ''
if (-not $token) { Write-Host 'STOP: git не дал вход в GitHub' -ForegroundColor Red; exit 1 }
$h = @{ Authorization = "Bearer $token"; Accept = 'application/vnd.github+json'; 'User-Agent' = 'tvcleanzer-release' }
$api = "https://api.github.com/repos/$repo/releases"
$old = $null
try { $old = Invoke-RestMethod -Headers $h -Uri "$api/tags/v$Version" } catch { }
if ($old) { Write-Host "STOP: релиз v$Version уже есть: $($old.html_url)" -ForegroundColor Yellow; exit 1 }
# сначала черновик: телефоны не увидят релиз, пока файл не загружен целиком
$body = @{ tag_name = "v$Version"; target_commitish = $sha; name = "TVCleanzer $Version"; draft = $true; body = [IO.File]::ReadAllText($notes) } | ConvertTo-Json
$r = Invoke-RestMethod -Method Post -Headers $h -Uri $api -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body))
$up = $r.upload_url -replace '\{.*$', ''
$ProgressPreference = 'SilentlyContinue'
foreach ($p in @(@($apk, "TVCleanzer-$Version.apk"), @($launcher, 'TVCleanzer-Launcher.apk'))) {
    Write-Host "Загружаю $($p[1])…"
    $a = Invoke-RestMethod -Method Post -Headers $h -Uri "${up}?name=$($p[1])" -ContentType 'application/vnd.android.package-archive' -InFile $p[0] -TimeoutSec 1800
    if ($a.size -ne (Get-Item $p[0]).Length) { Write-Host 'STOP: файл загрузился не целиком, релиз остался черновиком' -ForegroundColor Red; exit 1 }
}
# 3.33: лаунчер на телевизоре узнаёт новую версию отсюда (LauncherUpdate.java)
$mf = [IO.File]::ReadAllText((Join-Path $root 'launcher\AndroidManifest.xml'))
if ($mf -notmatch 'android:versionCode="(\d+)"') { Write-Host 'STOP: нет версии лаунчера' -ForegroundColor Red; exit 1 }
$lc = $Matches[1]
if ($mf -notmatch 'android:versionName="([\d.]+)"') { Write-Host 'STOP: нет версии лаунчера' -ForegroundColor Red; exit 1 }
$ln = $Matches[1]
$sha256 = (Get-FileHash $launcher -Algorithm SHA256).Hash.ToLower()
$lj = '{"code":' + $lc + ',"name":"' + $ln + '","sha256":"' + $sha256 + '"}'
Invoke-RestMethod -Method Post -Headers $h -Uri "${up}?name=launcher.json" -ContentType 'application/json' -Body ([Text.Encoding]::UTF8.GetBytes($lj)) | Out-Null
$pub = Invoke-RestMethod -Method Patch -Headers $h -Uri "$api/$($r.id)" -ContentType 'application/json' -Body '{"draft":false,"make_latest":"true"}'
$token = $null
Write-Host "Релиз выложен: $($pub.html_url)" -ForegroundColor Green
