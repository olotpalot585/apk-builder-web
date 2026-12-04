# Bongo APK Builder - server start (safe to run multiple times)
$ErrorActionPreference = "SilentlyContinue"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$port = 4567

$listening = $null
try { $listening = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction Stop } catch { }
if ($listening) {
    Write-Host "Server already running on http://localhost:$port"
    exit 0
}

$java = "C:\Program Files\Android\Android Studio\jbr\bin\java.exe"
if (-not (Test-Path $java)) { $java = "java" }
New-Item -ItemType Directory -Force -Path "$root\logs" | Out-Null
Start-Process -FilePath $java `
    -ArgumentList '"-Dfile.encoding=UTF-8"', '-cp', "`"$root\classes`"", 'com.apkbuilder.web.Main' `
    -WorkingDirectory $root -WindowStyle Hidden `
    -RedirectStandardOutput "$root\logs\server.log" `
    -RedirectStandardError "$root\logs\server.err.log"
Start-Sleep -Seconds 6
if (Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue) {
    Write-Host "Server started: http://localhost:$port"
} else {
    Write-Host "FAILED to start - check logs\server.err.log"
}
