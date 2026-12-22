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
Copy-Item (Join-Path $PSScriptRoot 'installer\*') $out -Exclude '*.nsi'
Write-Host "Ready: $out (run install.bat there)" -ForegroundColor Green

# One-file installer, release\PhoneStream-Setup.exe, made with NSIS (downloaded once into .tools if missing).
$version = (Get-Content (Join-Path $PSScriptRoot 'buildspec.json') -Raw | ConvertFrom-Json).version
$makensis = (Get-Command makensis -ErrorAction SilentlyContinue).Source
if (-not $makensis) {
    $tools = Join-Path $PSScriptRoot '.tools'
    $makensis = Join-Path $tools 'nsis-3.13\makensis.exe'
    if (-not (Test-Path $makensis)) {
        $zip = Join-Path $env:TEMP 'nsis-3.13.zip'
        Write-Host 'Downloading NSIS 3.13 (installer builder)...'
        [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
        Invoke-WebRequest 'https://downloads.sourceforge.net/project/nsis/NSIS%203/3.13/nsis-3.13.zip' -OutFile $zip -UserAgent 'Wget' -UseBasicParsing
        $hash = (Get-FileHash $zip -Algorithm SHA256).Hash
        if ($hash -ne 'BA63DFFC4410EE89193E1CB5A41989991BD77C61068DA17E3156D136B7B0B3D8') {
            throw "NSIS download has an unexpected checksum: $hash"
        }
        Expand-Archive $zip $tools -Force
        Remove-Item $zip
    }
}
$setup = Join-Path $PSScriptRoot 'release\PhoneStream-Setup.exe'
& $makensis /V2 "/DVERSION=$version" "/DSOURCE_DIR=$(Join-Path $out 'phonestream')" "/DOUT_FILE=$setup" (Join-Path $PSScriptRoot 'installer\PhoneStream.nsi')
if ($LASTEXITCODE) { exit $LASTEXITCODE }
Write-Host "Ready: $setup" -ForegroundColor Green
