# 0002 — Validate public HTTPS destinations at connection time

Date — 2026-12-06

Status — Accepted in the audit branch

## Context

Android disallows cleartext traffic. Public media, manifests, provider redirects, and DNS answers are supplied externally.

## Decision

Use a shared HTTPS policy with port 443, no URL credentials, public route addresses and per-hop redirect validation. Upgrade HTTP only for known provider shares and MEGA CDN endpoints.

## Rationale

Checking DNS in the resolver used by the direct socket removes the gap between preflight resolution and connection.

## Alternatives

A preflight-only DNS query leaves the route unchecked. Custom and system proxies can bypass local DNS enforcement.

## Consequences

Public hosts on custom ports, HTTP-only media, and proxy-dependent networks may fail. Provider paths can set tighter host restrictions.

## Risks

Provider endpoints and address allocations can change. Live providers and network transitions require device acceptance.

## References

[PublicUrls](../../app/src/main/java/com/example/ytdl/PublicUrls.java)
