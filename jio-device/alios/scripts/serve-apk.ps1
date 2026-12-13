# Serves the newest APKs to the TV (or a phone) over the LAN, no admin rights.
# Usage: powershell -ExecutionPolicy Bypass -File scripts\serve-apk.ps1 [-Port 8088]
param(
  [int]$Port = 8088,
  [string]$Root
)
$ErrorActionPreference = 'Continue'
. (Join-Path (Split-Path $PSScriptRoot -Parent) 'toolchain.ps1')

if (-not $Root) {
  $Root = Join-Path $RepoRoot 'launcher\out\serve'
  New-Item -ItemType Directory -Force -Path $Root | Out-Null
  try {
    $apk = Get-LauncherApk
    Copy-Item $apk.FullName (Join-Path $Root 'alios.apk') -Force
    "aliases: /alios.apk <- $($apk.Name)"
  } catch { "warning: $($_.Exception.Message)" }
  $bridge = Get-BridgeApk
  if ($bridge) {
    Copy-Item $bridge.FullName (Join-Path $Root 'bridge.apk') -Force
    "aliases: /bridge.apk <- $($bridge.Name)"
  }
}
if (-not (Test-Path $Root)) { throw "Serve folder not found: $Root" }

$listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Any, $Port)
$listener.Start()
"serving $Root on port $Port"
while ($true) {
  $client = $listener.AcceptTcpClient()
  try {
    $client.ReceiveTimeout = 15000
    $stream = $client.GetStream()
    $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::ASCII, $false, 4096, $true)
    $requestLine = $reader.ReadLine()
    if ([string]::IsNullOrWhiteSpace($requestLine)) { $client.Close(); continue }
    while ($true) { $line = $reader.ReadLine(); if ($null -eq $line -or $line -eq '') { break } }
    $parts = $requestLine.Split(' ')
    $path = ''
    if ($parts.Length -gt 1) { $path = $parts[1].Split('?')[0].TrimStart('/') }
    if ([string]::IsNullOrWhiteSpace($path)) { $path = 'index.html' }
    $file = Join-Path $Root $path
    if ($file -and (Test-Path $file -PathType Leaf)) {
      $bytes = [System.IO.File]::ReadAllBytes($file)
      $type = 'application/octet-stream'
      if ($path.ToLower().EndsWith('.apk')) { $type = 'application/vnd.android.package-archive' }
      elseif ($path.ToLower().EndsWith('.html')) { $type = 'text/html; charset=utf-8' }
      $header = "HTTP/1.1 200 OK`r`nContent-Type: $type`r`nContent-Length: $($bytes.Length)`r`nConnection: close`r`n`r`n"
      $hb = [System.Text.Encoding]::ASCII.GetBytes($header)
      $stream.Write($hb, 0, $hb.Length)
      $stream.Write($bytes, 0, $bytes.Length)
      $stream.Flush()
      "GET /$path -> $($bytes.Length) bytes"
    } else {
      $msg = [System.Text.Encoding]::ASCII.GetBytes("HTTP/1.1 404 Not Found`r`nContent-Length: 0`r`nConnection: close`r`n`r`n")
      $stream.Write($msg, 0, $msg.Length)
      $stream.Flush()
      "GET /$path -> 404"
    }
  } catch {
    "error: $($_.Exception.Message)"
  } finally {
    try { $client.Close() } catch {}
  }
}
