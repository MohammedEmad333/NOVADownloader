# Signing and CI

## Maintainer configuration

1. Under **Settings → Environments**, configure `apk-signing`. Select **Selected branches and tags** and add only the branch `main`. Configure required reviewers and disable administrator bypass. Enable prevention of self-review when a second authorized reviewer is available.
2. Move the established key's four Actions secrets to that environment, preserving their values and removing their repository-level scope. Use `NOVA_KEYSTORE_BASE64`, `NOVA_KEYSTORE_PASSWORD`, `NOVA_KEY_ALIAS` and `NOVA_KEY_PASSWORD`. Set environment variable `NOVA_SIGNING_CERT_SHA256` to the trusted public release certificate SHA-256 as 64 hexadecimal digits. Obtain it from a trusted APK using `apksigner verify --print-certs`.
3. Under **Settings → Rules → Rulesets**, target `refs/heads/main` with an active branch ruleset. Preserve existing rules and bypass restrictions. Enable **Require a pull request before merging** and **Require status checks to pass**. Select `build`, `Instrumentation (API 35)`, and `Instrumentation (API 36)` from GitHub Actions. Enable **Require branches to be up to date before merging**. Retain existing restrictions and keep bypass limited to the repository's authorized policy.
4. Keep **Restrict deletions** and **Block force pushes** enabled. To require review of workflow edits, assign a verified maintainer or team with explicit write access in `.github/CODEOWNERS` for `/.github/workflows/`, `/.github/scripts/` and `/.github/CODEOWNERS`. Enable **Require review from Code Owners** when a separate reviewer is available.

The replacement signing workflow accepts only a manual dispatch from the canonical repository's `main` branch. Keep the legacy signing workflow disabled until the replacement is on `main`. When authorized to enable the replacement, open **Actions → Signed release APK (manual) → Enable workflow**. Enabling it leaves manual dispatch as a separate action.

The PR #99 audit verified that the active `main` ruleset requires pull requests and all three listed GitHub Actions checks with strict up-to-date enforcement. It blocks deletion and non-fast-forward pushes. The `apk-signing` environment limits deployments to `main` and disables administrator bypass. Environment reviewer approval and Code Owner review were off at the time of inspection.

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

### Draft creation and verification

- **Pre-creation.** Before signing and again immediately before the creation request, the workflow reads every tag and release page, checks that the selected SHA is still the tip of `main`, and verifies visibility of the preserved `v2.7.2` draft. An existing tag, draft, or published release for the candidate blocks creation.
- **Post-creation.** The workflow verifies the new draft's numeric ID, tag and target SHA from its creation response. Because saving a draft does not create a Git ref, the workflow creates the vacant tag with a create-only request at the verified source SHA. It reads both inventories again and requires exactly one matching tag at that SHA and exactly one matching empty draft prerelease with the returned ID and exact target SHA.
- **Uploads.** The workflow uploads to the new numeric release ID. GitHub must report the expected name, uploaded state and SHA-256 digest for each asset. Requests create new assets and cannot replace an existing asset under the same name.
- **Concurrent writers.** A scan cannot lock out other GitHub clients. A competing tag creation causes the create-only request to fail even if the SHA matches. An ambiguous release or tag inventory blocks uploads. The workflow leaves the draft, tag and any assets in place for investigation and requires separate manual publication.

### Recovering a blocked or partial draft

1. Stop retries for that version. Record the Actions run, expected source SHA, tag, and the numeric release ID from the creation step, if available.
2. In GitHub Releases, inspect that exact draft and its asset list. Check the tag's resolved commit against the source SHA. Preserve the draft, tag, and assets as evidence. Leave the older `v2.7.2` draft untouched.
3. If anything differs from the verified artifact or ownership is uncertain, keep the draft unpublished. Resolve the discrepancy with the repository maintainer. An occupied slot stays blocked for the workflow. To prepare another candidate while preserving the evidence, use the next approved unused version name and version code through the normal review process.

Use the [physical-device acceptance checklist](PHYSICAL_DEVICE_ACCEPTANCE.md) and verify the exact signed artifact before publication. Record Android 15/16 timeout recovery, in-place upgrade from the existing certificate, English and Arabic UI, queue restore, pause/resume and network transitions, MEGA under storage pressure, optional artwork and MP3, Spotify review, and public X and HLS transfers. Verify the signed SHA-256 and signing fingerprint against trusted release records. Track historical acceptance in [#76](https://github.com/MohammedEmad333/NOVADownloader/issues/76) and foreground-service behavior in [#77](https://github.com/MohammedEmad333/NOVADownloader/issues/77).
