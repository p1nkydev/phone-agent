#!/usr/bin/env python3
"""Fail PR CI if GitHub could auto-close a roadmap issue on merge.

Read event data from a file (never interpolate PR text into a shell command).
Also inspect commit messages, since a commit can close an issue independently
of the pull request body. No issue state is changed by this script.
"""
import json
import re
import subprocess
import sys
from pathlib import Path

# GitHub's closing keyword syntax accepts optional ":" and local, qualified,
# and full issue URL references. Restrict this policy to this roadmap.
CLOSING_REFERENCE = re.compile(
    r"\b(?:close[sd]?|fix(?:es|ed)?|resolve[sd]?)(?:\s*:\s*|\s+)"
    r"(?:(?:p1nkydev/phone-agent)?#|https://github\.com/p1nkydev/phone-agent/issues/)"
    r"(?:29|3[0-9]|4[0-9]|50)(?!\d)",
    re.IGNORECASE,
)
SHA = re.compile(r"[0-9a-f]{40}")


def would_close(text: str) -> bool:
    return CLOSING_REFERENCE.search(text) is not None


def self_test() -> None:
    for sample in (
        "Closes #29",
        "fixes: #30",
        "Fixes:#31",
        "RESOLVED p1nkydev/phone-agent#50",
        "Close https://github.com/p1nkydev/phone-agent/issues/45",
        "Summary\n\nFixed #39",
    ):
        assert would_close(sample), sample
    for sample in (
        "Refs #29, #30",
        "Fix typo with #30",
        "Fixes #51",
        "Resolves p1nkydev/elsewhere#32",
        "Fixed #300",
        "No linked issue",
    ):
        assert not would_close(sample), sample


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: check-roadmap-references.py EVENT_JSON | --self-test")
        return 2
    if sys.argv[1] == "--self-test":
        self_test()
        print("Roadmap reference policy self-test passed")
        return 0
    event = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
    pr = event["pull_request"]
    base, head = pr["base"]["sha"], pr["head"]["sha"]
    if not SHA.fullmatch(base) or not SHA.fullmatch(head):
        print("::error::Unexpected PR commit SHA")
        return 1
    commits = subprocess.check_output(
        ["git", "log", "--format=%B", f"{base}..{head}"], text=True
    )
    if any(would_close(text or "") for text in (pr["title"], pr["body"], commits)):
        print("::error::Use Refs for roadmap issues #29–#50; owner acceptance must be explicit.")
        return 1
    print("No auto-closing reference to a roadmap issue")
    return 0


if __name__ == "__main__":
    sys.exit(main())
