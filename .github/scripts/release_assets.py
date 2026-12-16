"""Fail-closed release inventory and artifact checks for the draft workflow."""
import hashlib
import json
from pathlib import Path
import re
import sys

APK = "nova-release-signed.apk"


PAGE_SIZE = 100
SHA_PATTERN = r"[0-9a-f]{40}"


def inventory_records(pages):
    if not isinstance(pages, list) or not pages:
        raise ValueError("Incomplete GitHub release or tag inventory")
    for index, page in enumerate(pages):
        if not isinstance(page, list) or len(page) > PAGE_SIZE:
            raise ValueError("Malformed GitHub inventory page")
        if index < len(pages) - 1 and len(page) != PAGE_SIZE:
            raise ValueError("Incomplete GitHub inventory pagination")
        if any(not isinstance(item, dict) for item in page):
            raise ValueError("Malformed GitHub inventory record")
        yield from page


def matching_inventory(tag, tag_pages, release_pages):
    if not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", tag):
        raise ValueError("Invalid release tag")

    tags = []
    for item in inventory_records(tag_pages):
        name = item.get("name")
        commit = item.get("commit")
        sha = commit.get("sha") if isinstance(commit, dict) else None
        if not isinstance(name, str) or not name or not isinstance(sha, str) or not re.fullmatch(SHA_PATTERN, sha):
            raise ValueError("Malformed GitHub tag record")
        if name == tag:
            tags.append(item)

    releases = []
    seen_ids = set()
    legacy_draft_visible = False
    for item in inventory_records(release_pages):
        name, draft, release_id = item.get("tag_name"), item.get("draft"), item.get("id")
        if (not isinstance(name, str) or not name or type(draft) is not bool
                or type(release_id) is not int or release_id <= 0 or release_id in seen_ids):
            raise ValueError("Malformed or duplicate GitHub release record")
        seen_ids.add(release_id)
        if name == tag:
            releases.append(item)
        if name == "v2.7.2" and draft:
            legacy_draft_visible = True

    if not legacy_draft_visible:
        raise ValueError("Cannot prove draft visibility: expected existing v2.7.2 draft")
    return tags, releases


def check_release_slot_available(tag, tag_pages, release_pages):
    tags, releases = matching_inventory(tag, tag_pages, release_pages)
    if tags:
        raise ValueError(f"Git tag {tag} already exists")
    if releases:
        kind = "Draft" if releases[0]["draft"] else "Published"
        raise ValueError(f"{kind} release {tag} already exists")


def verify_expected_tag(tag, expected_sha, tags):
    if not isinstance(expected_sha, str) or not re.fullmatch(SHA_PATTERN, expected_sha):
        raise ValueError("Invalid source SHA")
    if len(tags) != 1:
        raise ValueError(f"Expected exactly one Git tag {tag}; found {len(tags)}")
    if tags[0]["commit"]["sha"] != expected_sha:
        raise ValueError(f"Git tag {tag} points to a different source commit")


def verify_reserved_slot(tag, expected_sha, tag_pages, release_pages):
    """The create-only tag must exist at the source SHA; no release may exist yet."""
    tags, releases = matching_inventory(tag, tag_pages, release_pages)
    verify_expected_tag(tag, expected_sha, tags)
    if releases:
        raise ValueError(f"Release {tag} appeared after tag reservation")


class DraftNotVisible(ValueError):
    """A valid inventory has not yet listed the newly created draft."""


def verify_created_release(tag, expected_sha, created_id, tag_pages, release_pages):
    if type(created_id) is not int or created_id <= 0:
        raise ValueError("Invalid created release ID")
    tags, releases = matching_inventory(tag, tag_pages, release_pages)
    verify_expected_tag(tag, expected_sha, tags)
    if not releases and not any(item["id"] == created_id for item in inventory_records(release_pages)):
        raise DraftNotVisible(f"Expected exactly one release for {tag}; found 0")
    if len(releases) != 1:
        raise ValueError(f"Expected exactly one release for {tag}; found {len(releases)}")
    release = releases[0]
    if release["id"] != created_id:
        raise ValueError(f"Release ID for {tag} does not match the creation response")
    if release["draft"] is not True or release.get("prerelease") is not True:
        raise ValueError(f"Release {created_id} is not a draft prerelease")
    if release.get("target_commitish") != expected_sha:
        raise ValueError(f"Release {created_id} target SHA does not match the source commit")
    if release.get("assets") != []:
        raise ValueError(f"Release {created_id} has unexpected or unverified assets")


def verify_artifacts(directory, sha, name, code, sign_digest):
    if not re.fullmatch(SHA_PATTERN, sha):
        raise ValueError("Invalid source SHA")
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", name) or not re.fullmatch(r"[1-9][0-9]*", code):
        raise ValueError("Invalid release version identity")
    if not re.fullmatch(r"[0-9a-f]{64}", sign_digest):
        raise ValueError("Missing verified signing checksum")
    provenance = (directory / "RELEASE_PROVENANCE.txt").read_text().splitlines()
    if provenance != [sha, name, code]:
        raise ValueError("Signed artifact source SHA or version identity mismatch")
    if (directory / "SHA256SUMS.txt").read_text() != f"{sign_digest}  {APK}\n":
        raise ValueError("Signed APK checksum manifest mismatch")
    with (directory / APK).open("rb") as apk:
        if hashlib.file_digest(apk, "sha256").hexdigest() != sign_digest:
            raise ValueError("Signed APK checksum mismatch")


if __name__ == "__main__":
    try:
        command, *args = sys.argv[1:]
        if command in ("pre-creation", "tag-reserved", "post-creation"):
            tag, tags, releases, *identity = args
            inventories = tuple(json.loads(Path(path).read_text()) for path in (tags, releases))
            if command == "pre-creation":
                if identity:
                    raise ValueError("Unexpected pre-creation arguments")
                check_release_slot_available(tag, *inventories)
            elif command == "tag-reserved":
                sha, = identity
                verify_reserved_slot(tag, sha, *inventories)
            else:
                sha, created_id = identity
                verify_created_release(tag, sha, int(created_id), *inventories)
        elif command == "artifacts":
            directory, *identity = args
            verify_artifacts(Path(directory), *identity)
        else:
            raise ValueError("Unknown release check")
    except DraftNotVisible as failure:
        print(f"Release gate: {failure}", file=sys.stderr)
        sys.exit(75)
    except (ValueError, TypeError, KeyError, OSError) as failure:
        sys.exit(f"Release gate: {failure}")
