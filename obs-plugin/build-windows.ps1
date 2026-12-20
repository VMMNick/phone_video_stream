# Builds the plugin and assembles a ready-to-install folder in obs-plugin\release\PhoneStream-OBS.
# Needs Visual Studio 2026 Build Tools (C++) and Git. Works with Windows PowerShell 5.1.
param([string]$Config = 'RelWithDebInfo')
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

$cmake = (Get-Command cmake -ErrorAction SilentlyContinue).Source
if (-not $cmake) {
    $vswhere = "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe"
    $vs = & $vswhere -latest -products * -property installationPath
    $cmake = Join-Path $vs 'Common7\IDE\CommonExtensions\Microsoft\CMake\CMake\bin\cmake.exe'
}
Write-Host "Using CMake: $cmake"

& $cmake --preset windows-x64
if ($LASTEXITCODE) { exit $LASTEXITCODE }
& $cmake --build --preset windows-x64 --config $Config
if ($LASTEXITCODE) { exit $LASTEXITCODE }

$out = Join-Path $PSScriptRoot 'release\PhoneStream-OBS'
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
& $cmake --install build_x64 --config $Config --prefix (Join-Path $out '_install')
if ($LASTEXITCODE) { exit $LASTEXITCODE }

Move-Item (Join-Path $out '_install\phonestream') (Join-Path $out 'phonestream')
Remove-Item (Join-Path $out '_install') -Recurse -Force
Copy-Item (Join-Path $PSScriptRoot 'installer\*') $out
Write-Host "Ready: $out (run install.bat there)" -ForegroundColor Green
