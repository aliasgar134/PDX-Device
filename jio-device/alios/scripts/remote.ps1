# Drives the TV through the phone-remote HTTP lane - no adb needed.
# Usage examples:
#   powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Ping
#   powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Version
#   powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Key 66
#   powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Swipe "0.5,0.86,0.5,0.24,260"
#   powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Tap "0.02,0.03" -Shot menu
#   powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Type "hello"
#   powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Launch com.android.settings
#   powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Shot desktop -Wait 900
param(
  [string]$Tv,
  [int]$Port = 0,
  [string]$Pin,
  [string]$Tap,
  [string]$Swipe,
  [string]$Long,
  [string]$Key,
  [string]$Launch,
  [string]$Type,
  [string]$Shot,
  [int]$Wait = 500,
  [switch]$Ping,
  [switch]$Version
)
$ErrorActionPreference = 'Stop'
. (Join-Path (Split-Path $PSScriptRoot -Parent) 'toolchain.ps1')
if ($Port -le 0) { $Port = $RemotePort }
$TvHost = ($Tv -split ':')[0]
$base = "http://${TvHost}:${Port}"
$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession

function Pair {
  $r = Invoke-WebRequest -Uri "$base/api/pin" -Method POST -Body @{ pin = $Pin } -WebSession $session -TimeoutSec 8 -UseBasicParsing
  if ($r.Content -notmatch '"ok"\s*:\s*true') { throw "Pair failed: $($r.Content)" }
}
try { Pair } catch { "TV not answering at $base - $($_.Exception.Message)"; exit 1 }

if ($Ping)    { (Invoke-WebRequest -Uri "$base/api/ping" -TimeoutSec 6 -UseBasicParsing).Content }
if ($Version) { (Invoke-WebRequest -Uri "$base/api/version" -TimeoutSec 6 -UseBasicParsing).Content }

if ($Key) {
  $r = Invoke-WebRequest -Uri "$base/api/key" -Method POST -Body @{ key = $Key } -WebSession $session -TimeoutSec 8 -UseBasicParsing
  "key $Key -> $($r.Content)"
}
if ($Launch) {
  $r = Invoke-WebRequest -Uri "$base/api/launch" -Method POST -Body @{ package = $Launch } -WebSession $session -TimeoutSec 8 -UseBasicParsing
  "launch $Launch -> $($r.Content)"
}
if ($Type) {
  $r = Invoke-WebRequest -Uri "$base/api/type" -Method POST -Body @{ text = $Type } -WebSession $session -TimeoutSec 10 -UseBasicParsing
  "type -> $($r.Content)"
}
if ($Tap) {
  $p = $Tap.Split(',')
  $r = Invoke-WebRequest -Uri "$base/api/touch" -Method POST -Body @{ type = 'tap'; nx = $p[0]; ny = $p[1] } -WebSession $session -TimeoutSec 8 -UseBasicParsing
  "tap $Tap -> $($r.Content)"
}
if ($Long) {
  $p = $Long.Split(',')
  $r = Invoke-WebRequest -Uri "$base/api/touch" -Method POST -Body @{ type = 'long'; nx = $p[0]; ny = $p[1] } -WebSession $session -TimeoutSec 8 -UseBasicParsing
  "long $Long -> $($r.Content)"
}
if ($Swipe) {
  $p = $Swipe.Split(',')
  $r = Invoke-WebRequest -Uri "$base/api/touch" -Method POST -Body @{ type = 'swipe'; nx = $p[0]; ny = $p[1]; nx2 = $p[2]; ny2 = $p[3]; ms = $p[4] } -WebSession $session -TimeoutSec 10 -UseBasicParsing
  "swipe $Swipe -> $($r.Content)"
}

if ($Shot) {
  if ($Wait -gt 0) { Start-Sleep -Milliseconds $Wait }
  $dir = Join-Path $RepoRoot 'shots'
  New-Item -ItemType Directory -Force -Path $dir | Out-Null
  $img = Invoke-WebRequest -Uri "$base/api/screen?w=1280&q=74" -WebSession $session -TimeoutSec 25 -UseBasicParsing
  $out = Join-Path $dir ("$Shot.png")
  [System.IO.File]::WriteAllBytes($out, $img.Content)
  "shot: $out ($((Get-Item $out).Length) bytes)"
}
