# ===========================================================================
#  AliOS launcher - shared toolchain + device settings
#  Every script in scripts\ dot-sources this file.
#
#  To use your own SDK / JDK / TV, copy toolchain.local.ps1.example to
#  toolchain.local.ps1 and edit it. That file is gitignored.
# ===========================================================================

$RepoRoot = $PSScriptRoot

# --- optional local overrides ---------------------------------------------
$localConfig = Join-Path $RepoRoot 'toolchain.local.ps1'
if (Test-Path $localConfig) { . $localConfig }

# --- Android SDK -----------------------------------------------------------
if (-not $SdkRoot) {
  if ($env:ANDROID_SDK_ROOT) { $SdkRoot = $env:ANDROID_SDK_ROOT }
  elseif ($env:ANDROID_HOME) { $SdkRoot = $env:ANDROID_HOME }
  else { $SdkRoot = Join-Path $RepoRoot 'sdk' }
}
$SdkRoot = [System.IO.Path]::GetFullPath($SdkRoot)

# --- JDK -------------------------------------------------------------------
if (-not $JdkHome) {
  if ($env:JAVA_HOME) { $JdkHome = $env:JAVA_HOME }
  else { $JdkHome = Join-Path $RepoRoot 'jdk' }
}
$JdkHome = [System.IO.Path]::GetFullPath($JdkHome)

# --- build-tools / platform ------------------------------------------------
if (-not $BuildToolsVersion) {
  $btDir = Join-Path $SdkRoot 'build-tools'
  if (Test-Path $btDir) {
    $BuildToolsVersion = (Get-ChildItem $btDir -Directory | Sort-Object Name -Descending | Select-Object -First 1).Name
  }
}
if (-not $Platform) { $Platform = 'android-23' }

# --- device ----------------------------------------------------------------
if (-not $Tv) { $Tv = '192.168.31.253:5555' }
$TvHost = ($Tv -split ':')[0]
if (-not $RemotePort) { $RemotePort = 8090 }
if (-not $Pin) { $Pin = '5253' }

# --- signing ---------------------------------------------------------------
if (-not $KeystorePass) { $KeystorePass = 'android' }
if (-not $KeyAlias) { $KeyAlias = 'alios' }
if (-not $KeyPass) { $KeyPass = 'android' }

# --- resolved paths --------------------------------------------------------
$BuildTools = if ($BuildToolsVersion) { Join-Path $SdkRoot "build-tools\$BuildToolsVersion" } else { '' }
$AndroidJar = Join-Path $SdkRoot "platforms\$Platform\android.jar"
$Keystore   = Join-Path $RepoRoot 'keystore\alios.keystore'
$Javac      = Join-Path $JdkHome 'bin\javac.exe'
$Java       = Join-Path $JdkHome 'bin\java.exe'
$JarTool    = Join-Path $JdkHome 'bin\jar.exe'

if (-not $Adb) {
  $localAdb = Join-Path $RepoRoot 'tools\adb.exe'
  if (Test-Path $localAdb) { $Adb = $localAdb }
  elseif ($env:ANDROID_SDK_ROOT -and (Test-Path (Join-Path $env:ANDROID_SDK_ROOT 'platform-tools\adb.exe'))) {
    $Adb = Join-Path $env:ANDROID_SDK_ROOT 'platform-tools\adb.exe'
  } else { $Adb = 'adb' }
}

function Assert-Toolchain {
  $missing = @()
  foreach ($p in @($Javac, $Java, $JarTool, $AndroidJar, $Keystore)) {
    if (-not (Test-Path $p)) { $missing += $p }
  }
  if (-not (Test-Path $BuildTools)) { $missing += $BuildTools }
  if ($missing.Count -gt 0) {
    throw ("Toolchain not found:`n  " + ($missing -join "`n  ") + "`n`nEdit toolchain.local.ps1 (see toolchain.local.ps1.example).")
  }
  $env:JAVA_HOME = $JdkHome
}

function Get-LauncherApk {
  param([string]$OutDir = (Join-Path $RepoRoot 'launcher\out'))
  $f = Get-ChildItem (Join-Path $OutDir '*.apk') -ErrorAction SilentlyContinue |
       Where-Object { $_.Name -notmatch '^(base|aligned)' } |
       Sort-Object LastWriteTime -Descending | Select-Object -First 1
  if (-not $f) { throw "No built APK in $OutDir - run scripts\build-launcher.ps1 first." }
  return $f
}

function Get-CastApk {
  $f = Get-ChildItem (Join-Path $RepoRoot 'apps\cast\out\*.apk') -ErrorAction SilentlyContinue |
       Where-Object { $_.Name -notmatch '^(base|aligned)' } |
       Sort-Object LastWriteTime -Descending | Select-Object -First 1
  return $f
}

function Get-BridgeApk {
  $f = Get-ChildItem (Join-Path $RepoRoot 'apps\bridge\out\*.apk') -ErrorAction SilentlyContinue |
       Where-Object { $_.Name -notmatch '^(base|aligned)' } |
       Sort-Object LastWriteTime -Descending | Select-Object -First 1
  return $f
}

function Get-ManifestVersion {
  param([string]$ManifestPath)
  $text = [System.IO.File]::ReadAllText($ManifestPath)
  $m = [regex]::Match($text, 'android:versionName="([^"]+)"')
  if (-not $m.Success) { throw "android:versionName missing from $ManifestPath" }
  return $m.Groups[1].Value
}
