import unittest

from release_gate import BUILD_WORKFLOW_ID, REPOSITORY_ID, eligible


class ReleaseGateTest(unittest.TestCase):
    def setUp(self):
        self.context = dict(event="workflow_dispatch", ref="refs/heads/main",
                            repository_id=str(REPOSITORY_ID), sha="a" * 40)
        self.run_payload = dict(event="push", head_branch="main", status="completed",
                                conclusion="success", workflow_id=BUILD_WORKFLOW_ID,
                                head_sha="a" * 40, repository={"id": REPOSITORY_ID},
                                head_repository={"id": REPOSITORY_ID})

    def test_accepts_manual_main_with_matching_push(self):
        self.assertTrue(eligible(self.context, [self.run_payload]))

    def test_rejects_invalid_dispatch_context(self):
        for change in (dict(event="pull_request"), dict(event="workflow_run"),
                       dict(event="pull_request_target"), dict(ref="refs/heads/topic"),
                       dict(ref="refs/tags/main"), dict(repository_id="1"),
                       dict(sha="not-a-sha")):
            with self.subTest(change=change):
                self.assertFalse(eligible(self.context | change, [self.run_payload]))

    def test_rejects_untrusted_or_unsuccessful_build(self):
        self.assertFalse(eligible(self.context, []))
        for change in (dict(event="pull_request"), dict(event="workflow_dispatch"),
                       dict(head_branch="topic"), dict(status="in_progress"),
                       dict(conclusion="failure"), dict(workflow_id=1),
                       dict(head_sha="b" * 40), dict(repository={"id": 1}),
                       dict(head_repository={"id": 1}), dict(head_repository=None)):
            with self.subTest(change=change):
                self.assertFalse(eligible(self.context, [self.run_payload | change]))
