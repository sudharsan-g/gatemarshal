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

## Working agreement

- Branch per task, named after its plan ID: `t12-webhook-endpoint`. Open a pull request to `main`; CI must be green.
- Never commit secrets. `.env` and `*.pem` are git-ignored.
- Plan, owners and dates: see the team's `GateMarshal_Build_Plan.xlsx`.
