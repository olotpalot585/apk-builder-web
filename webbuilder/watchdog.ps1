# Bongo APK Builder - watchdog: restart server if it stops.
# Start: powershell -ExecutionPolicy Bypass -WindowStyle Hidden -File watchdog.ps1
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$port = 4567
$logFile = Join-Path $root 'logs\watchdog.log'
New-Item -ItemType Directory -Force -Path (Join-Path $root 'logs') | Out-Null
function Write-Log {
    param([string]$Text)
    $line = (Get-Date -Format 'yyyy-MM-dd HH:mm:ss') + ' ' + $Text
    Add-Content -Path $logFile -Value $line
}
Write-Log 'watchdog started'
while ($true) {
    $up = $null
    try {
        $up = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction Stop
    } catch {
        $up = $null
    }
    if ($null -eq $up) {
        Write-Log 'server down - starting'
        try {
            $result = & (Join-Path $root 'start-server.ps1')
            foreach ($line in $result) { Write-Log $line }
        } catch {
            $msg = $_.Exception.Message
            Write-Log ('start failed: ' + $msg)
        }
    }
    Start-Sleep -Seconds 20
}
