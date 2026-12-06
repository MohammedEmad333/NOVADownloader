# 0005 — Run Android instrumentation on two platform versions

Date — 2026-12-06

Status — Accepted in the audit branch

## Context

JVM tests cover pure logic and simulated lifecycle. MediaStore and the activity lifecycle also need Android framework coverage.

## Decision

Retain JVM tests and add small offline instrumentation tests on API 35 and 36. Use the real publication component with a uniquely named test row and exact-row cleanup.

## Rationale

A small emulator matrix covers the current foreground-service policy generations and gives framework-level CI evidence.

## Alternatives

A JVM-only suite cannot validate the device content provider. A larger emulator grid would increase test time without replacing physical hardware acceptance.

## Consequences

CI runs two additional jobs. Provider playback, foreground timeouts and signed upgrades remain device acceptance items.

## Risks

Hosted emulator availability and platform behavior can differ from physical devices.

## References

[Device tests](../../app/src/androidTest/java/com/example/ytdl/NovaDeviceTest.java) · [Android service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout)
