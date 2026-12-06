# 0001 — Manually gate APK signing and isolate draft creation

Date — 2026-12-06

Status — Accepted in the audit branch

## Context

The former privileged workflow consumed a build completion event and trusted the branch name without checking the original event or source repository ID.

## Decision

Allow manual runs from the canonical main branch. Require a successful push build for the same SHA and workflow ID. Keep unsigned build, environment-bound signing, and draft creation in different jobs.

## Rationale

The event gate excludes PRs and forks. The signing job has no repository write access or Gradle build steps.

## Alternatives

Automatic signing can be reconsidered after environment protections are verified. The existing completion-event trigger was removed.

## Consequences

Maintainers must configure the signing environment and established certificate fingerprint. All new releases remain drafts until manual acceptance.

## Risks

Repository-level signing secrets remain outside this boundary until administrators migrate them. The current main workflow remains active until the change is merged.

## References

[Signing workflow](../../.github/workflows/signed-release.yml) · [GitHub environments](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments)
