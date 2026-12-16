import hashlib
import json
import os
import subprocess
from pathlib import Path
import tempfile
import unittest

from release_assets import (
    APK, check_release_slot_available, verify_artifacts, verify_created_release,
    verify_reserved_slot,
)

LEGACY = {"id": 12, "tag_name": "v2.7.2", "draft": True}
TAG = "v2.7.3"
SHA = "a" * 40
OTHER_SHA = "b" * 40
TAG_RECORD = {"name": TAG, "commit": {"sha": SHA}}
CREATED_ID = 13
CREATED = {
    "id": CREATED_ID, "tag_name": TAG, "draft": True, "prerelease": True,
    "target_commitish": SHA, "assets": [],
}


class DraftVisibilityTest(unittest.TestCase):
    def run_gate(self, records):
        root = Path(__file__).resolve().parents[2]
        with tempfile.TemporaryDirectory() as tmp:
            count = Path(tmp) / "calls"
            gh = Path(tmp) / "gh"
            gh.write_text("""#!/usr/bin/env bash
set -eu
case "$*" in
  */tags[?]*) echo "$TAGS" ;;
  */releases[?]*)
    echo read >> "$COUNT"
    sed -n "$(wc -l < "$COUNT")p" "$PAGES" ;;
  *git/ref/heads/main*) echo "$GITHUB_SHA" ;;
  *) exit 2 ;;
esac
""")
            gh.chmod(0o755)
            sleep = Path(tmp) / "sleep"
            sleep.write_text("#!/bin/sh\nexit 0\n")
            sleep.chmod(0o755)
            pages = Path(tmp) / "pages"
            pages.write_text("".join(json.dumps([[LEGACY, *row]]) + "\n" for row in records))
            env = dict(os.environ, PATH=tmp + os.pathsep + os.environ["PATH"],
                       GITHUB_SHA=SHA, GITHUB_REPOSITORY="test/repo", COUNT=str(count),
                       PAGES=str(pages), TAGS=json.dumps([[TAG_RECORD]]))
            result = subprocess.run(
                ["bash", ".github/scripts/check_release_slot.sh", "post-creation", TAG, str(CREATED_ID)],
                cwd=root, env=env, capture_output=True, text=True)
            return result.returncode, len(count.read_text().splitlines())

    def test_delayed_visibility(self):
        self.assertEqual(self.run_gate([[], [], [CREATED]]), (0, 3))

    def test_timeout(self):
        self.assertEqual(self.run_gate([[]] * 6), (1, 6))

    def test_wrong_id_fails_immediately(self):
        self.assertEqual(self.run_gate([[dict(CREATED, id=99)], [CREATED]]), (1, 1))


class PreCreationTest(unittest.TestCase):
    def test_unused_version_with_legacy_draft_visible(self):
        check_release_slot_available(TAG, [[dict(TAG_RECORD, name="v2.3.0")]], [[LEGACY]])

    def test_existing_tag_on_later_page(self):
        first_page = [dict(TAG_RECORD, name=f"v1.0.{index}") for index in range(100)]
        with self.assertRaisesRegex(ValueError, "Git tag"):
            check_release_slot_available(TAG, [first_page, [TAG_RECORD]], [[LEGACY]])

    def test_existing_draft(self):
        with self.assertRaisesRegex(ValueError, "Draft release"):
            check_release_slot_available(TAG, [[]], [[LEGACY, CREATED]])

    def test_existing_published_release(self):
        with self.assertRaisesRegex(ValueError, "Published release"):
            check_release_slot_available(TAG, [[]], [[LEGACY, dict(CREATED, draft=False)]])

    def test_missing_draft_visibility(self):
        for releases in ([[]], [[dict(LEGACY, draft=False)]]):
            with self.subTest(releases=releases), self.assertRaisesRegex(ValueError, "draft visibility"):
                check_release_slot_available(TAG, [[]], releases)

    def test_incomplete_pagination(self):
        for tags, releases in (([], [[LEGACY]]), ([[], [TAG_RECORD]], [[LEGACY]]),
                               ([[]], [[LEGACY], []])):
            with self.subTest(tags=tags, releases=releases), self.assertRaisesRegex(ValueError, "Incomplete"):
                check_release_slot_available(TAG, tags, releases)

    def test_malformed_inventory(self):
        for tags, releases in (([[{}]], [[LEGACY]]), ([{}], [[LEGACY]]),
                               ([[]], [[dict(LEGACY, id=True)]]), ([[]], [[LEGACY, LEGACY]])):
            with self.subTest(tags=tags, releases=releases), self.assertRaisesRegex(ValueError, "Malformed"):
                check_release_slot_available(TAG, tags, releases)


class ReservedSlotTest(unittest.TestCase):
    def test_accepts_only_the_reserved_tag_without_a_release(self):
        check_release_slot_available(TAG, [[]], [[LEGACY]])
        verify_reserved_slot(TAG, SHA, [[TAG_RECORD]], [[LEGACY]])

    def test_rejects_missing_duplicate_or_moved_tag(self):
        for tags in ([], [TAG_RECORD, TAG_RECORD],
                     [dict(TAG_RECORD, commit={"sha": OTHER_SHA})]):
            with self.subTest(tags=tags), self.assertRaises(ValueError):
                verify_reserved_slot(TAG, SHA, [tags], [[LEGACY]])

    def test_rejects_competing_draft_or_published_release(self):
        for release in (CREATED, dict(CREATED, draft=False)):
            with self.subTest(release=release), self.assertRaisesRegex(ValueError, "appeared"):
                verify_reserved_slot(TAG, SHA, [[TAG_RECORD]], [[LEGACY, release]])

    def test_rejects_unverified_visibility_and_invalid_sha(self):
        with self.assertRaisesRegex(ValueError, "draft visibility"):
            verify_reserved_slot(TAG, SHA, [[TAG_RECORD]], [[]])
        with self.assertRaisesRegex(ValueError, "Invalid source SHA"):
            verify_reserved_slot(TAG, "main", [[TAG_RECORD]], [[LEGACY]])

    def test_draft_writer_reserves_tag_before_creating_release(self):
        workflow = (Path(__file__).resolve().parents[1] / "workflows" /
                    "signed-release.yml").read_text()
        draft = workflow.split("\n  draft:\n", 1)[1]
        markers = (
            'check_release_slot.sh pre-creation "$tag"',
            'gh api --method POST "repos/$GITHUB_REPOSITORY/git/refs"',
            'check_release_slot.sh tag-reserved "$tag"',
            'gh api --method POST "repos/$GITHUB_REPOSITORY/releases"',
            'check_release_slot.sh post-creation "$tag" "$release_id"',
            'https://uploads.github.com/repos/',
        )
        offsets = [draft.index(marker) for marker in markers]
        self.assertEqual(offsets, sorted(offsets))
        self.assertEqual(draft.count(markers[1]), 1)


class PostCreationTest(unittest.TestCase):
    def verify(self, *, tags=None, releases=None, release_id=CREATED_ID):
        verify_created_release(TAG, SHA, release_id,
                               [[TAG_RECORD]] if tags is None else tags,
                               [[LEGACY, CREATED]] if releases is None else releases)

    def test_accepts_new_tag_and_draft_for_exact_commit(self):
        check_release_slot_available(TAG, [[]], [[LEGACY]])
        self.verify()

    def test_missing_tag_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "exactly one Git tag"):
            self.verify(tags=[[]])

    def test_duplicate_matching_tags_are_rejected(self):
        with self.assertRaisesRegex(ValueError, "exactly one Git tag"):
            self.verify(tags=[[TAG_RECORD, TAG_RECORD]])

    def test_racing_tag_at_another_commit_is_rejected(self):
        check_release_slot_available(TAG, [[]], [[LEGACY]])
        with self.assertRaisesRegex(ValueError, "different source commit"):
            self.verify(tags=[[dict(TAG_RECORD, commit={"sha": OTHER_SHA})]])

    def test_racing_draft_with_same_tag_is_rejected(self):
        check_release_slot_available(TAG, [[]], [[LEGACY]])
        with self.assertRaisesRegex(ValueError, "exactly one release"):
            self.verify(releases=[[LEGACY, CREATED, dict(CREATED, id=14)]])

    def test_creation_response_with_unexpected_release_id_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "creation response"):
            self.verify(release_id=14)

    def test_published_release_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "not a draft prerelease"):
            self.verify(releases=[[LEGACY, dict(CREATED, draft=False)]])

    def test_non_prerelease_draft_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "not a draft prerelease"):
            self.verify(releases=[[LEGACY, dict(CREATED, prerelease=False)]])

    def test_mismatched_release_target_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "target SHA"):
            self.verify(releases=[[LEGACY, dict(CREATED, target_commitish=OTHER_SHA)]])

    def test_partial_draft_with_assets_is_rejected(self):
        partial = dict(CREATED, assets=[{"name": APK}])
        with self.assertRaisesRegex(ValueError, "assets"):
            self.verify(releases=[[LEGACY, partial]])
        with self.assertRaisesRegex(ValueError, "Draft release"):
            check_release_slot_available(TAG, [[]], [[LEGACY, partial]])

    def test_incomplete_release_inventory_is_rejected(self):
        for releases, error in (([], "Incomplete"), ([[LEGACY]], "exactly one release"),
                                ([[CREATED]], "draft visibility"),
                                ([[LEGACY, dict(CREATED, assets=None)]], "assets")):
            with self.subTest(releases=releases), self.assertRaisesRegex(ValueError, error):
                self.verify(releases=releases)


class SignedArtifactTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)
        data = b"synthetic signing artifact"
        self.digest = hashlib.sha256(data).hexdigest()
        (self.directory / APK).write_bytes(data)
        (self.directory / "SHA256SUMS.txt").write_text(f"{self.digest}  {APK}\n")
        (self.directory / "RELEASE_PROVENANCE.txt").write_text(f"{SHA}\n2.7.3\n40\n")

    def test_valid_signed_artifact(self):
        verify_artifacts(self.directory, SHA, "2.7.3", "40", self.digest)

    def test_version_identity_mismatch(self):
        for name, code in (("2.7.2", "40"), ("2.7.3", "39")):
            with self.subTest(name=name, code=code), self.assertRaisesRegex(ValueError, "identity"):
                verify_artifacts(self.directory, SHA, name, code, self.digest)

    def test_source_sha_mismatch(self):
        with self.assertRaisesRegex(ValueError, "source SHA"):
            verify_artifacts(self.directory, "b" * 40, "2.7.3", "40", self.digest)

    def test_checksum_mismatch(self):
        (self.directory / APK).write_bytes(b"different")
        with self.assertRaisesRegex(ValueError, "APK checksum mismatch"):
            verify_artifacts(self.directory, SHA, "2.7.3", "40", self.digest)
        with self.assertRaisesRegex(ValueError, "checksum manifest mismatch"):
            verify_artifacts(self.directory, SHA, "2.7.3", "40", "b" * 64)
