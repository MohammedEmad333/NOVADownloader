# 0003 — Budget both MEGA file copies before transferring

Date — 2026-12-06

Status — Accepted in the audit branch

## Context

MEGA keeps ciphertext in cache, then writes a decrypted file and verifies Meta-MAC before publication.

## Decision

Budget remaining ciphertext, full plaintext and a 32 MiB reserve before transfer, repeat checks at chunk boundaries and before decryption, and keep ciphertext on recoverable storage shortage.

## Rationale

The bounded subtraction comparisons avoid overflow, and preserving ciphertext avoids discarding valid resumable bytes.

## Alternatives

In-place decryption changes failure recovery and could invalidate the existing resume and authenticity contract.

## Consequences

A fresh download initially needs space for roughly twice the media size plus the reserve. MediaStore publication can require additional capacity.

## Risks

Concurrent apps can consume space between checks. Verification must finish before publication can begin.

## References

[MEGA implementation](../../app/src/main/java/com/example/ytdl/MegaPublicFile.java)
