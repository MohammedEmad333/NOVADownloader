# 0006. Run local HLS conversion in a private worker process

Date 2026-12-16

Status Proposed

## Context
A process exit near the end of a transfer can force playlist resolution again. A refreshed signed manifest can invalidate the segment cache. The reported device exit has no crash trace.

## Decision
Persist a queue checkpoint after creating the complete local playlist. Check its digest and the ordered file lengths before bypassing remote resolution. Use a non-exported bound service in a separate process for local FFmpeg work. Pass only the task ID. Keep the queue and MediaStore publication in the main process.

## Alternatives
In-process exception handling cannot contain native faults. Ignoring signed URL changes for partial playlists risks mixing different media.

## Consequences
An extra process costs memory. A failed conversion pauses for explicit retry. Cache eviction, missing checkpoints and incomplete downloads still require normal resolution. The length check cannot detect same-size corruption. This is process separation within one app UID, not a security sandbox.

## References
[Public HTTPS validation](0002-public-https.md) and [Android instrumentation](0005-android-instrumentation.md).
