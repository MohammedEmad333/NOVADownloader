"""Run the draft writer against an offline GitHub CLI fixture."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import textwrap
import unittest

from release_assets import APK

REPO = Path(__file__).resolve().parents[2]
SHA = "a" * 40
ASSETS = [APK, "SHA256SUMS.txt", "SIGNING_CERT_SHA256.txt", "RELEASE_PROVENANCE.txt"]

MOCK_GH = """#!/usr/bin/env python3
import hashlib
import json
import os
from pathlib import Path
import sys
from urllib.parse import urlsplit, parse_qs

args = sys.argv[1:]
mode = os.environ["MOCK_RELEASE_MODE"]
sha = os.environ["SOURCE_SHA"]
tag = "v" + os.environ["VERSION"]
legacy = {"id": 12, "tag_name": "v2.7.2", "draft": True}
draft = {"id": 13, "tag_name": tag, "target_commitish": sha,
         "draft": True, "prerelease": True, "assets": []}
created = Path("draft-created")
tag_created = Path("tag-created")
assert args.pop(0) == "api"
if args[0] == "--paginate":
    endpoint = args[-1]
    if "/tags?" in endpoint:
        if tag_created.exists() or mode == "occupied-tag":
            tag_sha = "b" * 40 if tag_created.exists() and mode == "tag-moved" else sha
            print(json.dumps([[{"name": tag, "commit": {"sha": tag_sha}}]]))
        else:
            print("[[]]")
    else:
        assert "/releases?" in endpoint
        releases = [legacy]
        if created.exists() or mode == "occupied-draft":
            releases.append(draft)
        if tag_created.exists() and not created.exists() and mode == "draft-race":
            releases.append(dict(draft, id=14))
        if created.exists() and mode == "competing-draft":
            releases.append(dict(draft, id=14))
        print(json.dumps([releases]))
elif "/git/ref/heads/main" in args[0]:
    print("b" * 40 if tag_created.exists() and mode == "main-advanced" else sha)
else:
    assert args[:2] == ["--method", "POST"], args
    target = args[2]
    if target.endswith("/releases"):
        assert tag_created.exists() and not created.exists()
        assert f"tag_name={tag}" in args and f"target_commitish={sha}" in args
        assert "draft=true" in args and "prerelease=true" in args
        created.touch()
        print(json.dumps(draft))
    elif target.endswith("/git/refs"):
        assert not created.exists() and not tag_created.exists()
        if mode == "tag-race":
            sys.exit("Reference already exists")
        assert f"ref=refs/tags/{tag}" in args and f"sha={sha}" in args
        tag_created.touch()
        print(json.dumps({"ref": f"refs/tags/{tag}", "object": {"type": "commit", "sha": sha}}))
    else:
        assert created.exists() and tag_created.exists()
        url = urlsplit(target)
        assert url.hostname == "uploads.github.com"
        assert url.path == "/repos/fixture/NOVA/releases/13/assets"
        name = parse_qs(url.query)["name"][0]
        file = Path(args[args.index("--input") + 1])
        assert file == Path("signed") / name
        with Path("uploads").open("a") as record:
            print(name, file=record)
        digest = hashlib.sha256(file.read_bytes()).hexdigest()
        if mode == "bad-asset-digest":
            digest = "0" * 64
        print(json.dumps({"name": name, "state": "uploaded", "digest": "sha256:" + digest}))
"""


@unittest.skipUnless(shutil.which("jq") and shutil.which("bash"), "Requires bash and jq")
class DraftWorkflowTest(unittest.TestCase):
    def test_draft_writer_requires_a_new_tag_and_exact_asset_receipts(self):
        workflow = (REPO / ".github/workflows/signed-release.yml").read_text()
        _, step = workflow.split("- name: Verify the signed artifact and create a new draft", 1)
        _, body = step.split("        run: |\n", 1)
        script = textwrap.dedent(body)
        for mode, attempts in (
            ("ok", ASSETS),
            ("occupied-tag", []),
            ("occupied-draft", []),
            ("tag-race", []),
            ("tag-moved", []),
            ("draft-race", []),
            ("main-advanced", []),
            ("competing-draft", []),
            ("bad-asset-digest", [APK]),
        ):
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                self.write_executable(root / "gh", MOCK_GH)
                self.write_executable(root / "git", f"#!/bin/bash\nprintf '%s\\n' '{SHA}'\n")
                shutil.copytree(REPO / ".github/scripts", root / ".github/scripts")
                signed = root / "signed"
                signed.mkdir()
                data = b"synthetic APK"
                digest = hashlib.sha256(data).hexdigest()
                (signed / APK).write_bytes(data)
                (signed / "SHA256SUMS.txt").write_text(f"{digest}  {APK}\n")
                (signed / "SIGNING_CERT_SHA256.txt").write_text("c" * 64 + "\n")
                (signed / "RELEASE_PROVENANCE.txt").write_text(f"{SHA}\n2.7.3\n40\n")
                env = {"PATH": f"{root}{os.pathsep}{os.environ['PATH']}",
                       "GITHUB_REPOSITORY": "fixture/NOVA", "VERSION": "2.7.3",
                       "VERSION_CODE": "40", "SIGNED_SHA256": digest,
                       "GITHUB_SHA": SHA, "SOURCE_SHA": SHA, "MOCK_RELEASE_MODE": mode}
                result = subprocess.run(["bash", "-c", script], cwd=root, env=env,
                                        capture_output=True, text=True, timeout=15)
                self.assertEqual(result.returncode == 0, mode == "ok", result.stderr)
                recorded = root / "uploads"
                self.assertEqual(recorded.read_text().splitlines() if recorded.exists() else [],
                                 attempts, result.stderr)
                tag_expected = mode not in {"occupied-tag", "occupied-draft", "tag-race"}
                draft_expected = mode in {"ok", "competing-draft", "bad-asset-digest"}
                self.assertEqual((root / "tag-created").exists(), tag_expected, result.stderr)
                self.assertEqual((root / "draft-created").exists(), draft_expected, result.stderr)
                if mode == "tag-race":
                    self.assertIn("Reference already exists", result.stderr)
                if mode == "tag-moved":
                    self.assertIn("different source commit", result.stderr)
                if mode == "draft-race":
                    self.assertIn("appeared after tag reservation", result.stderr)
                if mode == "main-advanced":
                    self.assertIn("no longer the current main commit", result.stderr)
                if mode == "competing-draft":
                    self.assertIn("exactly one release", result.stderr)

    @staticmethod
    def write_executable(path, source):
        path.write_text(source)
        path.chmod(0o700)
