# Builds the AliOS Bridge recovery app -> apps\bridge\out\AliOS-Bridge.apk
$ErrorActionPreference = 'Stop'
. (Join-Path (Split-Path $PSScriptRoot -Parent) 'toolchain.ps1')
Assert-Toolchain

$proj = Join-Path $RepoRoot 'apps\bridge'
$manifestPath = Join-Path $proj 'AndroidManifest.xml'
$out = Join-Path $proj 'out'
Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
foreach ($d in 'classes', 'dex') { New-Item -ItemType Directory -Force -Path (Join-Path $out $d) | Out-Null }

"== 1/5 resources =="
& "$BuildTools\aapt2.exe" link -o "$out\base.apk" -I $AndroidJar --manifest $manifestPath `
    --min-sdk-version 23 --target-sdk-version 23
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

"== 2/5 compile =="
$src = Get-ChildItem "$proj\src" -Recurse -Filter *.java | ForEach-Object FullName
& $Javac -encoding UTF-8 --release 8 -cp $AndroidJar -nowarn -d "$out\classes" $src
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

"== 3/5 dex =="
& $JarTool cf "$out\classes.jar" -C "$out\classes" .
if ($LASTEXITCODE -ne 0) { throw 'jar cf failed' }
& "$BuildTools\d8.bat" --release --min-api 23 --lib $AndroidJar --output "$out\dex" "$out\classes.jar"
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

"== 4/5 pack + align =="
& $JarTool uf "$out\base.apk" -C "$out\dex" classes.dex
if ($LASTEXITCODE -ne 0) { throw 'jar pack failed' }
& "$BuildTools\zipalign.exe" -f -p 4 "$out\base.apk" "$out\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

"== 5/5 sign =="
$apk = Join-Path $out 'AliOS-Bridge.apk'
& "$BuildTools\apksigner.bat" sign --ks $Keystore --ks-pass "pass:$KeystorePass" --key-pass "pass:$KeyPass" `
    --ks-key-alias $KeyAlias --min-sdk-version 23 --v1-signing-enabled true --v2-signing-enabled true `
    --out $apk "$out\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }
& "$BuildTools\apksigner.bat" verify $apk
if ($LASTEXITCODE -ne 0) { throw 'apksigner verify failed' }

& "$BuildTools\aapt2.exe" dump badging $apk | Select-String "^package|launchable"
$size = [math]::Round((Get-Item $apk).Length / 1KB, 0)
"BUILD OK: $apk ($size KB)"
