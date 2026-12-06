# Signing and CI

## Maintainer configuration

1. Under **Settings → Environments**, configure `apk-signing`. Select **Selected branches and tags** and add only the branch `main`. Configure required reviewers and disable administrator bypass. Enable prevention of self-review when a second authorized reviewer is available.
2. Move the established key's four Actions secrets to that environment, preserving their values and removing their repository-level scope. Use `NOVA_KEYSTORE_BASE64`, `NOVA_KEYSTORE_PASSWORD`, `NOVA_KEY_ALIAS` and `NOVA_KEY_PASSWORD`. Set environment variable `NOVA_SIGNING_CERT_SHA256` to the trusted public release certificate SHA-256 as 64 hexadecimal digits. Obtain it from a trusted APK using `apksigner verify --print-certs`.
3. Under **Settings → Rules → Rulesets**, target `refs/heads/main` with an active branch ruleset. Preserve existing rules and bypass restrictions. Require a pull request and successful GitHub Actions status check `build` before merging. Require the branch to be up to date. Also require `Instrumentation (API 35)` and `Instrumentation (API 36)` once the matrix has been validated.
4. Keep **Restrict deletions** and **Block force pushes** enabled. To require review of workflow edits, assign a real maintainer or team with explicit write access as CODEOWNER of `/.github/workflows/`, `/.github/scripts/` and the CODEOWNERS file. Enable **Require review from Code Owners** when a separate reviewer is available.

The audit branch keeps signing manual. The repository settings above must be verified by an administrator. Migrate signing secrets before running the new signing workflow. If reviewing the existing workflow before merge, administrators can disable its automatic signing by disabling that workflow in the Actions UI until the protected replacement is on `main`.

## Build and acceptance

With JDK 17, Gradle 8.13 and Android SDK platform/build tools 36 installed:

```bash
python3 -B -m unittest discover -s .github/scripts
gradle testDebugUnitTest assembleDebug assembleRelease --no-daemon
gradle :app:dependencies --configuration releaseRuntimeClasspath
gradle connectedDebugAndroidTest --no-daemon
```

Run the last task with a supported emulator or test device connected. CI uses API 35 and 36 and checks the debug and unsigned release identities. The debug APK uses the debug certificate. The unsigned release APK is build evidence. For a production candidate, run the signing workflow manually from `main` after the corresponding push build succeeds. An existing release for the version is retained, and the newly verified files are available as workflow artifacts.

Verify the exact signed artifact on physical devices before publication. Record Android 15/16 timeout recovery, in-place upgrade from the existing certificate, English and Arabic UI, queue restore, pause/resume and network transitions, MEGA under storage pressure, optional artwork and MP3, Spotify review, and public X and HLS transfers. Verify the signed SHA-256 and signing fingerprint against trusted release records. Track historical acceptance in [#76](https://github.com/MohammedEmad333/NOVADownloader/issues/76) and foreground-service behavior in [#77](https://github.com/MohammedEmad333/NOVADownloader/issues/77).
