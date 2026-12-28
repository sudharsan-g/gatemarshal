#!/usr/bin/env python3
"""Seeds the GateMarshal ledger repo from demo/ledger_seed.json (T34).

Finds each rule's code by its 'find' text on the service's main branch, so line numbers always
match the code, and writes ledger.json plus the services/, stories/ and rules/ nodes.

  python3 scripts/seed_ledger.py --services-dir /path/with/service/clones --ledger-dir /path/to/gatemarshal-ledger

Each service clone must be on main and up to date. Run again after the services change: the
output is rebuilt from scratch each time and is deterministic, so an unchanged seed is no diff.
"""
import argparse
import datetime
import json
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OWNER = "sudharsan-g"


def git(repo, *args):
    return subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True, text=True).stdout.strip()


def sprint_start(sprints, number):
    first = datetime.date.fromisoformat(sprints["sprint8_start"]) - datetime.timedelta(days=sprints["length_days"] * 7)
    return first + datetime.timedelta(days=sprints["length_days"] * (number - 1))


def locate(repo, rule):
    code = rule["code"]
    path = repo / code["file"]
    if not path.exists():
        sys.exit(f"{rule['key']}: {code['file']} is not in {repo.name}")
    lines = path.read_text(encoding="utf-8").splitlines()
    hits = [i for i, line in enumerate(lines, 1) if code["find"] in line]
    if len(hits) != 1:
        sys.exit(f"{rule['key']}: '{code['find']}' found {len(hits)} times in {code['file']}, expected once")
    start = hits[0]
    end = start + code.get("lines", 1) - 1
    return {"file": code["file"], "start_line": start, "end_line": end,
            "snippet": "\n".join(lines[start - 1:end])}


def merged_prs(repo):
    """Story key -> PR number, from the 'Merge KEY: title (#N)' commits on main."""
    prs = {}
    for subject in git(repo, "log", "--merges", "--format=%s", "main").splitlines():
        m = re.match(r"Merge ([A-Z]+-\d+): .* \(#(\d+)\)$", subject)
        if m:
            prs.setdefault(m.group(1), int(m.group(2)))
    return prs


def text(value):
    return "\n".join(value) if isinstance(value, list) else (value or "")


def seeded_check(issue, rules):
    """What GateMarshal found on a sprint 6-7 PR, from the storyline's expected result and resolution:
    the verdict and the drifts, fixed or accepted, in the fields a recorded merge writes."""
    expected, resolution = issue.get("expected", ""), issue.get("resolution") or ""
    check = {"verdict": "no_drift", "fixed_drifts": [], "accepted_drifts": [], "open_drifts": []}
    m = re.match(r"❌ (Drift|Needs clarification)(?: \(([^)]+)\))?: (.+)", expected)
    if not m:
        return check
    if m.group(1) == "Needs clarification":
        check["verdict"] = "needs_clarification"
        return check
    check["verdict"] = "drift"
    title = m.group(3)[0].upper() + m.group(3)[1:]
    kind = {"missing": "missing", "extra": "extra", "sibling conflict": "conflict"}.get(m.group(2) or "", "changed")
    accepted = next((r for r in rules if r.get("accepted_drift", {}).get("story_key") == issue["key"]), None)
    if accepted:
        d = accepted["accepted_drift"]
        check["accepted_drifts"].append({"title": title, "type": kind, "rule_key": accepted["key"], "by": d["by"],
                                         "reason": d["reason"], "at": None, "commit": None})
    elif resolution.startswith("Fixed"):
        check["fixed_drifts"].append(title)
    else:
        check["open_drifts"].append(title)
    return check


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--services-dir", required=True, type=Path)
    parser.add_argument("--ledger-dir", required=True, type=Path)
    parser.add_argument("--seed", default=ROOT / "demo" / "ledger_seed.json", type=Path)
    parser.add_argument("--stories", default=ROOT / "demo" / "stories.json", type=Path)
    args = parser.parse_args()

    seed = json.loads(args.seed.read_text(encoding="utf-8"))
    demo = json.loads(args.stories.read_text(encoding="utf-8"))
    sprints = demo["sprints"]
    issues = {i["key"]: i for i in demo["issues"]}
    baseline_sprint = seed["baseline"]["sprint"]

    heads, prs = {}, {}
    for service in seed["services"]:
        repo = args.services_dir / service
        if git(repo, "rev-parse", "--abbrev-ref", "HEAD") != "main":
            sys.exit(f"{service} is not on main")
        heads[service] = git(repo, "rev-parse", "main")
        prs[service] = merged_prs(repo)

    def pr_url(story_key):
        service = issues[story_key]["service"]
        number = prs.get(service, {}).get(story_key)
        return (f"https://github.com/{OWNER}/{service}/pull/{number}", number) if number else (None, None)

    def story_node(key):
        sprint = issues[key]["sprint"]
        return f"stories/{sprint_start(sprints, sprint).year}/sprint-{sprint:02d}/{key}"

    # Rules
    rules = []
    for rule in seed["rules"]:
        service = rule["service"]
        where = locate(args.services_dir / service, rule)
        sha = heads[service]
        url = f"https://github.com/{OWNER}/{service}/blob/{sha}/{where['file']}#L{where['start_line']}" + (
            f"-L{where['end_line']}" if where["end_line"] > where["start_line"] else "")
        timeline = [dict(h, status="superseded") for h in rule.get("history", [])]
        timeline.append({"story_key": rule["story_key"], "statement": rule["statement"], "status": "current"})
        rules.append({
            "key": rule["key"], "statement": rule["statement"], "service": service,
            "services": rule.get("services", [service]), "story_key": rule["story_key"], "status": "current",
            "source": "baseline" if issues[rule["story_key"]]["sprint"] < baseline_sprint else "merged_pr",
            "code_ref": {"file": where["file"], "start_line": where["start_line"], "end_line": where["end_line"],
                         "commit": sha, "url": url},
            "timeline": timeline,
            **({"accepted_drift": rule["accepted_drift"]} if "accepted_drift" in rule else {}),
            "_snippet": where["snippet"],
        })

    # Stories: every merged story of sprints 1..baseline-1 and baseline..7 that a rule mentions or that has a PR
    story_keys = sorted({t["story_key"] for r in rules for t in r["timeline"]}
                        | {k for s in prs.values() for k in s if issues.get(k, {}).get("sprint", 99) <= 7},
                        key=lambda k: (issues[k]["sprint"], k.split("-")[0], int(k.split("-")[1])))
    stories = []
    for key in story_keys:
        issue = issues[key]
        url, number = pr_url(key)
        stories.append({
            "key": key, "summary": issue["summary"], "service": issue["service"], "sprint": issue["sprint"],
            "epic": issue.get("epic"), "status": issue["status"], "resolution": issue.get("resolution"),
            "checked_by_gatemarshal": issue["sprint"] >= baseline_sprint,
            "pull_request": {"number": number, "url": url} if number else None,
            "rules": [r["key"] for r in rules if any(t["story_key"] == key for t in r["timeline"])],
            "node": story_node(key) + ".md",
            **(seeded_check(issue, rules) if issue["sprint"] >= baseline_sprint else {}),
        })

    services = []
    for name, info in seed["services"].items():
        services.append({"name": name, **info, "head": heads[name],
                         "rules": [r["key"] for r in rules if name in r["services"]],
                         "stories": [s["key"] for s in stories if s["service"] == name],
                         "node": f"services/{name}.md"})

    # Write
    out = args.ledger_dir
    for folder in ("services", "stories", "rules"):
        shutil.rmtree(out / folder, ignore_errors=True)
        (out / folder).mkdir(parents=True)
        (out / folder / ".gitkeep").touch()

    for r in rules:
        body = [f"# {r['key']}", "", f"**Current rule** ({r['status']}, from [[{r['story_key']}]]): {r['statement']}", "",
                f"- Service: [[{r['service']}]]" + ("".join(f", binds [[{s}]]" for s in r["services"] if s != r["service"])),
                f"- Code: [`{r['code_ref']['file']}` lines {r['code_ref']['start_line']}-{r['code_ref']['end_line']}]({r['code_ref']['url']})",
                f"- Recorded from: {'the baseline read at sprint ' + str(baseline_sprint) if r['source'] == 'baseline' else 'a merged PR checked by GateMarshal'}",
                "", "```java", r["_snippet"], "```", "", "## Timeline", ""]
        for t in r["timeline"]:
            sprint = issues[t["story_key"]]["sprint"]
            body.append(f"- Sprint {sprint}, [[{t['story_key']}]] ({t['status']}): {t['statement']}")
        if "accepted_drift" in r:
            d = r["accepted_drift"]
            body += ["", "## Accepted drift", "", f"[[{d['story_key']}]]: {d['what']} Accepted by {d['by']}: \"{d['reason']}\""]
        (out / "rules" / f"{r['key']}.md").write_text("\n".join(body) + "\n", encoding="utf-8")

    for s in stories:
        issue = issues[s["key"]]
        path = out / s["node"]
        path.parent.mkdir(parents=True, exist_ok=True)
        (path.parent / ".gitkeep").unlink(missing_ok=True)
        body = [f"# {s['key']}: {s['summary']}", "",
                f"- Service: [[{s['service']}]]" + (f" · Epic: {s['epic']}" if s["epic"] else ""),
                f"- Sprint {s['sprint']} · {s['status']} · {s['resolution'] or 'Merged'}",
                f"- Pull request: [#{s['pull_request']['number']}]({s['pull_request']['url']})" if s["pull_request"]
                else "- Merged before GateMarshal was installed; its rules were read from the code at the baseline.",
                "", "## Rules", ""]
        body += [f"- [[{k}]]" for k in s["rules"]] or ["- (none recorded)"]
        body += ["", "## Story", "", text(issue["description"]).strip()]
        path.write_text("\n".join(body) + "\n", encoding="utf-8")

    for svc in services:
        body = [f"# {svc['name']}", "", svc["summary"], "", f"- Squad: {svc['squad']} · Tech lead: {svc['tech_lead']}",
                f"- Baseline: {seed['baseline']['note']}", f"- Ledger built from main at `{svc['head'][:7]}`", "",
                "## Current rules", ""]
        body += [f"- [[{k}]]: {next(r['statement'] for r in rules if r['key'] == k)}" for k in svc["rules"]]
        body += ["", "## Story history", ""]
        body += [f"- Sprint {issues[k]['sprint']}: [[{k}]] {issues[k]['summary']}" for k in svc["stories"]]
        (out / svc["node"]).write_text("\n".join(body) + "\n", encoding="utf-8")

    for r in rules:
        r.pop("_snippet")
    (out / "rules" / ".gitkeep").unlink(missing_ok=True)
    (out / "services" / ".gitkeep").unlink(missing_ok=True)
    (out / "stories" / ".gitkeep").unlink(missing_ok=True)
    ledger = {"version": 1, "baseline": seed["baseline"], "services": services, "stories": stories, "rules": rules}
    (out / "ledger.json").write_text(json.dumps(ledger, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"{len(rules)} rules, {len(stories)} stories, {len(services)} services written to {out}")


if __name__ == "__main__":
    main()
