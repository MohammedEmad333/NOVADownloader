import hashlib
from pathlib import Path
import tempfile
import unittest

from release_assets import APK, check_inventory, verify_artifacts

LEGACY = {"id": 12, "tag_name": "v2.7.2", "draft": True}
SHA = "a" * 40


class ReleaseInventoryTest(unittest.TestCase):
    def test_unused_version(self):
        check_inventory("v2.7.3", [[{"name": "v2.3.0"}]], [[LEGACY]])

    def test_existing_tag_on_later_page(self):
        with self.assertRaisesRegex(ValueError, "Git tag"):
            check_inventory("v2.7.3", [[], [{"name": "v2.7.3"}]], [[LEGACY]])

    def test_existing_draft(self):
        with self.assertRaisesRegex(ValueError, "Draft release"):
            check_inventory("v2.7.3", [[]], [[LEGACY], [
                {"id": 13, "tag_name": "v2.7.3", "draft": True}]])

    def test_existing_published_release(self):
        with self.assertRaisesRegex(ValueError, "Published release"):
            check_inventory("v2.7.3", [[]], [[LEGACY, {
                "id": 13, "tag_name": "v2.7.3", "draft": False}]])

    def test_unknown_visibility_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "draft visibility"):
            check_inventory("v2.7.3", [[]], [[]])

    def test_post_create_rejects_racing_draft(self):
        created = {"id": 13, "tag_name": "v2.7.3", "draft": True}
        check_inventory("v2.7.3", [[]], [[LEGACY, created]], 13)
        with self.assertRaisesRegex(ValueError, "Draft release"):
            check_inventory("v2.7.3", [[]], [[LEGACY, created, dict(created, id=14)]], 13)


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
