# Signing and CI

## Maintainer configuration

1. Under **Settings → Environments**, configure `apk-signing`. Select **Selected branches and tags** and add only the branch `main`. Configure required reviewers and disable administrator bypass. Enable prevention of self-review when a second authorized reviewer is available.
2. Move the established key's four Actions secrets to that environment, preserving their values and removing their repository-level scope. Use `NOVA_KEYSTORE_BASE64`, `NOVA_KEYSTORE_PASSWORD`, `NOVA_KEY_ALIAS` and `NOVA_KEY_PASSWORD`. Set environment variable `NOVA_SIGNING_CERT_SHA256` to the trusted public release certificate SHA-256 as 64 hexadecimal digits. Obtain it from a trusted APK using `apksigner verify --print-certs`.
3. Under **Settings → Rules → Rulesets**, target `refs/heads/main` with an active branch ruleset. Preserve existing rules and bypass restrictions. Enable **Require a pull request before merging** and **Require status checks to pass**. Select `build`, `Instrumentation (API 35)`, and `Instrumentation (API 36)` from GitHub Actions. Enable **Require branches to be up to date before merging**. Retain existing restrictions and keep bypass limited to the repository's authorized policy.
4. Keep **Restrict deletions** and **Block force pushes** enabled. To require review of workflow edits, assign a verified maintainer or team with explicit write access in `.github/CODEOWNERS` for `/.github/workflows/`, `/.github/scripts/` and `/.github/CODEOWNERS`. Enable **Require review from Code Owners** when a separate reviewer is available.

The audit branch keeps signing manual. The repository settings above must be verified by an administrator. Migrate signing secrets before running the new signing workflow. If reviewing the existing workflow before merge, administrators can disable its automatic signing by disabling that workflow in the Actions UI until the protected replacement is on `main`.

The read-only CI inspection recorded active `main` rules for pull requests, deletion prevention and non-fast-forward prevention. It reported no required status check rule and Code Owner review was off. That inspection could not read `apk-signing`. A maintainer must apply the checks above, verify deployment branch restrictions and reviewers, and confirm the existing bypass policy in Settings. No settings were changed by the audit.

## Build and acceptance

With JDK 17, Gradle 8.13 and Android SDK platform/build tools 36 installed:

```bash
python3 -B -m unittest discover -s .github/scripts
gradle testDebugUnitTest assembleDebug assembleRelease --no-daemon
gradle :app:dependencies --configuration releaseRuntimeClasspath
gradle connectedDebugAndroidTest --no-daemon
```

Run the last task with a supported emulator or test device connected. CI uses API 35 and 36 and checks the debug and unsigned release identities. The debug APK uses the debug certificate. The unsigned release APK is build evidence. For a production candidate, run the signing workflow manually from `main` after the corresponding push build succeeds. A separate preflight uses the built-in token with `contents: write` because GitHub requires push-capable credentials to list drafts. It performs read-only API calls, has no signing secrets, and blocks the signing job unless it succeeds. Ordinary CI could see the public release but could not see the existing draft with its read-only token. The preflight lists all tag and release pages and fails before signing on any collision, API error, or unverified draft visibility. Seeing the existing v2.7.2 draft proves that the token can see drafts. If the token cannot see it, leave signing blocked and verify the repository's release access configuration. The v2.7.2 draft and assets remain associated with the old build.

The proposed version is 2.7.3 (code 40), following the highest code in the available source and CI history. Before dispatch, use the authenticated Releases page to confirm that the complete tag and draft/public release inventory contains no v2.7.3 and review version codes on any distributed APK outside the known repo history. Keep a separate candidate version if an unexpected collision is found.

The draft writer verifies the source SHA, version and downloaded APK checksum against the build and sign job outputs. It rechecks the release inventory before creating a draft targeted at that exact SHA. It uploads to the newly returned numeric draft ID only. GitHub's release API and an external writer are not one atomic transaction. The writer rechecks for collisions after creation and stops before uploading if one has appeared. A failed or interrupted upload can leave a partial new draft; investigate it manually, preserving all existing releases and assets. The workflow never edits or publishes releases.

Use the [physical-device acceptance checklist](PHYSICAL_DEVICE_ACCEPTANCE.md) and verify the exact signed artifact before publication. Record Android 15/16 timeout recovery, in-place upgrade from the existing certificate, English and Arabic UI, queue restore, pause/resume and network transitions, MEGA under storage pressure, optional artwork and MP3, Spotify review, and public X and HLS transfers. Verify the signed SHA-256 and signing fingerprint against trusted release records. Track historical acceptance in [#76](https://github.com/MohammedEmad333/NOVADownloader/issues/76) and foreground-service behavior in [#77](https://github.com/MohammedEmad333/NOVADownloader/issues/77).
