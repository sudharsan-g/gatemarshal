# GateMarshal

GateMarshal checks every pull request against its user story and against a business rule ledger,
and blocks the merge when the code drifts from the business logic the story asked for.
Only an authorized reviewer can accept a drift; approvals by bots and AI agents are ignored.

Built for ClaudeX Hackathon 2026 (earlier working title: StoryGraph).

## Repositories

| Repo | What it holds |
|---|---|
| `gatemarshal` (this repo) | The app: Spring Boot backend (GitHub App), React dashboard, Claude prompts |
| `gatemarshal-ledger` | The business rule ledger: markdown nodes for services, stories and rules, written only by the app |
| `payment-service` | Demo service: takes payment for confirmed orders (gateway retries, card verification) |
| `checkout-service` | Demo service: prices the cart (big-order discount), validates customer details, confirms the order |
| `refund-service` | Demo service: decides whether a refund is allowed (refund window) and whether it needs review |

The three demo services are synthetic and hold no client code. Their `main` branch is "production today";
the GitHub App is installed on them and demo pull requests carry seeded business-logic drift.

## Layout

```
backend/     Spring Boot 4 app, Java 17 (webhooks, GitHub checks, Claude calls, ledger writer)
dashboard/   React + Vite + TypeScript (graph, drift history, rules, Ask the graph)
prompts/     Claude prompts and JSON output schemas
```

## Run locally

Needs Java 17+ and Node 22+.

```bash
cp .env.example .env    # then fill in values as the setup tasks are done
```

Backend on http://localhost:8080:

```bash
cd backend && ./mvnw spring-boot:run
```

Dashboard on http://localhost:5173 (calls to `/api` are forwarded to the backend):

```bash
cd dashboard && npm install && npm run dev
```

The dashboard reads the ledger through the backend (`LEDGER_REPO` and the GitHub App settings).
When the backend is down or has no ledger, it shows the sample data in `dashboard/src/mock/data`
and says so in a banner; `VITE_MOCK=1 npm run dev` always uses the samples. Pages: Overview, Graph,
Stories, Drift history, Rules, Trends, Release notes and Ask.

Ask the graph picks the ledger entries that match a question and has Claude answer from those
only, citing each fact; citations to entries Claude wasn't shown are dropped. It uses
`GATEMARSHAL_ASK_ENGINE` (by default the drift engine): `claude-code`, `claude`, or `samples`, which
lists the closest entries without a model. `GATEMARSHAL_ASK_EFFORT` defaults to `medium`. Ask needs
the backend, so it doesn't work on sample data.

The sample data is written from a ledger folder by a test:

```bash
cd backend && ./mvnw test -Dtest=DashboardSamples -Dledger.dir=<ledger folder> -Dsamples.dir=../dashboard/src/mock/data -Dsurefire.failIfNoSpecifiedTests=false
```

Checks run by CI on every push and pull request:

```bash
cd backend && ./mvnw verify
```

```bash
cd dashboard && npm run lint && npm run build
```

## GitHub App and webhooks

One-time setup: [docs/github-app-setup.md](docs/github-app-setup.md). To receive webhooks locally,
run the backend and, in a second terminal:

```bash
scripts/webhook-relay.sh
```

Webhooks arrive at `POST /api/github/webhook`; requests without a valid `X-Hub-Signature-256` are rejected.

## Earlier rules in the drift check

Each check sends Claude the ledger's current rules for the PR's service: all of them for a small
service (up to `GATEMARSHAL_CONTEXT_SMALL_SERVICE_RULES`, 40), otherwise those in a changed file,
those shared with another service, and those sharing words with the story. Never by story key, so
a rule an earlier story set is always in view. The block is capped at
`GATEMARSHAL_CONTEXT_MAX_LEDGER_CHARS` (40,000 characters, about 10k tokens), most related rules
first, and sent in ledger order so the prompt cache can reuse it.

Meeting the PR's own story doesn't excuse breaking an earlier rule: removing or weakening one the
story doesn't ask to change is a drift. The check and the PR comment then name the story that set
the rule and quote it, e.g. "breaks PAY-8's ledger rule `payment.manager_approval`".

A story split across services is checked as part of its epic: the check also sends the epic's
description and its other stories (status, service and description; shipped ones first, at most
12). A PR that contradicts the epic or a sibling story is a drift that names the sibling; when the
broken rule is in the ledger, the comment says "set by REF-8 (a sibling story in epic REF-7)".

## Accepting a drift

A drift blocks the merge until the code is fixed or a reviewer accepts it. Reviewers are GitHub logins
in `.gatemarshal.yml` on the base branch of each service repo (no file: nobody can accept):

```yaml
reviewers:
  - tech-lead-login
```

A reviewer comments `/gatemarshal accept <drift number> <reason>` on the PR (the number can be left
out when one drift is open). GateMarshal marks the drift accepted in its comment and turns the check
green once every drift is accepted. The **Accept drift** button on the check replies with that command,
since a button can't carry a reason. The PR author, bots and AI agents can't accept, and GitHub's own
*Approve* review doesn't open the gate. `/gatemarshal help` lists the commands.

Each accept is also noted on the story in Jira ("Accepted drift: …, approved in payment-service PR #11
by @login, reason: …"), so the story owner sees what was agreed. If Jira can't be reached the accept
still stands, and GateMarshal's reply on the PR says it wasn't noted.

Accepts are kept in GateMarshal's PR comment, signed with the webhook secret, so an edited comment is
ignored. Rotating the secret means open PRs need a **Re-run** and their drifts accepted again.

An accept carries over when a push or a **Re-run** checks the PR again: it moves to the new drift
that is clearly the same one (same rule, or the same story line and a similar title), marked with
the commit it was accepted on. A drift that was fixed is gone with its accept; when GateMarshal
can't tell, it doesn't carry the accept and the reviewer accepts again. To start a PR over with no
accepts, delete GateMarshal's comment on it and **Re-run** the check.

## Recording merges in the ledger

When a checked PR merges into a service's `main`, GateMarshal commits it to `gatemarshal-ledger`,
one commit per merge, e.g. `PAY-12: merged PR #11 (1 drift fixed, 1 accepted)`, and replies on the
PR with the commit's link. The commit updates:

- **Rules** as the merged code implements them (from the check's `rules`): a changed rule supersedes
  its old statement in the timeline, a removed rule leaves the current rules, and the next check of
  any service bound by the rule reads the new version. A rule whose code GateMarshal couldn't find at
  the merged commit is not recorded.
- **New rules wait for confirmation.** A rule the ledger doesn't have is recorded as *awaiting
  confirmation*: it shows on the rule, story and service nodes, but drift checks use it only once a
  tech lead confirms it. Claude doesn't always reuse ledger keys, so before calling a rule new,
  GateMarshal matches it against the service's rules by key terms, statement and code file
  (`payment.confirmation_transaction_id` is `confirmation.transaction_id`); a match keeps the
  ledger's key. The PR reply lists the rules waiting for confirmation.

### Confirming new rules

A rule the ledger doesn't have yet must be confirmed or dropped **before the PR can merge**: until
then the GateMarshal check stays red, even with every drift accepted. The check and the PR comment
list the new rules. A reviewer from `.gatemarshal.yml` (not the PR's author) comments on the PR:

```
/gatemarshal confirm all
/gatemarshal confirm confirmation.transaction_id
/gatemarshal confirm confirmation.transaction_id as A paid order's transaction ID is "txn-" plus the order number.
/gatemarshal drop confirmation.card_last4_only same rule as PAY-3's card masking
```

Accepting a drift and confirming a rule are separate: an accept says this PR may differ from the
story, a confirm says the behaviour is a business rule from now on. Decisions carry over to new
pushes (also when Claude renames the rule). When the PR merges, a confirmed rule goes into the ledger
as current (with `as`, in the reviewer's words; the extracted wording is kept), and a dropped one as
dropped with the reason. A rule still waiting at the merge (a PR merged into another branch, or past
the check) is recorded as *awaiting confirmation*; the same commands on the merged PR then change the
ledger directly, one commit each.
- **The story node**: the story text from Jira, the rules, and the check: drifts fixed before the
  merge, drifts accepted (who, why, on which commit), drifts still open, and the release note.
- **The service node**: head commit, current rules, story history, accepted drifts.

Only the PR's last check counts, so a merge of a commit GateMarshal didn't check is not recorded
(the PR reply says so). PRs without a story are not recorded. A redelivered webhook doesn't record
twice. The files keep the format `scripts/seed_ledger.py` seeded, so the history shows only what changed.

## Day-one baseline

When GateMarshal is installed on a service's repo, the ledger has nothing to check its first PRs
against. The day-one baseline (T39) fills it: Claude reads the service's code on its default branch
(Java, SQL and configuration, not tests) and writes down the business rules production follows
today, contracts with other services in the ledger included. Each rule cites the lines that decide
it; GateMarshal drops a rule whose quote is not in those lines.

- **When:** the App is installed on a repo, or a repo is added to the installation, and the repo has a
  `.gatemarshal.yml` (that marks it as a service). A reviewer can also type `/gatemarshal baseline`
  on any issue in the repo, or on the baseline issue to read the code again. Turn the install trigger
  off with `GATEMARSHAL_BASELINE_ON_INSTALL=false`.
- **What it writes:** the service and its rules go in the ledger as *awaiting confirmation*, so drift
  checks use none of them yet, and GateMarshal opens an issue, "GateMarshal baseline: confirm
  <service>'s business rules", with each rule, its code link, and what was left out.
- **Confirming:** a reviewer from `.gatemarshal.yml` decides each rule on that issue with the same
  commands as on a PR (`/gatemarshal confirm all`, `confirm <key> as <wording>`, `drop <key> <reason>`),
  one ledger commit each. Drift checks use a rule once it is confirmed. The issue closes when every
  rule is decided.
- **Reading again** replaces the rules still waiting and keeps the confirmed ones. A service with
  merged PRs in the ledger is never read again: its rules change only through checked PRs. That is why
  the three demo services, whose baseline was seeded by hand for sprint 6, are not read.

It needs Claude (`GATEMARSHAL_DRIFT_ENGINE=claude-code` or `claude`) and a ledger (`LEDGER_REPO`).
The prompt is `prompts/baseline.md`, the answer's schema `prompts/baseline_schema.json`.

## When things go wrong

GateMarshal never blocks a merge because of its own trouble (T42):

- **Jira, GitHub or Claude unreachable, or Claude's answer unusable twice:** the check ends
  **neutral** and says why, with **Re-run** to try again. It is logged as `check_failed`.
- **Claude too slow:** after `GATEMARSHAL_CLAUDE_TIMEOUT_SECONDS` (300) the check ends neutral
  with "Claude took too long". A timeout is not retried, so nobody waits twice as long for the same answer.
- **Large PRs:** the diff and files are cut to the size budget (see above). The check and the PR
  comment then say which files Claude did not see in full, so drifts there may be missed.
- **Duplicate events:** a delivery GitHub sends twice is handled once. Events that arrive together for the
  same commit and story (opened then edited) start one check, not two. Every PR edit, push and
  re-run is still checked, reading the story, epic and siblings fresh from Jira, so after a story
  changes in Jira, **Re-run** brings the check up to date.
- **A newer push while Claude is answering:** the older check run still gets its result, but the PR
  comment is left to the newer check, so it never shows a stale result.
- **Re-run:** both **Re-run** on the GateMarshal check and **Re-run all checks** start a new check.

## Audit log

GateMarshal writes an audit log as it works, in `backend/audit/audit.jsonl`
(`GATEMARSHAL_AUDIT_FILE`): one JSON line per event, only ever appended.

| Event | When |
|---|---|
| `check` | A drift check finished: verdict, story and commit |
| `check_failed` | A check ended neutral because Jira or Claude could not be reached |
| `rerun` | Someone pressed Re-run |
| `accept` | A reviewer accepted a drift, with the reason |
| `approval_refused` | An accept, confirm or drop from the PR author, a bot or AI agent, or someone not in `.gatemarshal.yml`, with GateMarshal's answer |
| `rule_confirmed`, `rule_dropped` | A reviewer decided a new rule, before or after the merge |
| `ledger` | A merge was recorded in the ledger, or why it was not |

Every check run, failed ones too, is also saved in `backend/audit/runs/` with the prompt exactly as
sent (system prompt and the whole user message: ledger rules, story, epic, PR, diff and files),
Claude's answer as it came back and the result posted after the evidence check. So each push of a
PR has its prompt and answer on record.

The dashboard's **Audit log** page lists the events with filters; a check links to its
**Check run** page, which shows the prompt, the answer and every run of the same PR. The API is
`GET /api/dashboard/audit` (`repo`, `pr`, `type`, `limit`), `GET /api/dashboard/audit/runs`
(`repo`, `pr`) and `GET /api/dashboard/audit/runs/{id}`. The log stays on the GateMarshal machine
and is git-ignored: it holds diffs and PR text.

## Working agreement

- Branch per task, named after its plan ID: `t12-webhook-endpoint`. Open a pull request to `main`; CI must be green.
- Never commit secrets. `.env` and `*.pem` are git-ignored.
- Plan, owners and dates: see the team's `GateMarshal_Build_Plan.xlsx`.
