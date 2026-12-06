"""Fail-closed release inventory and artifact checks for the draft workflow."""
import hashlib
import json
from pathlib import Path
import re
import sys

APK = "nova-release-signed.apk"


def check_inventory(tag, tag_pages, release_pages, created_id=None):
    if not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", tag):
        raise ValueError("Invalid release tag")
    for pages in (tag_pages, release_pages):
        if not isinstance(pages, list) or not pages or any(
            not isinstance(page, list) for page in pages
        ):
            raise ValueError("Incomplete GitHub release or tag inventory")
    for page in tag_pages:
        for item in page:
            if item["name"] == tag:
                raise ValueError(f"Git tag {tag} already exists")
    releases = [item for page in release_pages for item in page]
    for release in releases:
        name, draft, release_id = release["tag_name"], release["draft"], release["id"]
        if type(draft) is not bool or type(release_id) is not int:
            raise ValueError("Unexpected GitHub release record")
        if name == tag and release_id != created_id:
            kind = "Draft" if draft else "Published"
            raise ValueError(f"{kind} release {tag} already exists")
    # This preserved draft is a positive visibility check. An empty listing can
    # mean the API caller cannot see drafts, even when the request succeeds.
    if not any(item["tag_name"] == "v2.7.2" and item["draft"] for item in releases):
        raise ValueError("Cannot prove draft visibility: expected existing v2.7.2 draft")
    if created_id is not None and not any(
        item["id"] == created_id and item["tag_name"] == tag and item["draft"]
        for item in releases
    ):
        raise ValueError("New draft missing from release inventory")


def verify_artifacts(directory, sha, name, code, sign_digest):
    if not re.fullmatch(r"[0-9a-f]{40}", sha):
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
        if command == "inventory":
            tag, tags, releases, *created = args
            check_inventory(tag, json.loads(Path(tags).read_text()),
                            json.loads(Path(releases).read_text()),
                            int(created[0]) if created else None)
        elif command == "artifacts":
            directory, *identity = args
            verify_artifacts(Path(directory), *identity)
        else:
            raise ValueError("Unknown release check")
    except (ValueError, TypeError, KeyError, OSError) as failure:
        sys.exit(f"Release gate: {failure}")
