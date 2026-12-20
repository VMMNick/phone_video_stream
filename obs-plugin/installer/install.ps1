# Installs the PhoneStream plugin for OBS Studio (all users) and opens the firewall for phone discovery.
# Works with Windows PowerShell 5.1. Run through install.bat, which asks for administrator rights.
$ErrorActionPreference = 'Stop'

$source = Join-Path $PSScriptRoot 'phonestream'
if (-not (Test-Path (Join-Path $source 'bin\64bit\phonestream.dll'))) {
    Write-Host "phonestream\bin\64bit\phonestream.dll was not found next to this script." -ForegroundColor Red
    exit 1
}

if (Get-Process obs64 -ErrorAction SilentlyContinue) {
    Write-Host 'Close OBS Studio first, then run the installer again.' -ForegroundColor Yellow
    exit 1
}

$target = Join-Path $env:ProgramData 'obs-studio\plugins\phonestream'
if (Test-Path $target) { Remove-Item $target -Recurse -Force }
New-Item -ItemType Directory -Path (Split-Path $target) -Force | Out-Null
Copy-Item $source $target -Recurse -Force
Write-Host "Plugin installed to $target"

# Phones announce themselves with UDP broadcasts on port 9001; let OBS receive them.
$obs = Join-Path $env:ProgramFiles 'obs-studio\bin\64bit\obs64.exe'
$rule = 'PhoneStream for OBS (phone discovery)'
netsh advfirewall firewall delete rule name="$rule" | Out-Null
if (Test-Path $obs) {
    netsh advfirewall firewall add rule name="$rule" dir=in action=allow protocol=UDP localport=9001 program="$obs" profile=any | Out-Null
} else {
    netsh advfirewall firewall add rule name="$rule" dir=in action=allow protocol=UDP localport=9001 profile=any | Out-Null
}
Write-Host 'Firewall rule added (UDP 9001, phone discovery).'
Write-Host ''
Write-Host 'Done. Start OBS: Sources -> + -> "Phone Camera (PhoneStream)".' -ForegroundColor Green
