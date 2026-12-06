#!/usr/bin/env bash
# Uses read-only API calls even when invoked by the draft writer.
set -euo pipefail
tag="$1"
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
repo="repos/$GITHUB_REPOSITORY"
if [[ "$(gh api "$repo/git/ref/heads/main" --jq .object.sha)" != "$GITHUB_SHA" ]]; then
  echo "Selected SHA is no longer the current main commit" >&2
  exit 1
fi
gh api --paginate --slurp "$repo/tags?per_page=100" > "$scratch/tags.json"
gh api --paginate --slurp "$repo/releases?per_page=100" > "$scratch/releases.json"
python3 -B .github/scripts/release_assets.py inventory \
  "$tag" "$scratch/tags.json" "$scratch/releases.json" "${@:2}"
