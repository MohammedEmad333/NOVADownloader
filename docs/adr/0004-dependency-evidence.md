# 0004 — Keep runtime versions pinned and record distribution evidence

Date — 2026-12-06

Status — Accepted in the audit branch

## Context

NOVA packages a GPL Java dependency and an LGPL native distribution with transitives.

## Decision

Track exact direct versions and collect the resolved release graph and packaged native entries as CI evidence. Require component-level review for distribution.

## Rationale

A source repository license or Maven artifact label alone does not inventory the compiled APK.

## Alternatives

Bundling a license assertion without reconciling the AAR and APK would leave the native and transitive obligations unverified.

## Consequences

Upgrades require provider and codec regression checks. The original source license remains in the repository.

## Risks

Source and notice obligations for the combined APK need maintainer licensing review.

## References

[Third-party notices](../../THIRD_PARTY_NOTICES.md)
