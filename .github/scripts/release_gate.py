"""Validate release provenance before building or disclosing signing secrets."""
import json
import os
import re
import sys

REPOSITORY_ID = 1304466747
BUILD_WORKFLOW_ID = 315470918


def eligible(context, runs):
    sha = context.get("sha", "")
    return (
        context.get("event") == "workflow_dispatch"
        and context.get("ref") == "refs/heads/main"
        and context.get("repository_id") == str(REPOSITORY_ID)
        and re.fullmatch(r"[0-9a-f]{40}", sha) is not None
        and any(
            run.get("event") == "push"
            and run.get("head_branch") == "main"
            and run.get("status") == "completed"
            and run.get("conclusion") == "success"
            and run.get("workflow_id") == BUILD_WORKFLOW_ID
            and run.get("head_sha") == sha
            and (run.get("repository") or {}).get("id") == REPOSITORY_ID
            and (run.get("head_repository") or {}).get("id") == REPOSITORY_ID
            for run in runs
        )
    )


if __name__ == "__main__":
    context = {
        key: os.environ.get("GITHUB_" + key.upper(), "")
        for key in ("ref", "repository_id", "sha")
    }
    context["event"] = os.environ.get("GITHUB_EVENT_NAME")
    if not eligible(context, json.load(sys.stdin)):
        sys.exit("Signing requires a successful Build APK push run for the selected main commit.")
