# NOVA Downloader glossary

| Term | Meaning |
| --- | --- |
| AES-CTR | AES counter mode. MEGA uses it to decrypt the file bytes. |
| APK signing | Cryptographic signing of the APK so Android can validate it and determine upgrade compatibility. |
| AVC | Advanced Video Coding (H.264), a video codec often paired with AAC audio in MP4. |
| CD | Continuous delivery. NOVA can prepare a signed draft for review and requires separate publication approval. |
| CI | Continuous integration. GitHub Actions runs tests and builds against repository commits. |
| Completed output checkpoint | The optional per-task queue record for a ready-to-publish cache file. NOVA checks its kind, byte length and modification time before retrying publication. |
| Data sync | Android foreground-service type used for downloads. Android 15+ limits its background runtime for apps targeting API 35+. |
| DNS rebinding | A hostname returning different addresses over time. NOVA checks addresses used for connections to public resources. |
| Download queue | The persisted tasks and states NOVA uses to schedule and recover downloads. |
| Draft release | A GitHub Release visible to maintainers before publication. |
| Foreground service | Android service that performs user-visible work with a notification and platform lifecycle rules. |
| fMP4 | Fragmented MP4. An initialization section describes the tracks used by the media fragments. |
| HEAD | HTTP method for checking response headers without downloading a media body. A successful HEAD does not guarantee a complete download. |
| HLS conversion checkpoint | Queue digest of a completed local playlist and ordered segment lengths, checked before retrying MP4 assembly. |
| HLS | HTTP Live Streaming. NOVA accepts limited forms of completed, unencrypted video-on-demand playlists. |
| Instrumentation test | A test running against an installed Android app on an emulator or device. |
| Manifest | An HLS playlist that lists variants or segments. In Android context, the application manifest declares app components, permissions and policy. |
| MediaMuxer | Android component that writes encoded samples into a container without re-encoding. |
| MediaStore | Android's provider for media and downloads. NOVA copies completed output into a pending row before making it visible. |
| MEGA Meta-MAC | The integrity value computed from per-chunk authentication data and compared before publication. |
| Partial download | Incomplete content in private cache held for a compatible resume. |
| Pending media ledger | NOVA's record of newly inserted MediaStore rows awaiting finalization or recovery. |
| PiP | Picture-in-Picture, the small floating Android video window. |
| Resume identity | The evidence that saved bytes and newly requested bytes belong to the same representation, such as a strong ETag or a validated source identifier. |
| Robolectric | A JVM test framework that simulates Android APIs for host-side tests. |
| Segment | An HLS media unit referenced by a playlist. A complete segment can be kept in private cache on resume. |
| Release tag reservation | A create-only Git tag at the verified main SHA, followed by an inventory check requiring no matching release before draft creation. A failed attempt can leave the tag occupied. |
| Signing certificate | Public certificate identifying the APK signer. NOVA compares its SHA-256 digest against the established identity before creating a draft. |
| Spotify metadata | Public track names, artists, cover references and collection membership used to propose YouTube matches. |
| SSRF | Server-side request forgery. The same destination-validation concern applies when this client is induced to request unintended local or private destinations. |
| Storage reserve | Free-space margin NOVA preserves on the volume it writes to. MediaStore publication holds 32 MiB in addition to the remaining output bytes. |
| SurfaceView | Android view with a separate rendering surface. VideoView uses it to show decoded frames behind the app window. |
| URL validation | Checks scheme, authority, credentials, port, destination and provider rules before requesting remote data. |
| Viewkey | Identifier for one public Pornhub video. NOVA combines its canonical page with a media format and height selection (h0 for unspecified height) to refresh temporary stream links. |
