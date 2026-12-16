#!/usr/bin/env bash
# Uses read-only API calls even when invoked by the draft writer.
set -euo pipefail
mode="${1:-}"
case "$mode:$#" in
  pre-creation:2|tag-reserved:2|post-creation:3) ;;
  *)
    echo "Usage: $0 pre-creation TAG | tag-reserved TAG | post-creation TAG RELEASE_ID" >&2
    exit 1
    ;;
esac
tag="$2"
[[ "$GITHUB_SHA" =~ ^[0-9a-f]{40}$ ]]
identity=()
if [[ "$mode" == tag-reserved ]]; then
  identity=("$GITHUB_SHA")
elif [[ "$mode" == post-creation ]]; then
  identity=("$GITHUB_SHA" "$3")
fi
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
repo="repos/$GITHUB_REPOSITORY"
# GitHub may acknowledge creation before the release appears in list results.
# Retry reads only. Never recreate a tag or draft, or skip the inventory gate.
for delay in 0 1 2 4 8 16; do
  if (( delay )); then
    echo "Waiting ${delay}s for draft visibility" >&2
    sleep "$delay"
  fi
  gh api --paginate --slurp "$repo/tags?per_page=100" > "$scratch/tags.json"
  gh api --paginate --slurp "$repo/releases?per_page=100" > "$scratch/releases.json"
  if [[ "$(gh api "$repo/git/ref/heads/main" --jq .object.sha)" != "$GITHUB_SHA" ]]; then
    echo "Selected SHA is no longer the current main commit" >&2
    exit 1
  fi
  if python3 -B .github/scripts/release_assets.py "$mode" \
    "$tag" "$scratch/tags.json" "$scratch/releases.json" "${identity[@]}"; then
    exit 0
  else
    status=$?
  fi
  if [[ "$mode" != post-creation || "$status" != 75 ]]; then
    exit "$status"
  fi
done
echo "Draft still missing after six checks; stopping before upload" >&2
exit 1
