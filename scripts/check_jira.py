#!/usr/bin/env python3
"""Check that Jira holds the demo storyline exactly as demo/stories.json describes it. Reads only.

For every issue it checks the key, type, summary, status, epic (parent or link), the sprint-N and
epic-<KEY> labels, and, when the board has sprints, which sprint the issue is in and that sprint's
state. Uses JIRA_BASE_URL, JIRA_EMAIL and JIRA_API_TOKEN from .env, like seed_jira.py.

    python scripts/check_jira.py
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))
from seed_jira import STORIES, Jira, find_board, labels, load_env_file  # noqa: E402

STATUS_CATEGORY = {"Done": "done", "In Progress": "indeterminate", "To Do": "new"}


def main():
    load_env_file()
    missing = [v for v in ("JIRA_BASE_URL", "JIRA_EMAIL", "JIRA_API_TOKEN") if not os.environ.get(v)]
    if missing:
        raise SystemExit("Set " + ", ".join(missing) + " (in .env or the environment) first.")
    jira = Jira(os.environ["JIRA_BASE_URL"], os.environ["JIRA_EMAIL"], os.environ["JIRA_API_TOKEN"])
    data = json.loads(STORIES.read_text(encoding="utf-8"))
    print(f"Signed in to {jira.base} as {jira.call('GET', '/rest/api/3/myself').get('displayName')}")

    problems = []
    for key in data["projects"]:
        expected = [i for i in data["issues"] if i["key"].startswith(key + "-")]
        found = jira.call("POST", "/rest/api/3/search/jql", {
            "jql": f"project = {key} ORDER BY key", "maxResults": 100,
            "fields": ["summary", "issuetype", "status", "parent", "labels", "issuelinks", "sprint", "customfield_10020"],
        }).get("issues", [])
        by_key = {i["key"]: i["fields"] for i in found}
        extra = sorted(set(by_key) - {i["key"] for i in expected})
        if extra:
            problems.append(f"{key}: issues not in the storyline: {', '.join(extra)}")

        board = find_board(jira, key)
        sprint_state = {}
        if board:
            for sp in jira.call("GET", f"/rest/agile/1.0/board/{board['id']}/sprint?maxResults=50").get("values", []):
                sprint_state[sp["name"]] = sp["state"]
        ok = 0
        for issue in expected:
            k, f = issue["key"], by_key.get(issue["key"])
            if f is None:
                problems.append(f"{k}: missing")
                continue
            issue_problems = []
            if f["summary"] != issue["summary"]:
                issue_problems.append(f"summary is '{f['summary']}'")
            if f["issuetype"]["name"] != issue["type"]:
                issue_problems.append(f"type is {f['issuetype']['name']}, expected {issue['type']}")
            want = STATUS_CATEGORY.get(issue.get("status", "To Do"), "new")
            if f["status"]["statusCategory"]["key"] != want:
                issue_problems.append(f"status is {f['status']['name']}, expected {issue.get('status', 'To Do')}")
            missing_labels = set(labels(issue)) - set(f.get("labels", []))
            if missing_labels:
                issue_problems.append(f"labels missing {sorted(missing_labels)}")
            epic = issue.get("epic")
            if epic:
                parent = (f.get("parent") or {}).get("key")
                linked = {(l.get("inwardIssue") or l.get("outwardIssue") or {}).get("key") for l in f.get("issuelinks", [])}
                if parent != epic and epic not in linked:
                    issue_problems.append(f"not under epic {epic} (no parent, no link)")
            if board and issue["type"] != "Epic":
                sprints = f.get("customfield_10020") or f.get("sprint") or []
                if isinstance(sprints, dict):
                    sprints = [sprints]
                names = [s.get("name") for s in sprints if isinstance(s, dict)]
                if f"Sprint {issue['sprint']}" not in names:
                    issue_problems.append(f"in sprint {names or 'none'}, expected Sprint {issue['sprint']}")
            if issue_problems:
                problems.append(f"{k}: " + "; ".join(issue_problems))
            else:
                ok += 1
        print(f"{key}: {ok}/{len(expected)} issues match", end="")
        if board:
            states = ", ".join(f"{n} {sprint_state[n]}" for n in sorted(sprint_state, key=lambda s: (len(s), s)))
            print(f"; board '{board['name']}': {states or 'no sprints'}")
        else:
            print("; no board with sprints")
        if board:
            plan = data.get("sprints", {})
            for n in range(1, plan.get("count", 8) + 1):
                want = "active" if n == plan.get("active", 8) else "closed" if n < plan.get("active", 8) else "future"
                got = sprint_state.get(f"Sprint {n}")
                if got != want:
                    problems.append(f"{key}: Sprint {n} is {got or 'missing'}, expected {want}")

    print()
    if problems:
        print(f"{len(problems)} problem(s):")
        for p in problems:
            print("  - " + p)
        sys.exit(1)
    print("Everything matches the storyline.")


if __name__ == "__main__":
    main()
