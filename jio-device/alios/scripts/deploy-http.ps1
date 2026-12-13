# Deploys the newest launcher build over the phone-remote HTTP lane (no adb needed).
# Works on AliOS 0.7+ (that build copies uploads into /data/local/tmp and installs them).
# Usage: powershell -ExecutionPolicy Bypass -File scripts\deploy-http.ps1
param(
  [string]$Tv,
  [int]$Port = 0,
  [string]$Pin,
  [switch]$NoRestart
)
$ErrorActionPreference = 'Stop'
. (Join-Path (Split-Path $PSScriptRoot -Parent) 'toolchain.ps1')
if ($Port -le 0) { $Port = $RemotePort }
$TvHost = ($Tv -split ':')[0]
$base = "http://${TvHost}:${Port}"

$apk = (Get-LauncherApk).FullName
$version = Get-ManifestVersion (Join-Path $RepoRoot 'launcher\AndroidManifest.xml')
"== apk: $apk (version $version) =="

$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession

"== pairing =="
$pinRes = Invoke-WebRequest -Uri "$base/api/pin" -Method POST -Body @{ pin = $Pin } -WebSession $session -TimeoutSec 10 -UseBasicParsing
if ($pinRes.Content -notmatch '"ok"\s*:\s*true') { throw "Pair failed: $($pinRes.Content)" }

"== current version =="
try { (Invoke-WebRequest -Uri "$base/api/version" -TimeoutSec 10 -UseBasicParsing).Content } catch { "version endpoint unavailable (older build)" }

"== uploading " + [math]::Round((Get-Item $apk).Length / 1KB) + " KB =="
$bytes = [System.IO.File]::ReadAllBytes($apk)
$res = Invoke-WebRequest -Uri "$base/api/install" -Method POST -Body $bytes -ContentType 'application/vnd.android.package-archive' -WebSession $session -TimeoutSec 240 -UseBasicParsing
"install: $($res.Content)"
if ($res.Content -notmatch '"ok"\s*:\s*true') { throw 'Install did not report success' }

if (-not $NoRestart) {
  "== restarting AliOS =="
  try { Invoke-WebRequest -Uri "$base/api/restart" -Method POST -Body @{} -WebSession $session -TimeoutSec 10 -UseBasicParsing | Out-Null } catch {}
  Start-Sleep -Seconds 14
}

"== verifying =="
for ($i = 0; $i -lt 12; $i++) {
  try {
    $v = (Invoke-WebRequest -Uri "$base/api/version" -TimeoutSec 6 -UseBasicParsing).Content
    "live: $v"
    if ($v -match [regex]::Escape($version)) { "Deployed over HTTP."; exit 0 }
  } catch { }
  Start-Sleep -Seconds 3
}
"TV did not come back with $version yet - check the screen."
exit 2
