#!/usr/bin/env python3
"""Create the GateMarshal demo stories (demo/stories.json) in Jira Cloud (T09).

Needs three empty Jira projects with the keys PAY, CHK and REF, and these variables
(the same ones the backend reads from .env):

    JIRA_BASE_URL   https://<site>.atlassian.net
    JIRA_EMAIL      your Atlassian login email
    JIRA_API_TOKEN  an API token from id.atlassian.com > Security > API tokens

Usage (from the gatemarshal folder):
    python scripts/seed_jira.py --dry-run   # check settings and projects, create nothing
    python scripts/seed_jira.py             # create issues, comments, links and sprints

Statuses: stories of sprints 1-7 are moved to Done, sprint 8 (the live demo) stays To Do, and
epics with live children are In Progress.

Epics: a child in the same project gets the epic as its parent. Jira does not allow parents in
another project, so a child in another project gets a 'Relates' link to the epic instead. Every
epic and child also gets the label epic-<EPIC KEY>, which is how GateMarshal finds siblings.

Sprints: on each project's board (Scrum, or a team-managed board with sprints turned on) it creates Sprint 1-8, two weeks each, dated so that sprint 8
starts on 4 Jan 2027 (change with --sprint8-start YYYY-MM-DD). Sprints 1-7 are closed and
sprint 8 is started. Use --no-sprints to skip this and keep only the sprint-N labels.

Issues are created in file order, so in empty projects they get the keys in the file
(PAY-1, PAY-2, ...). The script stops if a project already has issues, because the keys
would not match the demo branches, PR titles and sample results.
"""

import argparse
import base64
import datetime
import json
import os
import pathlib
import sys
import urllib.error
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
STORIES = ROOT / "demo" / "stories.json"


def load_env_file():
    """Read KEY=VALUE lines from .env next to the repo root, without overriding real variables."""
    env = ROOT / ".env"
    if not env.exists():
        return
    for line in env.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        os.environ.setdefault(key.strip(), value.strip().strip('"').strip("'"))


class Jira:
    def __init__(self, base_url, email, token):
        self.base = base_url.rstrip("/")
        auth = base64.b64encode(f"{email}:{token}".encode()).decode()
        self.headers = {"Authorization": f"Basic {auth}", "Accept": "application/json",
                        "Content-Type": "application/json"}

    def call(self, method, path, body=None):
        data = None if body is None else json.dumps(body).encode()
        req = urllib.request.Request(self.base + path, data=data, method=method, headers=self.headers)
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                text = resp.read().decode()
                return json.loads(text) if text else {}
        except urllib.error.HTTPError as e:
            detail = e.read().decode(errors="replace")[:500]
            raise SystemExit(f"Jira {method} {path} failed: HTTP {e.code} {detail}")
        except urllib.error.URLError as e:
            raise SystemExit(f"Cannot reach {self.base}: {e.reason}")


def adf(lines):
    """Jira's document format: plain lines become paragraphs, '- ' lines become one bullet list."""
    content, bullets = [], []

    def flush():
        if bullets:
            content.append({"type": "bulletList", "content": [
                {"type": "listItem", "content": [{"type": "paragraph", "content": [{"type": "text", "text": b}]}]}
                for b in bullets]})
            bullets.clear()

    for line in lines:
        if line.startswith("- "):
            bullets.append(line[2:])
        else:
            flush()
            content.append({"type": "paragraph", "content": [{"type": "text", "text": line}]})
    flush()
    return {"type": "doc", "version": 1, "content": content}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--dry-run", action="store_true", help="check settings and projects, create nothing")
    parser.add_argument("--no-sprints", action="store_true", help="skip board sprints; keep only sprint-N labels")
    parser.add_argument("--sprints-only", action="store_true",
                        help="the issues already exist: only create Sprint 1-8 on each board and move the issues in")
    parser.add_argument("--sprint8-start", help="start date of sprint 8 (the live demo), YYYY-MM-DD")
    args = parser.parse_args()

    load_env_file()
    missing = [v for v in ("JIRA_BASE_URL", "JIRA_EMAIL", "JIRA_API_TOKEN") if not os.environ.get(v)]
    if missing:
        raise SystemExit("Set " + ", ".join(missing) + " (in .env or the environment) first.")
    jira = Jira(os.environ["JIRA_BASE_URL"], os.environ["JIRA_EMAIL"], os.environ["JIRA_API_TOKEN"])
    data = json.loads(STORIES.read_text(encoding="utf-8"))
    sprint8 = datetime.date.fromisoformat(args.sprint8_start or data.get("sprints", {}).get("sprint8_start", "2027-01-04"))

    me = jira.call("GET", "/rest/api/3/myself")
    print(f"Signed in to {jira.base} as {me.get('displayName')}")

    issue_types = {}
    for key in data["projects"]:
        project = jira.call("GET", f"/rest/api/3/project/{key}")
        issue_types[key] = {t["name"]: t["id"] for t in project.get("issueTypes", [])}
        if args.sprints_only:
            check_existing_issues(jira, key, data)
            board = find_board(jira, key)
            print(f"Project {key} ({project.get('name')}): issues OK; board: {describe_board(jira, key, board)}")
            continue
        found = jira.call("POST", "/rest/api/3/search/jql",
                          {"jql": f"project = {key}", "maxResults": 1, "fields": ["key"]})
        if found.get("issues"):
            raise SystemExit(f"Project {key} already has issues (e.g. {found['issues'][0]['key']}). "
                             "Use empty projects so the keys match the demo.")
        needed = {i["type"] for i in data["issues"] if i["key"].startswith(key + "-")}
        absent = needed - issue_types[key].keys()
        if absent:
            raise SystemExit(f"Project {key} has no issue type {sorted(absent)}; it has {sorted(issue_types[key])}.")
        print(f"Project {key} ({project.get('name')}): empty, issue types OK")
        if not args.no_sprints:
            board = find_board(jira, key)
            print(f"  board: {describe_board(jira, key, board)}")

    if args.sprints_only:
        if args.dry_run:
            print(f"Dry run: would create Sprint 1-8 per board, with sprint 8 starting {sprint8}. Nothing was changed.")
            return
        for key in data["projects"]:
            create_sprints(jira, key, data, sprint8)
        print(f"Done: sprints created. Open {jira.base}/browse/PAY-1")
        return

    if args.dry_run:
        print(f"Dry run: would create {len(data['issues'])} issues"
              + ("" if args.no_sprints else f" and Sprint 1-8 per board, with sprint 8 starting {sprint8}")
              + ". Nothing was changed.")
        return

    for issue in data["issues"]:
        project = issue["key"].split("-")[0]
        fields = {
            "project": {"key": project},
            "issuetype": {"id": issue_types[project][issue["type"]]},
            "summary": issue["summary"],
            "description": adf(issue["description"]),
            "labels": labels(issue),
        }
        epic = issue.get("epic")
        if epic and epic.split("-")[0] == project:
            fields["parent"] = {"key": epic}
        created = jira.call("POST", "/rest/api/3/issue", {"fields": fields})
        if created["key"] != issue["key"]:
            raise SystemExit(f"Created {created['key']} but expected {issue['key']}; stop and check the project.")
        if issue.get("plan"):
            jira.call("POST", f"/rest/api/3/issue/{created['key']}/comment", {"body": adf([issue["plan"]])})
        print(f"  {created['key']}  {issue['summary']}")

    done = set()
    for issue in data["issues"]:
        epic = issue.get("epic")
        if epic and epic.split("-")[0] != issue["key"].split("-")[0]:
            issue.setdefault("links", []).append({"type": "Relates", "to": epic})
        for link in issue.get("links", []):
            pair = frozenset((issue["key"], link["to"]))
            if pair in done:
                continue
            jira.call("POST", "/rest/api/3/issueLink", {"type": {"name": link["type"]},
                      "inwardIssue": {"key": issue["key"]}, "outwardIssue": {"key": link["to"]}})
            done.add(pair)
            print(f"  linked {issue['key']} {link['type'].lower()} {link['to']}")

    for issue in data["issues"]:
        if issue.get("status") in ("Done", "In Progress"):
            move_to(jira, issue["key"], "done" if issue["status"] == "Done" else "indeterminate")
    print("  statuses set: sprints 1-7 Done, sprint 8 To Do, epics with live children In Progress")

    if not args.no_sprints:
        for key in data["projects"]:
            create_sprints(jira, key, data, sprint8)

    print(f"Done: {len(data['issues'])} issues. Open {jira.base}/browse/PAY-1")


def project_boards(jira, project_key):
    return jira.call("GET", f"/rest/agile/1.0/board?projectKeyOrId={project_key}").get("values", [])


def find_board(jira, project_key):
    """The project's board that can hold sprints. Team-managed Scrum projects report their board as 'simple'."""
    for board in project_boards(jira, project_key):
        if board.get("type") in ("scrum", "simple") and supports_sprints(jira, board):
            return board
    return None


def supports_sprints(jira, board):
    try:
        jira.call("GET", f"/rest/agile/1.0/board/{board['id']}/sprint?maxResults=1")
        return True
    except SystemExit:
        return False


def describe_board(jira, project_key, board):
    if board:
        return f"{board['name']} ({board.get('type')})"
    others = [f"{b['name']} ({b.get('type')})" for b in project_boards(jira, project_key)]
    if others:
        return ("no board with sprints, only " + ", ".join(others)
                + ". Turn on sprints in the project (Project settings > Features > Sprints) or use a Scrum project")
    return "none found (sprints will be skipped for " + project_key + ")"


def check_existing_issues(jira, project_key, data):
    """With --sprints-only: the project must hold exactly the demo issues, with the demo keys."""
    expected = {i["key"] for i in data["issues"] if i["key"].startswith(project_key + "-")}
    found = jira.call("POST", "/rest/api/3/search/jql",
                      {"jql": f"project = {project_key}", "maxResults": 100, "fields": ["key"]}).get("issues", [])
    keys = {i["key"] for i in found}
    if keys != expected:
        missing, extra = sorted(expected - keys), sorted(keys - expected)
        raise SystemExit(f"Project {project_key} does not hold the demo issues (missing {missing}, extra {extra}).")


def labels(issue):
    result = [f"sprint-{issue['sprint']}", issue["service"]]
    if issue["type"] == "Epic":
        result.append(f"epic-{issue['key']}")
    elif issue.get("epic"):
        result.append(f"epic-{issue['epic']}")
    return result


def move_to(jira, issue_key, category):
    """Move an issue to the first status in the category: 'done' or 'indeterminate' (in progress)."""
    transitions = jira.call("GET", f"/rest/api/3/issue/{issue_key}/transitions").get("transitions", [])
    match = [t for t in transitions if t.get("to", {}).get("statusCategory", {}).get("key") == category]
    if not match:
        print(f"  warning: no transition to '{category}' for {issue_key}; move it by hand")
        return
    jira.call("POST", f"/rest/api/3/issue/{issue_key}/transitions", {"transition": {"id": match[0]["id"]}})


def create_sprints(jira, project_key, data, sprint8_start):
    """Sprint 1-8 on the project's board: sprints before the active one are closed, the active one is started."""
    board = find_board(jira, project_key)
    if not board:
        print(f"  {project_key}: no scrum board, sprints skipped (labels still show the sprint)")
        return
    existing = [sp["name"] for sp in jira.call("GET", f"/rest/agile/1.0/board/{board['id']}/sprint?maxResults=50").get("values", [])]
    if any(name in {f"Sprint {n}" for n in range(2, 9)} for name in existing):
        print(f"  {project_key}: board already has demo sprints ({', '.join(existing)}); skipped")
        return
    plan = data.get("sprints", {})
    count, length = plan.get("count", 8), plan.get("length_days", 14)
    installed, active = plan.get("gatemarshal_installed", 6), plan.get("active", 8)

    # A new Scrum project comes with an empty planned sprint; remove empty planned sprints first.
    for sprint in jira.call("GET", f"/rest/agile/1.0/board/{board['id']}/sprint?state=future").get("values", []):
        if not jira.call("GET", f"/rest/agile/1.0/sprint/{sprint['id']}/issue?maxResults=1").get("issues"):
            jira.call("DELETE", f"/rest/agile/1.0/sprint/{sprint['id']}")

    sprint_ids = {}
    for n in range(1, count + 1):
        start = sprint8_start + datetime.timedelta(days=(n - count) * length)
        end = start + datetime.timedelta(days=length - 1)
        goal = ("Before GateMarshal" if n < installed else
                "GateMarshal joins: ledger baseline taken" if n == installed else
                "Live demo" if n == active else "With GateMarshal")
        sprint = jira.call("POST", "/rest/agile/1.0/sprint", {
            "name": f"Sprint {n}", "originBoardId": board["id"], "goal": goal,
            "startDate": f"{start.isoformat()}T09:00:00.000+05:30", "endDate": f"{end.isoformat()}T18:00:00.000+05:30"})
        sprint_ids[n] = sprint["id"]
        keys = [i["key"] for i in data["issues"]
                if i["key"].startswith(project_key + "-") and i["sprint"] == n and i["type"] != "Epic"]
        if keys:
            jira.call("POST", f"/rest/agile/1.0/sprint/{sprint['id']}/issue", {"issues": keys})

    # Only one sprint can be active at a time: start and close the earlier ones in order, then start the active one.
    for n in range(1, active):
        jira.call("POST", f"/rest/agile/1.0/sprint/{sprint_ids[n]}", {"state": "active"})
        jira.call("POST", f"/rest/agile/1.0/sprint/{sprint_ids[n]}", {"state": "closed"})
    jira.call("POST", f"/rest/agile/1.0/sprint/{sprint_ids[active]}", {"state": "active"})
    planned = f", Sprint {active + 1}-{count} planned" if active < count else ""
    print(f"  {project_key}: Sprint 1-{active - 1} closed, Sprint {active} active{planned} (board '{board['name']}')")


if __name__ == "__main__":
    sys.exit(main())
