# Builds the AliOS launcher APK -> launcher\out\AliOS-<version>.apk
# The version comes from launcher\AndroidManifest.xml.
param([switch]$SkipCastCopy)
$ErrorActionPreference = 'Stop'
. (Join-Path (Split-Path $PSScriptRoot -Parent) 'toolchain.ps1')
Assert-Toolchain

$proj = Join-Path $RepoRoot 'launcher'
$manifestPath = Join-Path $proj 'AndroidManifest.xml'
$version = Get-ManifestVersion $manifestPath

$out = Join-Path $proj 'out'
Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
foreach ($d in 'gen', 'classes', 'dex', 'art') { New-Item -ItemType Directory -Force -Path (Join-Path $out $d) | Out-Null }

# The launcher embeds the phone cast app (res\raw\alios_cast.apk).
# Refresh it from the newest cast build so the two never drift.
if (-not $SkipCastCopy) {
  $cast = Get-CastApk
  if ($cast) {
    Copy-Item $cast.FullName (Join-Path $proj 'res\raw\alios_cast.apk') -Force
    "  cast: embedded $($cast.Name)"
  }
}

"== 1/7 artwork =="
& $Javac -encoding UTF-8 --release 8 -d "$out\art" "$proj\tools\Artwork.java"
if ($LASTEXITCODE -ne 0) { throw 'Artwork javac failed' }
New-Item -ItemType Directory -Force -Path "$proj\res\drawable", "$proj\android\res\drawable" | Out-Null
Push-Location $proj
& $Java "-Djava.awt.headless=true" -cp "$out\art" Artwork
$artRc = $LASTEXITCODE
Pop-Location
if ($artRc -ne 0) { throw 'Artwork run failed' }
Move-Item "$proj\android\res\drawable\*.png" "$proj\res\drawable\" -Force -ErrorAction SilentlyContinue
Get-ChildItem "$proj\res\drawable" | ForEach-Object { "  art: $($_.Name)" }

"== 2/7 resources =="
& "$BuildTools\aapt2.exe" compile --dir "$proj\res" -o "$out\res.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }
& "$BuildTools\aapt2.exe" link -o "$out\base.apk" -I $AndroidJar --manifest $manifestPath `
    --java "$out\gen" --min-sdk-version 23 --target-sdk-version 23 --auto-add-overlay "$out\res.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

"== 3/7 compile =="
$src = @("$out\gen\com\alios\launcher\R.java") + (Get-ChildItem "$proj\src" -Recurse -Filter *.java | ForEach-Object FullName)
& $Javac -encoding UTF-8 --release 8 -cp $AndroidJar -nowarn -d "$out\classes" $src
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

"== 4/7 dex =="
& $JarTool cf "$out\classes.jar" -C "$out\classes" .
if ($LASTEXITCODE -ne 0) { throw 'jar cf failed' }
& "$BuildTools\d8.bat" --release --min-api 23 --lib $AndroidJar --output "$out\dex" "$out\classes.jar"
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

"== 5/7 pack =="
& $JarTool uf "$out\base.apk" -C "$out\dex" classes.dex
if ($LASTEXITCODE -ne 0) { throw 'jar pack failed' }

"== 6/7 align =="
& "$BuildTools\zipalign.exe" -f -p 4 "$out\base.apk" "$out\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

"== 7/7 sign =="
$apk = Join-Path $out "AliOS-$version.apk"
& "$BuildTools\apksigner.bat" sign --ks $Keystore --ks-pass "pass:$KeystorePass" --key-pass "pass:$KeyPass" `
    --ks-key-alias $KeyAlias --min-sdk-version 23 --v1-signing-enabled true --v2-signing-enabled true `
    --out $apk "$out\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }
& "$BuildTools\apksigner.bat" verify $apk
if ($LASTEXITCODE -ne 0) { throw 'apksigner verify failed' }

& "$BuildTools\aapt2.exe" dump badging $apk | Select-String "^package|application-label:|launchable"
$size = [math]::Round((Get-Item $apk).Length / 1KB, 0)
"BUILD OK: $apk ($size KB)"
