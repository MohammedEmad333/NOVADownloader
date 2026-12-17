## Official downloads

- [GitHub Releases](https://github.com/MohammedEmad333/NOVADownloader/releases) is the official download page.
- Public releases contain a production-signed APK, SHA-256 checksum, signing-certificate fingerprint, version details and release notes.
- Debug APKs and unsigned APKs are for testing only. They are not official releases.
- A release is published only after the exact signed APK passes the [physical-device acceptance checklist](docs/PHYSICAL_DEVICE_ACCEPTANCE.md) and the [third-party distribution gates](THIRD_PARTY_NOTICES.md).

The public release is [NOVA 2.3.0](https://github.com/MohammedEmad333/NOVADownloader/releases/tag/v2.3.0).
Version 2.7.12 (code 49) reserves 100% for saved HLS files and protects cached segments on playlist changes. Version 2.7.11 downloads up to three public HLS segments concurrently and restores completed playlists for MP4 conversion. Version 2.7.10 checks direct MP4 availability before choosing HLS. Version 2.7.9 added recovery for public HLS downloads. Each playlist, initialization file and media segment gets up to three attempts for transient HTTP errors, socket failures, timeouts or EOF exceptions. Retries respect bounded Retry-After delays and pause or cancel requests during backoff. A failed segment restarts from scratch while completed segments remain cached. The signed v2.7.9 draft remains on its original build. See [signing and CI](docs/SIGNING_AND_CI.md),
[third-party notices](THIRD_PARTY_NOTICES.md), [glossary](docs/GLOSSARY.md) and
[architecture decisions](docs/adr/README.md).

Public video and HLS requests require public HTTPS destinations. Known provider share
links can be upgraded from HTTP. Public HLS allows manifests up to 256 KiB, 2,048
segments, 64 MiB per segment, 2 GiB total and four hours. X HLS has the same manifest
and segment limits by size, a 512-segment count cap and 1 GiB overall cap.
MEGA requires free space for remaining ciphertext, a full verified output and a
32 MiB reserve in cache. Publication may require additional space. MP3 cover art
is optional and limited to validated JPEG, PNG or WebP at up to 5 MiB.

## MediaStore publication under storage pressure

NOVA saves completed media to the primary shared-storage MediaStore volume. Before
creating a pending row, it checks that the cache file can be read and that the
destination has room for the whole file plus a 32 MiB reserve. During the copy
it checks space for all remaining bytes at intervals of up to 4 MiB and verifies
that the copied size matches the source before making the row visible.

A storage shortage, including a confirmed Android storage-full error during
publication, pauses the task. NOVA rolls back only that operation's pending row
and retains its ledger marker if deletion cannot be confirmed. After freeing
space, use **Resume** to publish the existing cache output again. This also
preserves MEGA ciphertext and verified plaintext. The queue remembers the
completed output across restarts, subject to the file still being present and
matching the saved size and modification time. Cancel removes the task's cache
files as usual.

## NOVA 2.7.2 development: MEGA metadata EOF fix

- Fix the metadata response reader: Okio's exact-length `readByteArray(n)`
  throws `EOFException` when a valid MEGA JSON body is shorter than `n`.
- Read the response stream to EOF while enforcing the existing 64 KiB limit
  plus one byte for oversized-response detection.
- Add regression tests for short, empty, exact-limit and oversized responses.
- Keep MEGA RPC request IDs, local key handling, AES-CTR, CBC-MAC, encrypted
  transfer and resume behavior unchanged.
- Version **2.7.2 (code 39)** is a development patch pending physical-device
  verification with a permitted public MEGA video; it is not yet a public release.

## NOVA 2.7.1 development: MEGA preview diagnostics

- Align MEGA RPC request IDs with the unsigned 32-bit sequence used by the
  Telegram bot implementation.
- Canonicalize complete MEGA share links from pasted text before preview and
  error classification; keep the file key local to the device.
- Replace the generic MEGA preview failure with a bounded, sanitized reason
  that removes URLs and control characters from diagnostics.
- Add regression tests for request-ID rollover, pasted-link normalization and
  diagnostic redaction. Physical-device MEGA download verification remains open.
- Version **2.7.1 (code 38)** is the preceding MEGA diagnostics iteration, superseded
  by the 2.7.2 metadata-response fix.

## NOVA 2.7.0 development: video pages and public HLS

- Paste a public watch-page URL in Explore. NOVA checks supported NewPipe
  extractors first, then bounded static HTML5 metadata and direct media sources.
- Discover video sources in `<video>`, `<source>`, Open Graph and common
  JSON-LD video metadata. If the page has no direct source, inspect a small
  number of public iframe/embed pages with a recursion limit.
- Also recognize common lazy-source attributes, video preload links, schema
  `itemprop=contentUrl` metadata and explicitly published quality labels.
- For supported extractor pages, use the extractor's available HLS VOD URL.
  For static page metadata, public HLS master variants can be displayed as
  separate quality choices.
- Download only unencrypted, completed HLS VOD playlists using bounded segment
  requests. Segments are stored in app-private cache and remuxed locally; FFmpeg
  receives only local files, never remote URLs.
- Public HLS progress counts completed segments. Bytes include partial and cached data. Speed excludes cached data. After 15 seconds without progress, the transfer screen shows “Waiting for data”. Conversion and saving follow the transfer stage.
- Public HLS accepts clear MPEG-TS and single-map fragmented MP4. NOVA preserves discontinuities and validates HTTP 206 ranges before caching each requested slice.
- Existing queue, pause/resume, Wi-Fi-only, storage checks and MediaStore
  publishing are reused. HLS tasks re-resolve extractor manifests when resumed.
- Unsupported: live HLS, AES/key-encrypted HLS, changing initialization maps, DASH,
  DRM, login-only pages, JavaScript-only players and protected streams. These
  require a supported extractor adapter or a different safe implementation.
- Public-page inspection is bounded, HTTPS-only for HLS, rejects local/private
  network destinations and never executes page JavaScript.
- Version **2.7.0 (code 37)** is the base development iteration. Test representative
  permitted pages on Android 10+ before considering a public release.

## NOVA 2.6.0 development: public MEGA video files

- Paste a public `https://mega.nz/file/...` link with its file-key fragment into
  **Explore**, select **Discover media**, review the filename/size, then choose
  the video file to queue a download.
- Supported public single files: MP4, WebM and MOV. Legacy `#!file!key`
  MEGA links are also recognized.
- MEGA's public metadata API receives only the public file handle. The share
  decryption key stays on the device. File attributes and download payload
  are decrypted locally using AES; the file's MEGA MAC is verified before
  saving completed media to the Android library.
- Uses NOVA's existing queue, Wi-Fi-only controls, notifications and
  pause/resume. A newly generated MEGA download URL is requested on each
  download attempt so temporary links can expire safely.
- Transient encrypted partials and the public share link are stored only in
  app-private storage. The share link includes a secret file key: **do not share
  it publicly**, and keep device backups protected.
- Public-only network destinations are required; no MEGA login, account,
  folders, password-protected content or DRM bypass. Only download files
  that you have permission to save.
- Version **2.6.0 (code 36)** is under development. MEGA service behavior and
  Android device interoperability still require real-file testing. The
  public release remains the previously published version.

## NOVA 2.5.0 development: download video from a public link

- Paste an ordinary public web page link or a direct MP4/WebM/MOV video URL into
  Explore and select **Discover media**. NOVA discovers direct HTML5 video sources
  from `<video>`, `<source>`, and common Open Graph video metadata.
- Pick the discovered video format and tap it to queue the download. Transfers
  use the existing pause/resume, Wi-Fi-only, storage and saved-library pipeline.
- Share a public video link from Android or use **Paste & preview**.
- The chosen source index and page link persist for queue recovery. A paused
  download can re-inspect a public page when a source URL expires.
- Public-only DNS validation blocks local/private destinations and redirects.
  Page inspection is bounded and never executes site JavaScript or uses accounts.
- This supports **direct public video files and simple public HTML5 pages**, not
  DRM, private/login-only videos, JavaScript-only players, DASH/HLS manifests
  on generic websites or every social media site.
- Version 2.5.0 (code 35) is a **development iteration**. Device QA must pass
  before a public release.

## NOVA 2.4.0 development: bilingual accessibility

- Android 10 navigation announces selected/unselected tab state through
  content descriptions, while Android 11+ uses state descriptions.
- Storage recovery errors show localized, non-sensitive messages instead of
  raw exception details that could expose local file paths or content URIs.
- Added API 29 Robolectric coverage for navigation state announcements.


- Settings language, video-quality and MP3-quality spinners now have explicit
  accessibility-linked labels in Arabic and English.
- Download schedule start/end hours have separate visible labels and an explicit
  Save action; browsing hours, reopening Settings or toggling an unsaved choice
  cannot silently overwrite the persisted download window.
- Existing saved minute precision is retained when a selected hour is unchanged;
  a changed hour is saved as HH:00 after the user confirms.
- Settings and Storage & Recovery action rows now accommodate larger system
  font sizes without forcing clipped 50–54 dp content heights.
- Shared section titles are accessibility headings; bottom navigation announces
  selected state in Arabic and English, honors RTL order, and expands vertically
  when text scales. Storage scan results use polite screen-reader updates.
- Robolectric tests cover bilingual controls, screen-reader semantics and
  adaptive navigation. The changes do not touch saved downloads or queue data.
- Version 2.4.0 (code 34) is a **development iteration**. Device screen-reader,
  large-text and RTL QA is required before a public 2.4.0 release.

## NOVA 2.3.0: playback lifecycle and audio-focus reliability

- Model audio focus as explicit transitions: transient focus loss pauses playback
  and resumes only when playback was active before the interruption; permanent
  loss and headset removal clear the automatic-resume intent.
- Resume after an audio-focus gain using the granted focus callback instead of
  issuing a redundant second focus request.
- Save the exact video playing/paused state during Activity recreation, so a
  video the user paused does not unexpectedly start again after rotation.
- Add Robolectric regression coverage for focus transitions and saved playback
  state. Keep playback restricted to completed, trusted local MediaStore files.
- Keep the current Android MediaPlayer implementation. A Media3 migration stays
  conditional on measured device benchmarks and compatibility testing.
- Version 2.3.0 (code 33). Android 10–16 audio-focus, headset, PiP and rotation
  acceptance still requires physical-device testing.

## NOVA 2.2.0: Library query performance and large-catalog safety

- Cache normalized search metadata and four stable sort orders once per
  Library refresh, rather than sorting and re-detecting each source while typing.
- Read favorite membership into a read-only snapshot on refresh and after user
  changes, avoiding thousands of individual SharedPreferences lookups during
  rendering. Collections still require the exact saved URI alongside the task ID.
- Debounce search edits (180 ms), while preserving the typed search preference
  immediately on pause. Filter and sort selections remain immediate.
- Keep the Library index read-only and preserve original download queue,
  saved MediaStore references, imported files, collection membership and
  candidate-duplicate rules.
- New Robolectric tests compare indexed results against legacy filtering for
  multiple categories/orders/sources and validate a 10,000-record fixture.
- The tests validate behavior and memory-bounded snapshots; **not** measured
  frame time, battery or startup latency on a real Android device. Real-device
  performance benchmarks remain the release acceptance gate.
- Version 2.2.0 (code 32), with signed-workflow identity verification updated.

## NOVA 2.1.0: Safer resume identity

- Persist strong HTTP ETags in atomic local sidecars for new partial downloads.
- Reuse the strong validator in `If-Range` after a process restart, and refuse
  to append when a server changes or removes it. Preserve existing bytes on
  mismatch so the user can decide whether to restart.
- Remove validator sidecars when cancelling, completing or explicitly retrying
  a failed transfer. A fresh retry clears old partials before re-resolving URLs.
- Unsafe resumed responses now preserve old partials in a failed-but-retryable
  state. Explicit Retry clears old fragments before downloading from scratch.
  Recoverable interruptions pause rather than deleting partials or spinning
  through repeated background retries.
- Legacy partials without an ETag remain compatible; length/range checks
  still apply but cross-session byte identity cannot be guaranteed without a
  trusted validator. Device acceptance and production signing remain separate.
- Version `2.1.0` (code `31`).

## NOVA 2.0.1: Android 15+ foreground timeout safety

- Respond to the Android `dataSync` foreground-service time budget callback:
  stop the service promptly, request cooperative pause of an active download,
  and preserve queued and partially downloaded media for recovery.
- Worker checkpoints now apply during muxing and MediaStore publication as
  well as network transfer. If a task is interrupted before final publication,
  only its own pending MediaStore row is rolled back by the existing ledger;
  completed items and resumable cache files are never automatically removed.
- A bilingual notification opens Transfers without starting a background
  foreground service. After a budget timeout, NOVA does not automatically
  restart pending work on the next app resume; use an explicit Resume action.
- Local state tracks a timeout until a foreground service start succeeds.
  Android may still refuse to launch a service until its quota resets.
- Added regression tests for cancellation precedence, terminal tasks,
  persistence and Android 15+ callback behavior.
- Version `2.0.1` / code `30`. Signed release workflow now validates the
  current APK identity. **Production signing and real-device verification
  are still outstanding.**

## Next development roadmap (proposed): NOVA 2.0.1 → 3.0.0

The new prioritized development plan is documented in
[docs/ROADMAP_2_1_TO_3_0.md](docs/ROADMAP_2_1_TO_3_0.md).
Start with the Android 15+ foreground-service lifecycle issue (#77), then
advance through queue recovery, Library performance, playback reliability,
Arabic/English accessibility, source contracts and release quality.
The 2.0.0 production signing and physical-device gate (#76) remains open.
These milestones are **planned**, not implemented or production approved.

## NOVA 2.0.0: stable-build and privacy readiness

- The app is now versionCode 29 / versionName 2.0.0, retaining the same
  application ID so an update can preserve installed data **when signed with
  the same key**. Debug CI builds can use a different ephemeral debug key.
- Cloud backups and device-to-device extraction of the app's own files and
  preferences are opted out by default. The on-device queue, favorites,
  collections, cached playback positions and MediaStore references must not
  be silently restored onto another device with mismatched local URIs.
  Already-saved media in Android's shared MediaStore is not removed by this.
- Android cleartext network traffic is explicitly disabled; trusted HTTPS
  source requests and existing URL validation remain in place.
- CI now runs Robolectric unit tests, builds debug **and unsigned release**
  variants, verifies the release package ID, and uploads a debug APK with
  a SHA-256 checksum. An unsigned release APK is not an installable/public release.
- Manual signed release is restricted to main, aligns the APK before signing,
  verifies its certificate/signatures, and uploads the signed APK with SHA-256.
  Signing needs maintainer-owned secrets; keys are never committed or generated
  by the workflow.
- See `docs/RELEASE_2_0_0.md` for real-device checks and the signed-release
  checklist. Passing CI does not replace a physical device test or constitute
  distribution to users.

## NOVA 1.9.1: video playback polish

- Added a dedicated offline video timeline with current/total time, accessible
  seek control, and half-second position refresh.
- Timeline seeking is clamped to the local video's duration and updates only
  after the media player is prepared.
- Timeline polling stops when the screen pauses, playback completes, or the
  Activity is destroyed, avoiding unnecessary background UI updates.
- Existing audio foreground playback, saved positions, video PiP, and speed
  preferences remain unchanged.

# NOVA Downloader — Android / Java

NOVA is a redesigned, native Android media downloader built with Java and NewPipeExtractor.

Experimental Pornhub support accepts individual public viewkey and embed links.
The page request sends only the age_verified=1 cookie. No account, premium,
private or password-protected access is supported. NOVA reads up to 4 MiB
of HTML. NOVA can read one MP4 quality list (up to 256 KiB) from the canonical
site's /video/get_media endpoint even when the format label is absent.
Scheme-relative links resolve to HTTPS. When both formats are available,
discovery checks the highest MP4 candidate with one HEAD request (8 second
timeout). If it fails, NOVA offers HLS. HTTP 405 and 501 leave MP4 available
for servers without HEAD support. MP4 requests send the site root as referrer.
An existing queued selection skips this probe and keeps its format.
Only approved HTTPS media hosts are accepted. Public HLS VOD remains
available as a fallback and queued HLS transfers keep their original format.
For viewkey HLS, NOVA sends the site origin and root referrer to approved media hosts only. Each redirect and segment is checked separately. These headers omit the video identifier and cookies.
The queue stores the canonical page, height and format and refreshes links
before transfer and resume. A missing selection fails instead of switching
formats. MP4 redirects stay on provider or CDN hosts and require an MP4
or binary response type. Missing metadata, indirect quality APIs and restrictions
may prevent playback or download. Verify preview, pause, restart, resume and
HLS output on a device with authorized public media before release.

Supported input includes YouTube, SoundCloud, and public Spotify links. Spotify support
uses public track/album/playlist metadata to find a matching YouTube source; it does **not**
extract or bypass Spotify audio streams.

Downloads are handled by an Android foreground service and saved through the Android media
APIs, so queued work can continue when you leave the app and report progress in the
notification bar.

No Android SDK is required on your local machine to build the APK: GitHub Actions installs
the toolchain and produces the debug artifact.

## Responsible use

Use this project only for media you own, media you have permission to download, or content
whose license and applicable rules allow downloading. You are responsible for complying
with copyright law and the terms and policies of the services you access.

This project is not affiliated with, endorsed by, or sponsored by YouTube, Google, Spotify,
or SoundCloud. Their names and trademarks belong to their respective owners.


## NOVA interface

- **Explore:** prominent search and link entry, source chips, optional advanced filters,
  media previews and quality choices.
- **Transfers:** live progress, Wi-Fi-only mode, queue ordering, pause/resume, retry and
  cancellation controls.
- **Library:** completed and failed items with open/share/retry actions.
- Persistent three-destination bottom navigation, accessible 48 dp touch targets,
  high-contrast dark colors, scrollable source chips and a matching adaptive icon.
- The existing download engine and queue persistence remain unchanged by the redesign.

## NOVA 1.2: preferences and smarter library

- **Settings (gear icon):** change the app's primary interface language between Arabic,
  English, and the device language. Main navigation, search/transfer controls, Library,
  and Settings are bilingual; some detailed extraction/error descriptions remain English.
- **Preferred quality:** choose a default video resolution (360p to 2160p) and MP3 bitrate
  (128, 192 or 320 kbps). When that format exists, it appears first; unavailable
  qualities are never fabricated or downloaded automatically.
- **Network:** the same Wi-Fi-only restriction can now be changed in Settings.
- **Library:** search saved media by title, artist or format, filter by video/audio/
  subtitles/failed items, and sort by newest, oldest or title.
- Preferences stay on the device and do not need an account or internet connection.
- Existing queued tasks and saved files are retained when upgrading.

## NOVA 1.3: storage health and recovery

- Settings now includes **Storage & Recovery**, with an on-device view of space
  available to cache, paused/queued tasks and protected partial files.
- The scan reports task-specific temporary files eligible for cleanup. Files
  are never removed merely for being large: only recognized task-cache names
  older than 24 hours that do not belong to unfinished queue tasks qualify.
- Cleanup is **manual**, needs confirmation, and is blocked while a download
  worker is active. The worker and cleanup share a maintenance lock so they
  cannot write/delete the same cache entry concurrently.
- Completed media in Android MediaStore, thumbnails, other apps' files and
  partial files for queued or paused downloads are not selected.
- Files removed are counted and reported; an attempted cleanup is not treated
  as successful if files cannot be deleted.
- This does not scan or delete pending MediaStore rows left by an abrupt power
  loss. Those require a separate verified ownership/recovery workflow.

## NOVA 1.4: scheduling, playlists, signed releases

- **Daily download window:** optional start/end hours in device local time, including
  windows that cross midnight. The app checks the policy before selecting queued tasks
  and at transfer checkpoints. A blocked transfer remains queued for later.
- **Charging-only mode:** optional requirement to have a power source plugged in.
  Existing Wi-Fi-only preferences still apply.
- **Background reminder:** Android WorkManager periodically checks for queued work when
  a scheduling rule is enabled. An eligible task triggers a rate-limited tap-to-open
  reminder, not an automatic long-running foreground download from the background.
  Periodic checks are approximate, not exact alarms; Android can defer them.
  Android 13+ requires notification permission to show the reminder.
- **Playlists:** duplicate source URLs are removed without changing the order. The
  collection picker now supports searching within titles and selecting or clearing
  only the currently visible items, preserving selections hidden by filters.
- **Signed release workflow:** a separate manual Actions workflow checks tests and
  produces a signed release APK only when the repository's GitHub Actions secrets
  `NOVA_KEYSTORE_BASE64`, `NOVA_KEYSTORE_PASSWORD`, `NOVA_KEY_ALIAS`, and
  `NOVA_KEY_PASSWORD` are configured. The keystore must be generated and
  retained securely by the maintainer; no keys or passwords are committed.
  The workflow uploads a signed APK artifact but does not publish a public release.
  A debug APK remains available from the normal build workflow.

## NOVA 1.4.1: responsive storage recovery

- Safe cleanup now **returns immediately** if a transfer owns the cache-maintenance lock.
  Previously the operation could wait until a large download completed even though
  cleanup was meant to be unavailable while a transfer was running.
- Lock ownership, current worker status and queued-task protection are rechecked before
  deletion. Tests cover a busy lock owned by a different thread and a running worker.
- The download service, existing resume files and saved media remain unchanged.

## NOVA 1.4.2: crash-safe pending media recovery

- New downloads record the exact MediaStore URI in a local atomic ledger
  immediately after insertion, before copying media. Completed and successfully
  rolled-back rows are removed from the ledger.
- **Settings > Storage & Recovery** now shows tracked pending saves and offers a
  separately confirmed cleanup for entries older than one hour.
- Recovery deletes only a ledger-tracked row if MediaStore itself still reports
  `IS_PENDING=1`, no transfer is running and the worker maintenance lock is free.
  It never scans or bulk-deletes arbitrary library files.
- A completed media item (`IS_PENDING=0`) is never deleted, even if an interrupted
  ledger update left a marker behind.
- Failed/unverifiable deletions stay in the ledger for another manual inspection;
  corrupt ledgers are not silently replaced.
- The ledger is device-local (noBackupFilesDir) and is not included in cloud backup.
- Recovery is conservative and cannot repair a crash occurring in the tiny gap
  between MediaStore insertion and recording its URI; manual inspection is still
  required on real Android devices.

## NOVA 1.5: public X / Twitter post videos

- Paste an **X.com or Twitter.com public post link**, or share one into NOVA
  through Android. The Explore screen shows the attached MP4 video(s), lets you
  choose a clip, and queues it with the standard pause/resume manager.
- Supports public post video and GIF-as-MP4 files only. It does not access
  private, deleted, protected, paid or login-required posts.
- Video metadata is fetched from the independent **FxTwitter** public API
  (`api.fxtwitter.com`). This third-party service is not affiliated with X
  or NOVA. The app sends **only the numeric post ID**, not login details or
  tracking/query parameters. Video data is downloaded from `video.twimg.com`.
- If the third-party service is down, changes its JSON format, or no public MP4
  is available, the app reports an error rather than guessing a media URL.
- Selected video numbers are persisted in the queue URL so a paused item can
  be resolved again on resume without downloading a different clip.
- Only download videos you own or have permission to save. Respect licenses
  and the applicable rules of the publishing platform.

## NOVA 1.5.1: safer public X video lookup

- Accepts ordinary public X/Twitter post URLs and shared `/video/1` through
  `/video/16` suffixes. The video list is still displayed for explicit choice.
- Limits third-party FxTwitter JSON responses to 512 KiB even if the server omits
  the Content-Length header. Oversized metadata fails safely instead of being
  buffered without a limit.
- Rejects unsupported suffixes, untrusted domains, private/login-only posts and
  non-MP4 media. No account cookies are used or collected.
- Public post metadata is obtained from an **independent third-party API**;
  successful extraction depends on that service and X remaining accessible.

## NOVA 1.6: public X video provider fallback and HLS

- For public X/Twitter posts, NOVA tries **FxTwitter** for public metadata,
  then **vxTwitter** when the first provider is unavailable or has no supported media.
  Only the numeric public post ID is sent to each third-party endpoint.
- Prefer directly downloadable public MP4 variants. If none exists, NOVA can
  process a **finite, unencrypted MPEG-TS HLS** playlist available on
  `video.twimg.com`; it caches segments locally, then remuxes them to MP4
  without giving FFmpeg network access.
- On Android 11 or newer, a restored paused entry can show the last known
  process exit reason when Android supplies a matching record. The lookup
  stays on the device. It cannot diagnose earlier versions without a saved PID.
- After all public HLS segments arrive, NOVA saves a conversion checkpoint.
  Resume checks the local playlist and file lengths before requesting fresh links.
  MP4 assembly runs in a private worker process. If it stops, Resume retries
  assembly when the checkpoint is intact. Cancel deletes the cached files.
  Versions before 2.7.11 did not save this checkpoint.
- Partial segment cache survives pauses and restarts when the playlist fingerprint
  remains unchanged. A changed fingerprint with saved segments stops Resume and preserves the files. Explicit Retry clears the cache and starts a new transfer.
- Protection: HTTPS and CDN hostname allowlist, no redirects to other hosts,
  bounded metadata and manifest sizes, maximum 512 segments, 64 MiB per
  segment and 1 GiB total. The playlist must be finite with ENDLIST.
- Unsupported formats (DRM/encryption, live or gapped HLS, changing maps) fail with a clear error.
  No login cookies, private/protected posts or paywall bypass.
- MP4 downloads still use their normal resumable ranged requests.
  HLS resumes **between complete segments**; conversion may not pause
  instantly during the local FFmpeg remux.
- Public metadata and media URLs are provided by third parties that may
  change or become unavailable. No guarantee for every public post.
- Use only media you own or have permission to save.

## NOVA 1.6.1: open X and import local videos without an API subscription

- **Explore > Open post in X:** paste a valid X/Twitter post URL and open the
  canonical post through Android's registered X app or browser. NOVA does not
  receive login credentials, cookies or restricted media URLs.
- **Explore > Import saved video**, or **Library > Import a video from your device**:
  Android's system document picker lets you select a video already saved locally
  through authorized means. NOVA copies supported formats (MP4, WebM, 3GP, MOV,
  MKV) into `Movies/NOVA` using scoped MediaStore, then records the item as
  completed in NOVA's searchable Library, with Open and Share actions.
- The import runs off the main thread, checks file type and size, limits imports
  to 2 GiB and uses the existing pending-MediaStore crash-recovery ledger.
  If the Library entry cannot be persisted, the copied media is rolled back.
- **No X account connection, paid API, cookie import, background private-feed
  scraping or extra storage permissions.** Opening a post does not automatically
  download video from accounts requiring a login.
- Videos must already be available on the device for the import feature to work.
  Only import content you own or are authorized to save.

## NOVA 1.6.2: download integrity and retry reliability

- Validate partial HTTP 206 Content-Range units and exact byte ranges before appending
  to an existing download. Invalid responses fail closed instead of corrupting a file.
- A local expected length alone no longer marks an HTTP 416 response as complete.
  A valid server-provided total must match the local file and any recorded total.
- Retry HTTP 429 rate limits alongside transient server errors with bounded exponential
  backoff. Honor valid Retry-After seconds or HTTP dates, capped at 30 seconds;
  pause, cancellation and network scheduling still interrupt retry waits.
- Verify complete HTTP 200 bodies against a known expected size. Re-check free
  storage periodically during long un-ranged responses rather than only before
  the transfer starts.
- Regression tests cover malformed/unsupported Content-Range, unverified 416,
  HTTP 429 retry, bounded Retry-After and mismatched HTTP 200 size.
- No extra account permissions, background scraping or paid APIs.

## NOVA 1.6.3: HTTP representation safety

- Request uncompressed (`Accept-Encoding: identity`) file bytes for ranged downloads,
  and reject compressed server responses so saved offsets always refer to real bytes.
- For multi-chunk streams with a strong HTTP ETag, send `If-Range` on later
  requests and reject a changed ETag before appending mismatched content.
- Weak ETags and malformed validators are never used for `If-Range`.
  Existing paused downloads still use the prior known-length and range guards.
- MockWebServer regression tests cover compression rejection, identity encoding,
  unchanged and changed ETags, and weak validators.
- This is a transfer-integrity improvement; it does not add site-login access.

## NOVA 1.7: offline library playback and favorites

- **Library > Play** opens saved videos inside NOVA using Android's built-in
  `VideoView` and overlay controls. Tap the video for play/pause, timeline
  scrubbing and seeking; playback is local, with no remote-stream requests.
- Only previously completed, recognized MediaStore video items can be opened
  internally. The player activity is not exported and accepts a library task ID,
  not an arbitrary URI from another app.
- **Open externally** remains available for videos, and audio/subtitle files
  still open in a compatible installed app. If the native player cannot decode
  a saved video, an external-player fallback is offered.
- **Favorites:** star any completed library item and filter by Favorites.
  Favorites are stored locally, matched to the exact saved MediaStore URI
  rather than only its task ID, and do not alter or delete media.
- Preserves video position across activity recreation and pauses playback when
  NOVA goes into the background. Playback codec support follows the device.
- Focused unit tests exercise URI validation, private player intent, favorite
  persistence and search/filter behavior. No new Android permissions, accounts,
  external SDKs or API subscriptions are required.

## NOVA 1.7.1: offline audio and library playback compatibility

- **Library > Play in NOVA** now opens locally saved audio as well as video,
  including downloaded files stored under Android's MediaStore Downloads collection.
  MP3s published in the audio collection and imported videos remain supported.
- Offline audio player uses Android MediaPlayer with play/pause, seek bar, elapsed
  time and duration, playback completion, lifecycle pause and external-player fallback.
  Media files stay on-device; no external player or API subscription is required
  for supported Android audio formats.
- Playback accepts only completed NOVA queue records whose MediaStore URI is
  an expected Downloads, Audio or Video item. Incoming intents carry only a task
  ID, never an arbitrary remote URL or an untrusted storage path.
- Media loading is asynchronous and no playback is started while the activity
  is in the background. Unsupported formats offer an external-player fallback.
- Regression tests cover audio and video eligibility, rejected remote URIs,
  wrong media collections, intent safety and time labels.
- Video playback still uses the existing native VideoView. This release does
  not add codec support beyond Android's available decoders.

## NOVA 1.7.2: library and favorites resilience

- The Library skips malformed task records with missing state instead of crashing.
- Audio and subtitle filters tolerate missing metadata and preserve normal MIME categorization.
- Favorites are limited to successfully completed, locally saved MediaStore items.
  Remote URLs, untrusted content providers, and MediaStore URIs with query
  parameters cannot be marked as favorites.
- Regression tests cover missing state, missing/unknown media MIME types,
  subtitles and invalid favorite target URIs. Existing offline playback remains intact.

## NOVA 1.7.3: offline player skip controls

- Adds clearly labeled **10-second rewind and forward** buttons for both
  downloaded videos and audio played inside NOVA.
- Seeks stay inside the saved file's actual duration, even at start/end or on
  unusually long recordings, and controls stay disabled until playback is ready.
- Uses the existing MediaStore-owned saved media only. No internet streaming,
  new storage permissions, or changes to the download pipeline.
- Adds JUnit regression coverage for seek boundaries and integer overflow.

## NOVA 1.7.4: remember offline playback position

- Reopen a saved local video or audio file at the last meaningful playback position.
- Playback positions are stored on-device and bound to both queue task ID and the exact saved MediaStore URI, preventing position reuse for a replaced file.
- Clear the saved position when playback finishes or reaches the end; ignore very short starts.
- Restore transient rotation state without overwriting the saved position.
- Unit tests cover resumed playback, stale URIs, unsaved media, and completion.

## NOVA 1.7.5: library organization and possible duplicates

- Filter Library entries by source: YouTube, SoundCloud, X/Twitter, Spotify matches,
  local video imports, or other sources.
- Select **Possible duplicates** to review completed media with matching download
  requests and different MediaStore URIs, or imported videos with matching name,
  size and MIME type. Each candidate is labeled in the Library.
- Duplicate detection uses local queue metadata only. **Candidates are not
  byte-for-byte verified duplicates**. NOVA does not hash, read, delete, or
  modify any saved media as part of this feature.
- Failed, queued, unsafe-URI and unrecognized entries are excluded from duplicate
  suggestions. Other library search, sorting, favorites and playback stay intact.
- Robolectric tests cover source host classification and conservative duplicates.

## NOVA 1.7.6: source groups and safe copy review

- Library sorting adds **Group by source**, with visible source headings and
  newest downloads first within each source. Existing filters, search and sort
  choices are unchanged.
- The **Review copies** action appears on possible duplicate entries. A
  read-only dialog lists matching saved items and opens a selected copy in
  NOVA's player or an external viewer, so users can compare them.
- Matches use the existing conservative metadata rules, not content hashes.
  The dialog never deletes, moves, modifies or deduplicates any files.
- Unit tests check stable source grouping, unchanged queue order, candidate
  grouping and exclusion of untrusted or unfinished items.

## NOVA 1.7.7: safer Library open and share actions

- Open and Share now accept only completed entries with expected local MediaStore
  item references. Remote URLs, unfamiliar providers, malformed IDs, and URIs
  containing queries or fragments cannot be passed to another app.
- Library cards with an unavailable or untrusted saved-file reference show a
  clear warning instead of active Open, Share, Review, or Favorite controls.
- Sharing grants temporary **read-only** access to the exact saved URI, using
  both the stream extra and ClipData for receiving Android apps.
- Missing or malformed MIME metadata falls back to `application/octet-stream`
  rather than crashing or forwarding an invalid type.
- Robolectric regression tests cover legitimate saved files, rejected unsafe
  references, unfinished tasks, read permissions, and MIME fallback.
- No saved media is copied, deleted, changed, or inspected; downloads and queue
  persistence are unchanged. No new permissions are required.

## NOVA 1.7.8: library stability and UX

- Remember Library search, category, sort and source selectors across visits, with
  validated stored values and a bounded search string; no account or cloud sync.
- Check completed, trusted MediaStore files on a background thread using read-only
  file descriptors. Mark files as missing or inaccessible without removing their
  Library entries, favorites or stored files. Unknown provider failures are not
  misclassified as confirmed missing media.
- Disable external actions for entries confirmed missing or inaccessible, retain
  readable warnings, and explain errors in both Arabic and English. Recheck saved
  files when returning to the Library.
- Distinguish an empty Library from empty search, favorites, source, category and
  possible-copy results with localized messages.
- Cache completed/failed totals and duplicate metadata once per Library load.
  Search and filter changes operate on the snapshot, avoiding repeat queue reads
  or duplicate scans. Source filtering and grouped sorting use a single pass and
  sort without changing the underlying queue.
- Add Robolectric tests for persisted view controls, safe read-only file probing,
  empty states, duplicate URI deduplication and thousands of Library records.
- No new permissions, deletion, automatic cleanup, or changes to the download
  engine. Verification on physical devices is still recommended.

## NOVA 1.7.9: connection recovery and queued download resilience

- Check for a connected network before starting queued transfers. Ordinary
  internet loss (not just Wi-Fi-only loss) now leaves interrupted tasks queued
  with their partial files intact rather than failing and deleting the bytes.
- Network loss while resolving metadata is also treated as recoverable when the
  connection is actually unavailable. Permanent errors on a connected network
  still fail normally; the existing bounded HTTP retries are unchanged.
- User cancellation and pause take precedence over simultaneous network loss.
  The existing crash recovery still restores interrupted active tasks as paused
  so NOVA never silently overrides an intentional pause.
- Network callbacks resume the worker only while the existing foreground
  service is running. After a disconnect and service stop, a one-time
  WorkManager reminder waits for connectivity and invites the user to open
  NOVA. Android background foreground-service restrictions are respected.
- Transfers resume on an eligible foreground visit; the app does not silently
  start background downloads after an offline period. The queue UI displays
  localized internet/Wi-Fi waiting messages.
- Regression tests cover offline policy decisions, cancellation/pausing
  precedence, recovery prompts and restored task state. No new permissions,
  accounts, automatic deletion or unsupported network bypass.

## NOVA 1.8.0: navigation and responsive Library

- Explore, Transfers and Library now share a consistent three-destination
  navigation bar; moving from Library directly to Transfers or Explore is
  supported without backing through prior screens.
- Library adds one-tap quick category chips and a collapsible advanced filter
  section to keep search and actions usable on smaller phones.
- Library supports a list/grid display toggle and adapts grid columns to
  available screen width. Selection is saved locally alongside search, sort,
  category and source controls.
- The rich list view retains its playback, share, favorite and duplicate
  review controls. Grid tiles offer the same entry tap action and metadata;
  use list view for detailed actions.
- Retains the existing read-only MediaStore checks, download queue and all
  transfer recovery behavior; no file deletion or new permissions.
- Adds Robolectric tests for navigation, adaptive column policy, and persisted
  grid preference. Device testing is still recommended.

## NOVA 1.8.1: safe smart Library organization

- Create, rename and remove up to 25 custom collections entirely on-device.
  Collection membership uses both queue task ID and exact trusted MediaStore URI,
  protecting against ID reuse. Organizing or removing a collection never changes
  saved media files or queue records.
- Filter the Library by collection alongside existing search, source, format,
  sorting, favorites and duplicate suggestions.
- Select up to 100 completed, accessible saved items in list or grid mode. The
  selection is in-memory, reconciled when files change, and supports adding or
  removing labels, favoriting and read-only sharing of up to 50 files.
- Review candidate duplicate files in a richer dialog with source, format,
  availability and record ID. Matches are metadata-only and are never deleted.
- Corrupt collection metadata is not silently replaced. New Robolectric tests
  cover persistence, safe membership identity, batch selection and share grants.
- This update adds no permissions and no file or download deletion features.

## NOVA 1.8.2: public source quality and feedback

- X public posts now show distinct safe MP4 quality choices when the public
  metadata provider publishes different bitrates. Clip identity remains stable.
- Quality selection is stored as a bounded bitrate token rather than a signed
  stream URL and is validated against fresh public metadata upon resume.
  If the chosen quality disappears, the task fails visibly instead of silently
  changing quality. Existing queued X items keep their default best-quality
  behavior.
- HLS remains an explicitly labelled fallback for public, supported playlists.
  Private, encrypted, DRM-protected, login-restricted and unsupported streams
  are not bypassed.
- Localized, actionable error messages distinguish unavailable public media,
  metadata service failures, network outages, invalid links and rate limits.
  Raw provider error details are not shown in the main lookup status.
- New Robolectric tests cover safe variant choice, persisted quality selection,
  stale selections, and bilingual failure guidance. No new permissions.

## NOVA 1.9.0: offline player and background audio

- Five locally remembered audio/video speeds: 0.75x, 1x, 1.25x, 1.5x,
  and 2x. Playback position remains scoped to each saved MediaStore file.
- Saved video playback supports user-controlled Android Picture-in-Picture
  (PiP) while playing, with normal pausing when leaving the player outside PiP.
- Audio playback is moved into a user-started mediaPlayback foreground service
  with a transport notification, play/pause and stop actions, focus handling,
  headset-disconnection pausing and periodic position saving.
- Closing or rotating the player screen no longer releases background audio.
  Audio never automatically starts on boot, on connectivity, or on a timer.
- Service accepts only completed, trusted local audio references by task ID.
  Media files and download queue are not modified by player navigation.
- Robolectric tests cover speed persistence, PiP eligibility, safe media
  identities, start intent and foreground mediaPlayback declaration.
- Device checks remain important for PiP, Android focus and notification
  permissions across supported Android versions.

## Getting the APK

**Actions** tab → newest run → wait ~4 minutes → scroll to **Artifacts** → download
`app-debug-apk` → unzip → install. You'll need to allow install from unknown sources.

Every push to the default branch triggers a fresh build. You can also start one by hand
from the Actions tab via **Run workflow**.

## Tests and queue recovery

GitHub Actions runs local unit tests before building the debug APK. Tests
exercise atomic queue replacement and HTTP range/resume validation.

The queue is written with Android AtomicFile; a failed or interrupted save
should retain the last complete snapshot. Android backup and device-transfer
rules exclude queue.json, which contains short-lived signed media URLs and
refers to partial files not available after transfer.

## Why it's shaped this way

The repository uses an installed Gradle and includes adaptive launcher icon XML and vector layers. Screens are assembled in Java.
Those are either binary or extra files, and both are hostile to a phone-only workflow. So
the workflow installs Gradle itself, the UI is built in code, and the manifest points only
at framework resources. It's not how you'd normally lay out an Android project — it's what
survives being typed into a browser.

Versions, since you can't easily check these from a phone: AGP 8.13.0 with Gradle 8.13
(that pairing is from Google's own compatibility table), compileSdk 36, JDK 17.
NewPipeExtractor v0.26.5 — older extractor builds may hit YouTube delivery changes such as SABR
enforcement and return only a 360p muxed stream, with no adaptive formats at all.

## How the quality list works

YouTube serves two kinds of streams, and the list mixes both:

- **`1080p · merge with audio`** — DASH video-only. These carry no sound, so the app
  downloads the video track and the best AAC audio track separately, then merges them.
  This is where every resolution above 720p lives.
- **`360p · direct, no merge`** — muxed, video and audio already in one file. Tops out at
  360p on almost everything now, occasionally 720p. Goes straight to DownloadManager.
- **`Audio only`** — the audio track by itself, at full quality.

Both tracks are written interleaved, in timestamp order. This matters more than it sounds:
the obvious version — copy the whole video track, then the whole audio track — produces a
valid MP4 that plays badly, because MediaMuxer writes samples in the order it receives them.
That layout puts all the video in the first half of the file and all the audio in the second,
so playback seeks across the whole file and back for every 20ms of audio and read-ahead never
helps. It only shows at high resolutions: a 360p file fits in cache and the thrashing is free,
a 150MB 1080p60 file doesn't and it stutters.

The merge uses `MediaMuxer`, which is part of the Android framework. It's a remux, not a
re-encode: the compressed H.264 and AAC samples are copied into a new MP4 container
untouched. Takes a second or two and loses nothing. Video remuxing needs no FFmpeg, but a maintained FFmpegKit fork is now
included for MP3 encoding and subtitle conversion.

Only MPEG-4 video is offered for merging. YouTube also serves WebM/VP9 at the same
resolutions, but pairing VP9 with AAC needs a WebM muxer and a different audio choice —
two containers to reason about instead of one, for no visible difference.

## Read this before you're disappointed by the output

**Some sources expose only low-resolution formats.** This may result from
extractor or source changes, or from formats the app does not support.
The Streams diagnostic helper is not currently shown in the UI.

**Some videos will fail** with "Sign in to confirm you're not a bot." That's YouTube's
integrity check. poTokens are the workaround — the extractor accepts them but doesn't
generate them, and generating one means running YouTube's own JS in a WebView. NewPipe
still fights this one.

**It will break.** Not if, when. YouTube changes its player and extraction stops working.
The fix is nearly always bumping the NewPipeExtractor version in `app/build.gradle` and
letting Actions rebuild — which you can do from a phone in about thirty seconds.

## Pause and resume

Pausing is nearly free, and by accident. Downloads were already chunked into 4 MB ranged
requests to defeat YouTube's throttling, so stopping between chunks and later restarting from
the partial file's length needs almost nothing extra.

Resume trusts the length of the file on disk as the offset to ask for next. That's only safe
because of one invariant: partial files are append-only, and they're deleted outright on
cancel or failure. A file is never left in a state where its length lies about its contents.
Break that and resumed downloads corrupt silently.

A paused task re-runs from the top when resumed. An already-complete stage costs one request
that returns 416, which `fetchToFile` reads as "already have it all" — so the video stage
skips itself and the audio stage picks up where it stopped.

Stream URLs can expire. On a stale URL error the service tries to refresh
the stream URL and continue; extraction may still fail.

## Current format limits

Some media sources expose only a limited set of qualities. The current app
does **not** automatically inject poTokens: the PoToken helper is not wired
into extraction. Streams.diagnostics is also not displayed in the current UI.
The available formats depend on the source and extractor version.

## Why a Task is a page URL and not two URLs

Playlists and expiry-proof pause look like separate features and are the same one.

A playlist item is queued before it's ever been extracted — you pick 1080p once for forty
videos and none of them have stream URLs yet. A task paused overnight has stream URLs that
have since expired. Both need the same thing: a task that knows *what was asked for* and can
work out the URLs whenever it needs them.

So a `Task` is a page URL plus a `Spec` — kind, target height, audio track — and stream URLs
are a cache. Single videos arrive pre-resolved because extraction is what drew the list;
playlist items arrive with nothing; expired tasks throw theirs away and resolve again. One
mechanism, three situations.

`Streams` holds the selection logic because both sides now need it and they must agree. The
activity uses it to show you the options, the service to re-derive them later. If they ever
disagreed you'd pick 1080p and silently get something else.

**The hazard this creates:** resume trusts the partial file's length as its offset. A fresh
URL is supposed to serve identical bytes for the same itag, and does — but if it ever didn't,
appending to the old partial would produce a corrupt file with no error anywhere. So the byte
length from the first attempt is recorded and re-checked; a mismatch fails loudly instead.

## The queue survives the process

The queue is written to `queue.json` in the app's files dir on every state change, and read
back by whichever of the activity or service is alive first.

Without this, expiry-proof resume was a claim rather than a feature. The queue lived in a
static list, so swiping the app away — or Android reclaiming the process, which is the norm
overnight — took every paused task with it and left its partial files orphaned in cache
forever. "Pause overnight" is exactly the case where the process doesn't survive.

The nice part falls out of an invariant that already existed. A task that was mid-transfer
when the process died has a valid partial on disk, because partials are append-only and are
deleted only on cancel or failure. That is precisely the pause invariant — so a killed
transfer and a paused one are the same situation, and restore identically. Any active state
comes back as PAUSED and resumes correctly. Crash recovery came free.

Stream URLs are persisted too, stale or not: if they still work a restored task saves a
request, and if they don't the 403 path re-derives them anyway.

## The queue

Everything goes through `DownloadService`, a foreground service — including single-file
downloads that once went to `DownloadManager`. Two mechanisms meant two progress models and
two different behaviours when backgrounded, which is worse than either one alone.

Tasks run one at a time. Tap a live task in the Downloads tab to cancel it; the worker checks
between chunks, so it stops in a second or so rather than after finishing the file.

The activity polls the task list every 500ms while it's on screen. Polling rather than
registering a listener: nothing to leak, and the service outlives the activity by design.

## The look

Dark, monospaced, dense — an instrument panel rather than a feed. The subject is codecs,
containers, bitrates and byte counts, so it's built to read as machine data: mono for
anything a machine produced, sans for prose. Amber means in transit and nothing else is
allowed to use it.

The one flourish is progress: a hairline rule under each row that fills, not a bar widget, so
a queue reads as several lines advancing at different rates. It's two weighted views rather
than a `ProgressBar` — weight 0 collapses to nothing, so 0% and 100% both work without a
special case.

Custom fonts are the obvious next lever and are deliberately absent: font files are binary.
Monospace is a system face, which is why it carries the personality here.

Every text size multiplies through `Ui.TYPE_SCALE`, so adjusting the whole scale is one
number rather than thirty scattered edits.

Tabs switch by horizontal fling as well as by tapping. The gesture detector is fed from
`dispatchTouchEvent` and never consumes anything — it only watches. Intercepting would mean
fighting the ListViews for the gesture, and a ListView calls `requestDisallowInterceptTouchEvent`
as soon as it starts scrolling, so an interception-based version drops swipes that begin on a
scrolled list.

The launcher icon is an adaptive icon whose layers are vectors rather than the usual PNG set,
for the same reason. A play triangle turned to point down over a bar: a play button one way, a
download arrow hitting a floor the other.

## Known limits

- MPEG-4 with a muxable codec for merging. AV1 is offered only on Android 12+, since
  MediaMuxer couldn't put it in an MP4 before that. No WebM/VP9, no HLS, no live streams.
- Playlists are capped at 200 items — each page is another round trip.
- Supported subtitle inputs are converted to SRT through the maintained FFmpegKit
  dependency. Availability depends on the source.
- A task killed during SAVING leaves a pending MediaStore row behind. It's invisible and the
  system reaps it after a week.
- One task at a time.
- Debug signing. If you switch on `minifyEnabled` for a release build later, you need
  ProGuard keep rules for Rhino or signature deobfuscation gets stripped and the app
  breaks in release only.
- Distributed as a sideload/debug build. Review the policies of any app store or service before distributing it there.

## Why downloads are chunked

YouTube throttles a single long-lived GET on a stream URL down to roughly playback speed.
The intent is to stop a player buffering an entire video ahead of itself; a downloader eats
the same limit, and no amount of local bandwidth helps because the cap is applied at the
far end. So `fetchToFile` requests the file in 4 MB ranges instead of asking for all of it
at once — each request gets a fresh budget. It's the same trick yt-dlp uses.

If it's still slow, the next lever is fetching several ranges in parallel rather than one
after another. That needs a `RandomAccessFile` and seeks instead of a plain append, which
is why it isn't here yet.

## Audio track selection

YouTube ships dubbed audio tracks alongside the original, frequently at identical bitrates.
Ranking on kbps alone picks whichever the extractor happened to list first — a coin flip
between the original and a dub, and one that looks like a bug in the muxer rather than a bad
guess about language.

`rank()` treats `AudioTrackType.ORIGINAL` as decisive and uses bitrate only to break ties.
But that only helps when YouTube tags the tracks at all, and it doesn't always. So the choice
isn't left to ranking alone: a dropdown above the format list shows every merge-eligible
track, defaulted to the ranked best, and the merge reads it at download time.

Each entry spells out its type. If they all read `(untagged)`, YouTube sent no track metadata,
`rank()` had nothing to work with, and the dropdown is the only thing preventing a random
language. That's worth seeing on screen rather than discovering in a finished file.

## License

NOVA source is provided under [MIT](LICENSE). APK dependencies carry separate terms documented in [Third-party notices](THIRD_PARTY_NOTICES.md).

## AURORA UI redesign

The native Android UI uses a central design system with a dark canvas and fresh
lime accent. Explore, Downloads, History, incoming share links, and the launcher
are visually coordinated. Explore contains link and text search with collapsible
source/duration/sort filters. Downloads has queue progress cards, a summary,
Wi-Fi preference, batch actions, collapsible sorting, and overflow-safe controls.
History includes status badges and open/share actions.

No WebView, new UI framework, or change to the queue's on-disk format is needed.
The views style themselves on creation, replacing post-render UI mutations.

## Android interface

NOVA uses a charcoal background, lime primary actions, mint secondary accents
and text labels for transfer states. The three navigation icons open Explore,
Transfers and Library. Explore places discovery beside recent searches directly
below the input. More tools opens X and local import actions. In Library,
open Library tools for collections, filters and multi-select. Use the three-dot
menu on a file for secondary actions such as favorites or external playback.
Transfers shows bulk controls only when applicable. Imported files have no
shareable source link.

Shared view styles live in `Ui.java`, navigation in `NovaNavigation.java`
and native dialog and launch colors in `res/values/styles.xml`. Keep the
launcher and native theme aligned with the shared palette. Validate English
and Arabic layouts using the [device checklist](docs/PHYSICAL_DEVICE_ACCEPTANCE.md).

Empty Transfers offers **Explore media**. When a filter hides every row,
**Show all downloads** resets the filter and preserves the sort order.
**Clear finished entries** appears only in the unfiltered queue with completed,
failed or cancelled records. It clears those records from Transfers and Library
while leaving the media files on the device.
