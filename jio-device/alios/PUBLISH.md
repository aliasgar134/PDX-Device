# AliOS 0.9.0 maintainer and release notes

This checkout is the source repository; it does not contain a verified 0.9.0 APK. The current
package remains `com.alios.launcher`, versionCode `10`, versionName `0.9.0`. Keep the repository
private and do not add build outputs, `toolchain.local.ps1`, or signing credentials to source control.

## Build and release gates

Follow `BUILD_STATUS.md` and `TESTPLAN.md`. The launcher build requires Windows PowerShell 5.1,
JDK 17, Android build-tools 34.0.0, platform `android-23`, and the owner's existing
`keystore/alios.keystore`. This workspace does not currently have that toolchain configured, so
no APK/hash/signature/install result is available. Do not install or release until build, signer,
badging, size, and device checks pass.

The active 0.9.0 task explicitly keeps versionCode 10 / versionName 0.9.0; do not bump it for this
work. Only change versioning when the owner authorizes a new release. Never replace the signing key,
flash the box, factory-reset it, or remove the stock launcher/system apps.

## Deployment commands (owner machine only)

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build-launcher.ps1
powershell -ExecutionPolicy Bypass -File scripts\deploy.ps1 -Build -Shots
```

HTTP deployment through the paired Phone Remote is also available via
`powershell -ExecutionPolicy Bypass -File scripts\deploy-http.ps1`, but requires a reachable TV,
its pairing PIN, and a prebuilt/signed APK. Do not claim deployment until the TV version endpoint
confirms the expected version.

## GitHub

The repository is private. Use the configured GitHub connection for repository operations; never
paste passwords, personal access tokens, OAuth tokens, or 2FA codes into chat or commit them to the
repository. For Arena work, keep changes on the active session branch; do not ask the owner to disclose credentials.
