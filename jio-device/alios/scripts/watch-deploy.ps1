# Waits for the TV's adb to come back (after a reboot), then deploys the current APK.
# Usage: powershell -ExecutionPolicy Bypass -File scripts\watch-deploy.ps1 -Minutes 30
param(
  [int]$Minutes = 30,
  [string]$Tv
)
$ErrorActionPreference = 'Continue'
. (Join-Path (Split-Path $PSScriptRoot -Parent) 'toolchain.ps1')
if ($Tv -notmatch ':') { $Tv = "${Tv}:5555" }

$deadline = (Get-Date).AddMinutes($Minutes)
"Watching $Tv for up to $Minutes minutes..."
while ((Get-Date) -lt $deadline) {
  & $Adb connect $Tv 2>&1 | Out-Null
  $prev = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $state = (& $Adb -s $Tv get-state 2>&1 | Out-String).Trim()
  $ErrorActionPreference = $prev
  if ($state -eq 'device') {
    "TV is online - deploying now."
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'deploy.ps1') -Shots
    exit $LASTEXITCODE
  }
  Start-Sleep -Seconds 5
}
"Timed out waiting for $Tv."
exit 2
