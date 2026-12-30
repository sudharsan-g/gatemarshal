# GitHub App setup (T04)

GateMarshal runs as a GitHub App. GitHub sends it pull request events; it answers with a check run
and one PR comment. This page is the one-time setup. It takes about 10 minutes.

Only the owner of `sudharsan-g` can do steps 2–5, because they happen in GitHub settings.

## 1. Create a webhook relay channel (anyone)

GitHub cannot reach `localhost`, so webhooks go through a [smee.io](https://smee.io) channel.

1. Open https://smee.io/new and copy the channel URL (`https://smee.io/AbC123...`).
2. Generate a webhook secret:

   ```bash
   openssl rand -hex 32
   ```

3. Put both in `.env` (copy `.env.example` first): `SMEE_URL=...` and `GITHUB_WEBHOOK_SECRET=...`.
   Share them with the team privately, never in Git or a chat channel others can read.

## 2. Create the App

Go to **GitHub → Settings → Developer settings → GitHub Apps → New GitHub App**
(https://github.com/settings/apps/new) and fill in:

| Field | Value |
|---|---|
| GitHub App name | `GateMarshal` (must be unique on GitHub; if taken, `GateMarshal-sudharsan`) |
| Homepage URL | `https://github.com/sudharsan-g/gatemarshal` |
| Callback URL / Setup URL | leave empty |
| Webhook → Active | ticked |
| Webhook URL | your smee.io channel URL |
| Webhook secret | the value from step 1 |
| SSL verification | Enable |

**Repository permissions** (leave everything else at "No access"):

| Permission | Access | Why |
|---|---|---|
| Checks | Read and write | Post the GateMarshal check that blocks the merge |
| Pull requests | Read and write | Read the PR and its diff, post the PR comment |
| Issues | Read and write | Read `/gatemarshal accept <drift number> <reason>` comments and answer them (PR comments are issue comments) |
| Contents | Read and write | Read service code; write ledger commits to `gatemarshal-ledger` only (see note) |
| Metadata | Read-only | Required by GitHub |

**Subscribe to events:** Pull request, Issue comment, Check run. GitHub also sends every App its
`installation` and `installation_repositories` events, which start the day-one baseline (T39).

**Where can this GitHub App be installed?** Only on this account.

Click **Create GitHub App**.

> Note on Contents: the blueprint says Contents read. Ledger commits (T26) need write access to the
> ledger repo, and a GitHub App has one permission set for every repo it is installed on.
> GateMarshal's code only ever writes to the ledger repo. In a client deployment, a second App
> scoped to the ledger repo would keep the service repos read-only.

## 3. Get the credentials

On the App's page:

1. Copy the **App ID** into `.env` as `GITHUB_APP_ID`.
2. Under **Private keys**, click **Generate a private key**. A `.pem` file downloads.
   Save it in the repo root as `gatemarshal.private-key.pem` (git-ignored) and set
   `GITHUB_PRIVATE_KEY_PATH=./gatemarshal.private-key.pem`. Share it with Dev 1 privately.

## 4. Install the App

App page → **Install App** → `sudharsan-g` → **Only select repositories**:

- `payment-service`
- `checkout-service`
- `refund-service`
- `gatemarshal-ledger`

Do not install it on `gatemarshal` itself.

## 5. Protect `main` on the three services

Branch protection on private repos needs GitHub Pro (or a Team organization). On a free account,
make the three service repos public first: they hold only synthetic demo code.

For each service repo: **Settings → Branches → Add branch protection rule** (or **Rules → Rulesets**):

- Branch name pattern: `main`
- Require a pull request before merging: on (approvals: 0 for now)
- Require status checks to pass: on, add **Build and test**
- Add **GateMarshal** as a required check once T18 posts real checks (milestone M1, 3 Jan).
  Adding it earlier blocks every merge, because nothing reports that check yet.

## 6. Check it works

```bash
cd backend && ./mvnw spring-boot:run
```

In a second terminal:

```bash
scripts/webhook-relay.sh
```

Then on the App page → **Advanced → Recent Deliveries**, click **Redeliver** on the `ping` event.
The backend log shows `GitHub webhook accepted: event=ping`. Opening a PR on any service repo
shows `event=pull_request`.

Recent Deliveries always shows smee.io's reply (200), not the backend's, so look at the relay
terminal: `POST http://localhost:8080/api/github/webhook - 202` is good; `- 401` means the secret in
`.env` does not match the App's webhook secret.

On Windows, run the backend with `backend\mvnw.cmd spring-boot:run`, and the relay without bash:
`npx smee-client --url <SMEE_URL> --target http://localhost:8080/api/github/webhook`.
Only one relay should listen on a smee channel at a time, or every event goes to all of them.

## Check the App credentials (T13)

Start the backend with `.env` filled in (`GITHUB_APP_ID`, `GITHUB_PRIVATE_KEY_PATH`). A few
seconds after startup it signs in as the App and logs one of these:

```
GitHub App authenticated: GateMarshal (id 6026569), bot account <slug>[bot]
GitHub App authentication failed: ...
GitHub App not configured (GITHUB_APP_ID / GITHUB_PRIVATE_KEY_PATH): GateMarshal cannot call GitHub
```

- *private key not found*: the path in `.env` is relative to the repo root. Use forward slashes on
  Windows, e.g. `./gatemarshal.private-key.pem`.
- *401 "A JSON web token could not be decoded"* or *"Integration not found"*: the App ID and the
  key belong to different Apps, or the key was revoked; generate a new key.
- *401 "'Expiration time' claim ('exp') is too far in the future"* or *"'Issued at' claim ... in
  the future"*: the computer's clock is wrong; turn on automatic time sync.

`GitHubClient` (package `com.gatemarshal.github.api`) then makes every call as the App's
installation on the repo: PR details, changed files, the diff, file contents at a commit, creating
and updating the GateMarshal check run (with up to 3 buttons), and one GateMarshal comment per PR
that is edited on each re-check instead of posting a new one.

## Try the drift check (T18)

With the backend and the smee relay running, open or reopen a PR on a service repo. GateMarshal posts a
**GateMarshal** check on the PR, next to CI:

| PR title | Check | PR comment |
|---|---|---|
| No story key, e.g. `Story/payment faster checkout` | ❌ Story key missing | none |
| `PAY-7: ...` | ✅ Matches PAY-7 | evidence of what matches |
| `PAY-9: ...` | ❌ 1 drift from PAY-9 | story sentence next to the code lines |
| `PAY-10: ...` | ❌ PAY-10 needs clarification | drifts and questions for the story owner |
| Another key, e.g. `REF-1: ...` | ⚪ No drift check for REF-1 yet | none |

Until the Claude client (T16) is in, results come from `prompts/samples` (one per story key), so the
code links point at the lines those samples name. The check and the comment are real: they show what
a Claude result will look like. **Re-run** on the check runs it again with the PR as it is now.

To make the check block merging, add **GateMarshal** under *Required status checks* in each service's
branch protection. GitHub offers it there once it has been posted at least once.

The backend log shows each step, e.g.
`sudharsan-g/payment-service#3: drift against PAY-9, posted failure '1 drift from PAY-9' and the PR comment`.

## Check stories against Jira (T15)

With `JIRA_BASE_URL`, `JIRA_EMAIL` and `JIRA_API_TOKEN` in `.env`, GateMarshal logs at startup:

```
Jira (https://gatemarshal.atlassian.net): signed in as <your name>
```

For every PR with a story key it then reads the story from Jira: description, the `Plan:` comment,
its epic (the parent, or the linked epic for a story in another project) and the other stories of
that epic. A key that Jira does not know gets a failing **Story PAY-999 not found** check, which
blocks the merge. If Jira cannot be reached, the check is neutral and says so.

Without the Jira settings GateMarshal still checks the key format but not that the story exists.

To read the demo stories from your Jira in a test (it is skipped in normal builds):

```
GATEMARSHAL_JIRA_LIVE=1 ./mvnw test -Dtest=JiraClientLiveTests
```

## Ask Claude instead of the samples (T16)

GateMarshal answers drift checks from `prompts/samples` until you switch it to Claude. With
`ANTHROPIC_API_KEY` in `.env`, set `GATEMARSHAL_DRIFT_ENGINE=claude`; the startup log then says
`Drift checks are answered by Claude (claude-opus-5-6)`.

Each check sends the system prompt from `prompts/drift_check.md` (prompt-cached), the story from
Jira and the PR, and asks for an answer that follows `prompts/schema.json`, with adaptive thinking
at effort `high` and server-side refusal fallbacks. GateMarshal uses the answer only when it is
complete and matches the schema; otherwise it asks once more, then posts a neutral
**GateMarshal could not get an answer from Claude** check. Each call logs its token use:

```
Claude drift check sudharsan-g/payment-service#6 PAY-9: claude-opus-5-6 end_turn, 9,120 in (8,000 cache read, 0 cache write), 1,450 out, 21.3 s
```

Claude Opus 5.6 needs 30-day data retention on the Anthropic account.

One real check (a few cents), skipped in normal builds:

```
GATEMARSHAL_CLAUDE_LIVE=1 ./mvnw test -Dtest=ClaudeDriftCheckerLiveTests
```

### Without an API key: use your Claude Code sign-in

Set `GATEMARSHAL_DRIFT_ENGINE=claude-code` instead. GateMarshal then runs the Claude Code CLI in
print mode (`claude -p`) for each check, on the Claude Code sign-in of the machine it runs on, with
the same prompt, schema, checks and retry. It runs in an empty temporary folder with all tools and
MCP servers off, so Claude only reads the PR and answers. The log line reads
`Claude Code drift check ...: success, ... in, ... out, ... s, cost ... USD`.

- Run `claude` once and sign in before starting GateMarshal.
- On Windows use the native installer (`claude.exe`). The npm `claude.cmd` wrapper breaks the
  quoted schema argument. If `claude` is not on the PATH, set `GATEMARSHAL_CLAUDE_CODE_COMMAND` to
  the full path of `claude.exe`.
- This is for the demo on your own machine. A hosted GateMarshal should use an API key (`claude`).

One real check through the CLI, skipped in normal builds:

```
GATEMARSHAL_CLAUDE_CODE_LIVE=1 ./mvnw test -Dtest=ClaudeCodeDriftCheckerLiveTests
```

## What Claude sees for each PR (T17)

With the `claude` or `claude-code` engine, GateMarshal builds the context for each check from GitHub
and the ledger, and logs a summary:

```
Context for sudharsan-g/checkout-service#5: 8 files (2 skipped), diff 8,685 chars, files 8,426 chars, ledger rules 0 of 0
```

- **Diff and files:** the PR's changed business files, with the full head-commit content of each,
  lines numbered `NNN| ` so Claude can point at them. Tests, lockfiles, CI, docs, generated files
  and binaries are left out.
- **Budget:** 120,000 characters of diff and 200,000 of files (about 30k and 50k tokens). A file or
  diff over 40,000 characters is cut to the lines near its changes; files past the budget are named
  but not shown. The `GATEMARSHAL_CONTEXT_*` settings change these.
- **Ledger rules:** from `ledger.json` in `LEDGER_REPO` (the App must be installed on that repo too).
  Only current rules that bind the PR's service; all of them for a service with up to 40 rules,
  otherwise the ones whose code is in a changed file, that share key terms with the story, or that
  bind more than one service. A contract between services lists both in `services`, e.g. CHK-11's
  "checkout reads POST /payments as a status string" has `"services": ["checkout-service",
  "payment-service"]`, so a payment-service PR that changes the response sees it. Never picked by
  story key. They go first in the user message as their own cached block. An empty ledger is fine:
  Claude then checks against the story alone.
- The `samples` engine fetches none of this.

