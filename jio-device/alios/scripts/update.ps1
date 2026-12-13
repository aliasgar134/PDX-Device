# Pulls the latest commit, rebuilds the launcher and deploys it to the TV.
# Usage: powershell -ExecutionPolicy Bypass -File scripts\update.ps1 [-NoDeploy]
param(
  [switch]$NoDeploy
)
$ErrorActionPreference = 'Stop'
. (Join-Path (Split-Path $PSScriptRoot -Parent) 'toolchain.ps1')

# Find git: PATH first, then a portable MinGit dropped next to the repo.
$gitCmd = $null
if (Get-Command git -ErrorAction SilentlyContinue) { $gitCmd = 'git' }
else {
  $candidates = @(
    (Join-Path (Split-Path $RepoRoot -Parent) 'tools\mingit\cmd\git.exe'),
    (Join-Path $RepoRoot 'tools\git\cmd\git.exe')
  )
  foreach ($p in $candidates) { if (Test-Path $p) { $gitCmd = $p; break } }
}
if (-not $gitCmd) {
  throw "git not found. Install Git for Windows, or drop MinGit in ..\tools\mingit\, then run again."
}

"== pulling =="
& $gitCmd -C $RepoRoot pull --ff-only
if ($LASTEXITCODE -ne 0) { throw 'git pull failed - commit or stash local changes first.' }

"== building =="
& powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'build-launcher.ps1')
if ($LASTEXITCODE -ne 0) { throw 'build failed' }

if (-not $NoDeploy) {
  "== deploying =="
  & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'deploy.ps1') -Shots
  if ($LASTEXITCODE -ne 0) { throw 'deploy failed' }
}

"Done."
