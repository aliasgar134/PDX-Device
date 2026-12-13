<#
.SYNOPSIS
  Build Ali Launcher APK WITHOUT Gradle/AGP (pure javac + Android SDK tools).
  Requires: JDK 17 (JAVA_HOME or -JdkRoot), SDK platform android-34 and
  build-tools 34.0.0 (ANDROID_SDK_ROOT or -SdkRoot). No other dependencies
  exist in this app, so this pipeline is equivalent to assembleDebug.
.EXAMPLE
  .\build-apk.ps1 -JdkRoot C:\path\to\jdk-17 -SdkRoot C:\path\to\sdk
#>
param(
  [string]$JdkRoot = $env:JAVA_HOME,
  [string]$SdkRoot = $(if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { "$env:USERPROFILE\Downloads\android-build\sdk" }),
  # Optional owner-held debug keystore from the already-installed build.
  [string]$KeystorePath = ''
)
# 'Continue': native tools write progress to stderr (fatal-looking under
# 'Stop'); every step below checks $LASTEXITCODE explicitly instead.
$ErrorActionPreference = 'Continue'
$root = $PSScriptRoot
$build = Join-Path $root 'build-manual'
if (-not $JdkRoot -or -not (Test-Path "$JdkRoot\bin\javac.exe")) { throw "JDK 17 not found (JdkRoot='$JdkRoot'). Pass -JdkRoot." }
# SDK .bat tools (d8/apksigner) resolve java via JAVA_HOME, not PATH.
$env:JAVA_HOME = $JdkRoot
$bt = Join-Path $SdkRoot 'build-tools\34.0.0'
$androidJar = Join-Path $SdkRoot 'platforms\android-34\android.jar'
foreach ($p in @("$bt\aapt2.exe","$bt\d8.bat","$bt\zipalign.exe","$bt\apksigner.bat",$androidJar)) {
  if (-not (Test-Path $p)) { throw "Missing SDK piece: $p (install with sdkmanager: platforms;android-34 build-tools;34.0.0)" }
}
New-Item -ItemType Directory -Force -Path "$build\classes" | Out-Null
New-Item -ItemType Directory -Force -Path "$build\gen" | Out-Null
Write-Host '== aapt2 compile+link =='
& "$bt\aapt2.exe" compile --dir "$root\app\src\main\res" -o "$build\res.zip"
if ($LASTEXITCODE) { throw 'aapt2 compile failed' }
# AGP injects the namespace as manifest package=; aapt2 needs it explicitly.
$manifestTmp = "$build\AndroidManifest.xml"
(Get-Content -Raw "$root\app\src\main\AndroidManifest.xml") -replace '<manifest\s+xmlns:android', '<manifest package="com.ali.launcher" xmlns:android' |
  Set-Content -NoNewline -Encoding UTF8 $manifestTmp
& "$bt\aapt2.exe" link -o "$build\app-unsigned.apk" -I $androidJar -A "$root\app\src\main\assets" `
  --manifest $manifestTmp `
  --min-sdk-version 26 --target-sdk-version 34 --auto-add-overlay --java "$build\gen" "$build\res.zip"
if ($LASTEXITCODE) { throw 'aapt2 link failed' }
Write-Host '== javac =='
$sources = @(
  Get-ChildItem -Recurse "$root\app\src\main\java" -Filter *.java
  Get-ChildItem -Recurse "$build\gen" -Filter *.java
) | ForEach-Object FullName
# javac writes notes/deprecation warnings to stderr; only exit code matters.
$prevPref = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
$javacOutput = & "$JdkRoot\bin\javac.exe" --release 11 -encoding UTF-8 -cp $androidJar -d "$build\classes" $sources 2>&1
$javacExit = $LASTEXITCODE
$ErrorActionPreference = $prevPref
$javacOutput | ForEach-Object { Write-Host $_ }
if ($javacExit) {
  if ($env:GITHUB_ACTIONS) {
    $javacOutput | Select-Object -Last 24 | ForEach-Object {
      $safe = $_.ToString().Replace('%', '%25').Replace("`r", '').Replace("`n", '%0A')
      Write-Host "::error title=Java compilation::$safe"
    }
  }
  throw 'javac failed'
}
Write-Host '== d8 (dex) =='
& "$JdkRoot\bin\jar.exe" --create --file "$build\classes.jar" -C "$build\classes" .
if ($LASTEXITCODE) { throw 'jar failed' }
New-Item -ItemType Directory -Force -Path "$build\dex" | Out-Null
& "$bt\d8.bat" --classpath $androidJar --min-api 26 --output "$build\dex" "$build\classes.jar"
if ($LASTEXITCODE) { throw 'd8 failed' }
Copy-Item "$build\app-unsigned.apk" "$build\app-packaged.apk" -Force
& "$JdkRoot\bin\jar.exe" --update --file "$build\app-packaged.apk" -C "$build\dex" classes.dex
if ($LASTEXITCODE) { throw 'packaging classes.dex failed' }
Write-Host '== zipalign + sign (local debug key) =='
& "$bt\zipalign.exe" -f 4 "$build\app-packaged.apk" "$build\app-aligned.apk"
if ($LASTEXITCODE) { throw 'zipalign failed' }
$ks = if ($KeystorePath) { (Resolve-Path -LiteralPath $KeystorePath -ErrorAction Stop).Path } else { "$build\debug.keystore" }
if ($KeystorePath -and -not (Test-Path -LiteralPath $ks)) { throw 'Owner keystore not found; refusing to generate a different signer.' }
if (-not (Test-Path $ks)) {
  & "$JdkRoot\bin\keytool.exe" -genkeypair -keystore $ks -alias androiddebugkey `
    -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 `
    -dname "CN=Ali Launcher Dev,O=PDX,C=IN"
  if ($LASTEXITCODE) { throw 'keytool failed' }
}
$outApk = Join-Path $root 'AliLauncher-debug.apk'
& "$bt\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android `
  --out $outApk "$build\app-aligned.apk"
if ($LASTEXITCODE) { throw 'apksigner sign failed' }
& "$bt\apksigner.bat" verify --verbose $outApk
if ($LASTEXITCODE) { throw 'apksigner verify failed' }
Write-Host "APK built: $outApk"
Write-Host "Before install, check signing compatibility with the installed Ali APK. Install: adb install -r `"$outApk`""
Write-Host "Installing does not guarantee HOME stays selected; verify the resolved HOME activity afterward."
