# 0001 — Manually gate APK signing and isolate draft creation

Date — 2026-12-06

Status — Proposed

## Context

The former privileged workflow consumed a build completion event and trusted the branch name without checking the original event or source repository ID.

## Decision

Allow manual runs from the canonical main branch. Require a successful push build for the same SHA and workflow ID. Keep unsigned build, environment-bound signing, and draft creation in different jobs.

## Rationale

The event gate excludes PRs and forks. The signing job has no repository write access or Gradle build steps.

## Alternatives

Automatic signing can be reconsidered after environment protections are verified. The existing completion-event trigger was removed.

## Consequences

Maintainers must configure the signing environment and established certificate fingerprint. The draft writer reserves the vacant tag with a create-only request before creating the draft; it verifies the inventory after reservation and again after draft creation. All new releases remain drafts until manual acceptance.

## Risks

Any remaining repository-level signing secrets are outside the environment boundary and must be removed after their migration is verified. The old trigger was replaced on main by PR #99 and the workflow remains manually disabled pending owner authorization. Reserving a tag is externally visible and is not atomic with draft creation; a partial attempt may leave an occupied tag or draft. Stop retries and preserve evidence. Without a second reviewer, there is no independent signing approval.

## References

[Signing workflow](../../.github/workflows/signed-release.yml) · [GitHub environments](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments)
