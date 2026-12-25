#!/usr/bin/env python3
"""Create the GateMarshal demo stories (demo/stories.json) in Jira Cloud (T09).

Needs three empty Jira projects with the keys PAY, CHK and REF, and these variables
(the same ones the backend reads from .env):

    JIRA_BASE_URL   https://<site>.atlassian.net
    JIRA_EMAIL      your Atlassian login email
    JIRA_API_TOKEN  an API token from id.atlassian.com > Security > API tokens

Usage (from the gatemarshal folder):
    python scripts/seed_jira.py --dry-run   # check settings and projects, create nothing
    python scripts/seed_jira.py             # create the issues, comments and links

Issues are created in file order, so in empty projects they get the keys in the file
(PAY-1, PAY-2, ...). The script stops if a project already has issues, because the keys
would not match the demo branches, PR titles and sample results.
"""

import argparse
import base64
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
    args = parser.parse_args()

    load_env_file()
    missing = [v for v in ("JIRA_BASE_URL", "JIRA_EMAIL", "JIRA_API_TOKEN") if not os.environ.get(v)]
    if missing:
        raise SystemExit("Set " + ", ".join(missing) + " (in .env or the environment) first.")
    jira = Jira(os.environ["JIRA_BASE_URL"], os.environ["JIRA_EMAIL"], os.environ["JIRA_API_TOKEN"])
    data = json.loads(STORIES.read_text(encoding="utf-8"))

    me = jira.call("GET", "/rest/api/3/myself")
    print(f"Signed in to {jira.base} as {me.get('displayName')}")

    issue_types = {}
    for key in data["projects"]:
        project = jira.call("GET", f"/rest/api/3/project/{key}")
        issue_types[key] = {t["name"]: t["id"] for t in project.get("issueTypes", [])}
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

    if args.dry_run:
        print(f"Dry run: would create {len(data['issues'])} issues. Nothing was changed.")
        return

    for issue in data["issues"]:
        project = issue["key"].split("-")[0]
        fields = {
            "project": {"key": project},
            "issuetype": {"id": issue_types[project][issue["type"]]},
            "summary": issue["summary"],
            "description": adf(issue["description"]),
            "labels": [f"sprint-{issue['sprint']}", issue["service"]],
        }
        if issue.get("parent"):
            fields["parent"] = {"key": issue["parent"]}
        created = jira.call("POST", "/rest/api/3/issue", {"fields": fields})
        if created["key"] != issue["key"]:
            raise SystemExit(f"Created {created['key']} but expected {issue['key']}; stop and check the project.")
        if issue.get("plan"):
            jira.call("POST", f"/rest/api/3/issue/{created['key']}/comment", {"body": adf([issue["plan"]])})
        print(f"  {created['key']}  {issue['summary']}")

    done = set()
    for issue in data["issues"]:
        for link in issue.get("links", []):
            pair = frozenset((issue["key"], link["to"]))
            if pair in done:
                continue
            jira.call("POST", "/rest/api/3/issueLink", {"type": {"name": link["type"]},
                      "inwardIssue": {"key": issue["key"]}, "outwardIssue": {"key": link["to"]}})
            done.add(pair)
            print(f"  linked {issue['key']} {link['type'].lower()} {link['to']}")

    print(f"Done: {len(data['issues'])} issues. Open {jira.base}/browse/PAY-1")


if __name__ == "__main__":
    sys.exit(main())
