# NOVA 2.7.3 physical-device acceptance

The proposed candidate uses package `com.example.ytdl` and version code `40`. The signed APK for this candidate is **Blocked** pending maintainer approval of the signing environment, version inventory, and exact signed artifact. The physical results below are **Not tested**. Update each cell to **Passed**, **Failed**, or **Blocked** as evidence becomes available. Keep [#76](https://github.com/MohammedEmad333/NOVADownloader/issues/76) and [#77](https://github.com/MohammedEmad333/NOVADownloader/issues/77) open until the relevant acceptance criteria pass.

Record device model, Android build, APK SHA-256, certificate SHA-256, source commit, and date. Use permitted media and a test device or test profile with disposable test data.

| Area | Procedure and expected result | Android 15 | Android 16 |
| --- | --- | --- | --- |
| Foreground timeout | Start a permitted download, background the app, trigger the dataSync timeout on a test device, and verify the service exits without a crash or an unsolicited background restart. | Not tested | Not tested |
| Queue persistence | Capture queued and paused tasks, let the timeout finish, recreate the process and verify task states and saved offsets are restored. | Not tested | Not tested |
| Resume and notifications | Reopen NOVA via the notification or launcher after timeout, check the paused status and resume from the saved offset. Verify current notification controls and cancellation. | Not tested | Not tested |
| Signed in-place upgrade | Install public 2.3.0, verify its trusted certificate and create test data. Verify the candidate certificate matches, its version code increases, and its package matches. Install over 2.3.0 without uninstalling. Verify the saved user data remains. | Blocked | Blocked |
| YouTube | Download permitted media and verify duration, playback and expected track selection. | Not tested | Not tested |
| MEGA | Download a permitted file and verify content integrity. Pause mid-transfer, reopen and resume the same partial. Simulate insufficient cache space and verify a clear error, preserved partials, and no incomplete MediaStore output. | Not tested | Not tested |
| MediaStore storage pressure | With disposable data, exercise a shortage before and during publication of video, verified MEGA plaintext, HLS output, and MP3. Verify Paused, intact cache output, no visible incomplete row, and publication after freeing space and reopening NOVA. Verify Resume uses the existing bytes and Cancel clears the task cache. | Not tested | Not tested |
| X and HLS | Download a permitted X video, X HLS and public HLS. Verify playback and segment order, and that resumable state remains usable. | Not tested | Not tested |
| Network | Disconnect and reconnect during a transfer. Switch Wi-Fi and mobile data and verify notices, pause/resume, and final file integrity. | Not tested | Not tested |
| MP3 | Convert with valid artwork, without artwork, and with unavailable artwork. Verify playback and expected metadata. | Not tested | Not tested |
| Arabic and English UI | On narrow and larger screens, exercise Arabic RTL and English queue, error labels, playback controls, and notifications. | Not tested | Not tested |

For timeout testing on a dedicated device, follow the Android time-limit test procedure and restore the device configuration afterward. [Android foreground-service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout)

## Issue #76 · internal video (pending physical verification)

Record build SHA, device, Android version and results separately. Keep signed upgrade
testing separate from debug installs. Preserve the original files and app data.

1. On Android 13 open both existing 480p and 720p merged downloads in Library
   and Downloads. Compare the same files externally. Check moving picture and
   audible, synchronized sound throughout the 17 s portrait AVC Main 720×1280
   60 fps / AAC-LC stereo 44.1 kHz sample. Repeat with landscape media.
2. Pause, change speed while paused, rotate, resume, seek, skip ±10 s, background,
   reopen mid-file and replay after completion. Verify PiP hides both bars and
   fits the video. Check background audio separately.
3. Try narrow and wide screens in Arabic and English with TalkBack. Check
   title truncation, touch targets, navigation insets, and unobstructed playback.
4. Test unsupported video and a missing file. Check guidance and external open.
   For failures collect only reviewed NovaVideo events (track type, decoder match,
   size, surface validity, first frame and numeric errors). Never attach full logs,
   URLs, file paths, tokens or private media. A decoder match alone does not
   establish successful rendering.

## App-wide interface review (pending)

- Check a narrow phone, landscape and tablet in English and Arabic with normal and enlarged fonts.
- Paste and preview a link, run a search and open recent searches. Verify navigation icons, keyboard focus and TalkBack labels.
- Inspect progress, pause and resume in Transfers. Open Library filters and batch controls, then scroll files independently in both grid and list views.
- Check language, quality, charging and schedule fields. Open storage recovery and dismiss its confirmation without deleting data.
- Open a shared link, play saved audio in landscape, return to video and check the visible frame and PiP controls.
