# Builds the AliOS Cast phone app -> apps\cast\out\AliOS-Cast-<version>.apk
$ErrorActionPreference = 'Stop'
. (Join-Path (Split-Path $PSScriptRoot -Parent) 'toolchain.ps1')
Assert-Toolchain

$proj = Join-Path $RepoRoot 'apps\cast'
$manifestPath = Join-Path $proj 'AndroidManifest.xml'
$version = Get-ManifestVersion $manifestPath
$out = Join-Path $proj 'out'
Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
foreach ($d in 'gen', 'classes', 'dex') { New-Item -ItemType Directory -Force -Path (Join-Path $out $d) | Out-Null }

"== 1/6 resources =="
& "$BuildTools\aapt2.exe" link -o "$out\base.apk" -I $AndroidJar --manifest $manifestPath `
    --java "$out\gen" --min-sdk-version 23 --target-sdk-version 23
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

"== 2/6 compile =="
$src = @()
$rjava = "$out\gen\com\alios\cast\R.java"
if (Test-Path $rjava) { $src += $rjava }
$src += (Get-ChildItem "$proj\src" -Recurse -Filter *.java | ForEach-Object FullName)
& $Javac -encoding UTF-8 --release 8 -cp $AndroidJar -nowarn -d "$out\classes" $src
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

"== 3/6 dex =="
& $JarTool cf "$out\classes.jar" -C "$out\classes" .
if ($LASTEXITCODE -ne 0) { throw 'jar cf failed' }
& "$BuildTools\d8.bat" --release --min-api 23 --lib $AndroidJar --output "$out\dex" "$out\classes.jar"
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

"== 4/6 pack =="
& $JarTool uf "$out\base.apk" -C "$out\dex" classes.dex
if ($LASTEXITCODE -ne 0) { throw 'jar pack failed' }

"== 5/6 align =="
& "$BuildTools\zipalign.exe" -f -p 4 "$out\base.apk" "$out\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

"== 6/6 sign =="
$apk = Join-Path $out "AliOS-Cast-$version.apk"
& "$BuildTools\apksigner.bat" sign --ks $Keystore --ks-pass "pass:$KeystorePass" --key-pass "pass:$KeyPass" `
    --ks-key-alias $KeyAlias --min-sdk-version 23 --v1-signing-enabled true --v2-signing-enabled true `
    --out $apk "$out\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }
& "$BuildTools\apksigner.bat" verify $apk
if ($LASTEXITCODE -ne 0) { throw 'apksigner verify failed' }

& "$BuildTools\aapt2.exe" dump badging $apk | Select-String "^package|application-label:|launchable"
$size = [math]::Round((Get-Item $apk).Length / 1KB, 0)
"BUILD OK: $apk ($size KB)"
"NOTE: the launcher embeds the newest cast build on its next build (scripts\build-launcher.ps1)."
