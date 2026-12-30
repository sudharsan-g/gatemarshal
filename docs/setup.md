# Setting up GateMarshal from scratch (T45)

From nothing to a GateMarshal check on a pull request, in about 30 minutes. You need a GitHub
account that owns the service repos, a Jira Cloud site, and Claude (a Claude Code sign-in or an API key).

| Step | What | Where it goes in `.env` |
|---|---|---|
| 1 | Get the code and `.env` | — |
| 2 | Webhook relay channel and secret | `SMEE_URL`, `GITHUB_WEBHOOK_SECRET` |
| 3 | The GitHub App | `GITHUB_APP_ID`, the private key file |
| 4 | The ledger repo | `LEDGER_REPO` |
| 5 | Jira | `JIRA_BASE_URL`, `JIRA_EMAIL`, `JIRA_API_TOKEN`, `TRACKER_PROJECT_KEYS` |
| 6 | Claude | `GATEMARSHAL_DRIFT_ENGINE`, and a sign-in or key |
| 7 | Start it | — |
| 8 | Check it works | — |

## 1. Code and `.env`

```bash
git clone https://github.com/sudharsan-g/gatemarshal
```

```bash
cd gatemarshal && cp .env.example .env
```

`.env` and `*.pem` are git-ignored. Keep secrets there (or in your secret store), never in Git or chat.

## 2. Webhook relay

GitHub cannot reach `localhost`, so its webhooks go through a [smee.io](https://smee.io) channel:
open https://smee.io/new and put the URL in `SMEE_URL`. Make a webhook secret with
`openssl rand -hex 32` and put it in `GITHUB_WEBHOOK_SECRET`. On a server with a public URL you
can skip smee and point the App's webhook at `https://<host>/api/github/webhook`.

## 3. GitHub App

Follow [github-app-setup.md](github-app-setup.md), steps 2–5: create the App (permissions Checks,
Pull requests, Issues and Contents read/write; events Pull request, Issue comment, Check run), download
its private key, install it on the service repos and the ledger repo, and protect `main` with the
**GateMarshal** check. Then:

- `GITHUB_APP_ID=` the App ID from its settings page.
- The private key: save it as `gatemarshal.private-key.pem` in the repo root. For a run without
  Docker set `GITHUB_PRIVATE_KEY_PATH=./gatemarshal.private-key.pem`; with Docker set
  `GITHUB_PRIVATE_KEY_FILE` if it lives elsewhere.

In each service repo, add `.gatemarshal.yml` on `main` with the GitHub logins of the tech leads who
may accept drifts and confirm rules:

```yaml
reviewers:
  - tech-lead-login
```

## 4. Ledger repo

Create an empty repo for the ledger (e.g. `gatemarshal-ledger`), install the App on it, and set
`LEDGER_REPO=owner/name`. GateMarshal writes it; people only read it. For the demo storyline, seed it
with `scripts/seed_ledger.py` (see its header).

## 5. Jira

- Create the projects whose keys PR titles will use (the demo uses PAY, CHK and REF) and set
  `TRACKER_PROJECT_KEYS=PAY,CHK,REF`.
- `JIRA_BASE_URL=https://<site>.atlassian.net`, `JIRA_EMAIL=` your Atlassian login, `JIRA_API_TOKEN=`
  a token from id.atlassian.com → Security → API tokens.
- Demo storyline: `python scripts/seed_jira.py --dry-run`, then `python scripts/seed_jira.py`;
  `python scripts/check_jira.py` confirms it.

## 6. Claude

Set `GATEMARSHAL_DRIFT_ENGINE` to one of:

| Engine | Needs | Notes |
|---|---|---|
| `claude-code` | The Claude Code CLI signed in on this machine (`claude`, then `/login`) | Billed to your Claude plan. On Windows, set `GATEMARSHAL_CLAUDE_CODE_COMMAND` to `claude.cmd` or the full path to `claude.exe` if it is not found. In Docker, run `claude setup-token` on your own machine and put the token in `.env` as `CLAUDE_CODE_OAUTH_TOKEN`. |
| `claude` | `ANTHROPIC_API_KEY` from the Claude Console | Billed per token to the Console account. |
| `samples` | Nothing | Canned answers from `prompts/samples`, for trying the flow without Claude. |

The model is `claude-opus-5-6` (`GATEMARSHAL_CLAUDE_MODEL`); it needs 30-day data retention on the account.

## 7. Start it

**With Docker** (one command; the dashboard is served by the backend):

```bash
docker compose up --build
```

GateMarshal and its dashboard are on http://localhost:8080, and the relay forwards webhooks to it.
The audit log stays in the `gatemarshal-audit` volume. `docker compose down` stops it.

**Without Docker** (Java 17+ and Node 22+): on Windows,

```bash
.\scripts\start.ps1
```

opens the backend (http://localhost:8080), the dashboard (http://localhost:5173) and the relay in
their own windows. On macOS or Linux, `scripts/start.sh` runs all three in one terminal; Ctrl+C stops them.

## 8. Check it works

Within a few seconds of starting, the backend log shows:

```
GitHub App authenticated: GateMarshal (id ...), bot account <slug>[bot]
Jira (https://<site>.atlassian.net): signed in as <name>
Ledger: owner/gatemarshal-ledger branch main
Drift checks are answered by Claude via Claude Code (claude-opus-5-6)
```

- http://localhost:8080/actuator/health answers `{"status":"UP"}`.
- The dashboard shows the ledger, with no "sample data" banner.
- On the App page → Advanced → Recent Deliveries, **Redeliver** the `ping`: the log shows
  `GitHub webhook accepted: event=ping`.
- Open a PR on a service repo with a story key in its title (`PAY-7: ...`): within a minute it has a
  **GateMarshal** check and one GateMarshal comment.

If a line says *not configured* or *failed*, the README's "When things go wrong" and
[github-app-setup.md](github-app-setup.md) list the usual causes. The relay terminal shows the
backend's reply to each webhook: `202` is good, `401` means the webhook secret does not match the App's.
