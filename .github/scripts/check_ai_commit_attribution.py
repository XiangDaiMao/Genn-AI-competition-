#!/usr/bin/env python3
"""Verify AI model/time attribution on new Git commits.

Earlier commits are grandfathered. Identity cannot be independently verified.
"""
import os
import re
import subprocess
import sys
from datetime import datetime, timedelta, timezone

POLICY_START = datetime(2026, 11, 11, 7, 39, tzinfo=timezone.utc).timestamp()
BEIJING = timezone(timedelta(hours=8))
SIGNATURE = re.compile(
    r"(?P<model>\S(?:.*\S)?) 于 (?P<year>\d{4}) 年 (?P<month>\d{1,2}) 月 "
    r"(?P<day>\d{1,2}) 日 北京时间 (?P<period>上午|下午) "
    r"(?P<hour>\d{1,2}) 时 (?P<minute>\d{1,2}) 分"
)
SHA = re.compile(r"[a-fA-F0-9]{40}")


def git(*args):
    return subprocess.check_output(["git", *args], text=True, encoding="utf-8").strip()


def valid_sha(value):
    if not SHA.fullmatch(value or ""):
        raise ValueError(f"Invalid Git SHA: {value!r}")
    return value


def to_beijing_timestamp(match):
    hour = int(match["hour"])
    minute = int(match["minute"])
    if not 1 <= hour <= 12 or not 0 <= minute <= 59:
        raise ValueError("Incorrect Beijing clock time")
    if hour == 12:
        hour = 0
    if match["period"] == "下午":
        hour += 12
    return datetime(
        int(match["year"]), int(match["month"]), int(match["day"]),
        hour, minute, tzinfo=BEIJING,
    ).timestamp()


def main():
    event = os.getenv("EVENT_NAME", "")
    if event == "pull_request":
        before, after = os.getenv("PR_BASE_SHA", ""), os.getenv("PR_HEAD_SHA", "")
    elif event == "push":
        before, after = os.getenv("BEFORE_SHA", ""), os.getenv("HEAD_SHA", "")
    elif event == "workflow_dispatch":
        before, after = "", os.getenv("HEAD_SHA", "")
    else:
        raise ValueError(f"Unexpected event type: {event!r}")
    after = valid_sha(after)
    before = before if SHA.fullmatch(before or "") and int(before, 16) else ""
    if before:
        revisions = git("rev-list", "--no-merges", f"{before}..{after}").splitlines()
    elif event == "workflow_dispatch":
        revisions = [after]
    else:
        revisions = git("rev-list", "--no-merges", after).splitlines()

    checked = 0
    legacy = 0
    problems = []
    for sha in revisions:
        committed = int(git("show", "-s", "--format=%ct", sha))
        if committed < POLICY_START:
            legacy += 1
            continue
        checked += 1
        message = git("show", "-s", "--format=%B", sha)
        lines = [line.strip() for line in message.splitlines() if line.strip()]
        match = SIGNATURE.fullmatch(lines[-1]) if lines else None
        if match is None:
            problems.append(f"{sha[:10]}: missing final model-and-Beijing-time attribution line")
            continue
        try:
            signed_at = to_beijing_timestamp(match)
            if abs(committed - signed_at) > 3600:
                problems.append(f"{sha[:10]}: attribution time differs from Git commit time by over 1 hour")
        except ValueError as exc:
            problems.append(f"{sha[:10]}: invalid time: {exc}")

    print(f"AI attribution: validated={checked}, grandfathered={legacy}, failed={len(problems)}")
    for problem in problems:
        print("ERROR:", problem)
    if problems:
        print("Required final line example: DeepSeek 于 2029 年 7 月 13 日 北京时间 上午 7 时 38 分")
        return 1
    if not checked:
        print("No post-policy non-merge commits to validate")
    print("Note: this checks format and time consistency, not whether an AI model name is truthful")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (ValueError, subprocess.CalledProcessError) as exc:
        print("ERROR: Cannot validate commits:", exc, file=sys.stderr)
        sys.exit(2)
