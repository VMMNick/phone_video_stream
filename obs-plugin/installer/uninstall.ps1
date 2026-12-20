# Removes the PhoneStream plugin and its firewall rule.
$target = Join-Path $env:ProgramData 'obs-studio\plugins\phonestream'
if (Test-Path $target) { Remove-Item $target -Recurse -Force; Write-Host "Removed $target" }
netsh advfirewall firewall delete rule name="PhoneStream for OBS (phone discovery)" | Out-Null
Write-Host 'PhoneStream for OBS removed.'
