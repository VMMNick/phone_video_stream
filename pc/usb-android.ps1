# Same as usb-android.bat, for PowerShell. Usage: .\usb-android.ps1 [-Port 9000]
param([int]$Port = 9000)

$adb = (Get-Command adb -ErrorAction SilentlyContinue).Source
if (-not $adb) {
    $local = Join-Path $PSScriptRoot "platform-tools\adb.exe"
    if (Test-Path $local) { $adb = $local }
    else {
        Write-Host "adb not found. Download Android SDK Platform-Tools and unpack 'platform-tools' next to this script:"
        Write-Host "https://developer.android.com/tools/releases/platform-tools"
        exit 1
    }
}

& $adb start-server | Out-Null
Write-Host "Waiting for the phone (allow USB debugging if the phone asks)..."
& $adb wait-for-device
& $adb forward "tcp:$Port" "tcp:$Port"
if ($LASTEXITCODE -ne 0) { Write-Host "Port forwarding failed. Is USB debugging allowed on the phone?"; exit 1 }

Write-Host ""
Write-Host "Done. In OBS Media Source use:"
Write-Host "  Input:        tcp://127.0.0.1:$Port"
Write-Host "  Input Format: mpegts"
