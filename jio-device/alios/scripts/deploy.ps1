# Deploys the newest launcher build to the TV over adb (Wi-Fi).
# Usage:
#   powershell -ExecutionPolicy Bypass -File scripts\deploy.ps1
#   powershell -ExecutionPolicy Bypass -File scripts\deploy.ps1 -Build
#   powershell -ExecutionPolicy Bypass -File scripts\deploy.ps1 -Build -Shots
param(
  [switch]$Build,
  [switch]$Shots,
  [string]$Tv
)
$ErrorActionPreference = 'Stop'
. (Join-Path (Split-Path $PSScriptRoot -Parent) 'toolchain.ps1')

if ($Tv -notmatch ':') { $Tv = "${Tv}:5555" }
if ($Adb -ne 'adb' -and -not (Test-Path $Adb)) { throw "adb not found at $Adb" }

if ($Build) {
  "== building launcher =="
  & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'build-launcher.ps1')
  if ($LASTEXITCODE -ne 0) { throw 'build failed' }
}

$apk = (Get-LauncherApk).FullName
"== apk: $apk =="

"== connecting to $Tv =="
& $Adb connect $Tv | Out-Null
$prevEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$state = (& $Adb -s $Tv get-state 2>&1 | Out-String).Trim()
$ErrorActionPreference = $prevEap
if ($state -ne 'device') {
  "TV is not reachable ($state)."
  "Wake the TV with the remote (press Home), make sure it is on the same Wi-Fi, then run this again."
  exit 2
}

"== installing =="
& $Adb -s $Tv push $apk /data/local/tmp/alios-update.apk | Out-Null
# Keep the box awake for the install: standby mid-push is what wedges adbd.
& $Adb -s $Tv shell "su -c 'svc power stayon true'" | Out-Null
& $Adb -s $Tv shell "su -c 'pm install -r -d /data/local/tmp/alios-update.apk'"
if ($LASTEXITCODE -ne 0) { throw 'install failed' }

"== restarting AliOS =="
& $Adb -s $Tv shell am force-stop com.alios.launcher
Start-Sleep -Milliseconds 500
& $Adb -s $Tv shell am start -n com.alios.launcher/.MainActivity | Out-Null
Start-Sleep -Seconds 2

if ($Shots) {
  $dir = Join-Path $RepoRoot 'shots'
  New-Item -ItemType Directory -Force -Path $dir | Out-Null
  & $Adb -s $Tv shell screencap -p /sdcard/alios-deploy.png
  & $Adb -s $Tv pull /sdcard/alios-deploy.png (Join-Path $dir 'after-deploy.png') | Out-Null
  "screenshot: $(Join-Path $dir 'after-deploy.png')"
}

"Deployed. The TV is at hello; swipe up or press OK to enter Golden Gate."
