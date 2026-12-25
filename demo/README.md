# Demo storyline (T08)

The story of **ShopFlow**, a small shop with three services, over six sprints. Each story lives in
Jira (projects **PAY**, **CHK**, **REF**) and each service change lives on a `story/...` branch. Some
changes match their story; some drift from it. GateMarshal has to tell them apart.

The stories, with descriptions and ideation-plan comments, are in [`stories.json`](stories.json);
[`scripts/seed_jira.py`](../scripts/seed_jira.py) creates them in Jira.

## Stories by sprint

| Sprint | Story | Branch | What GateMarshal should say |
|---|---|---|---|
| 1 | **PAY-1** Limit payment retries to 3 | `payment-service` `story/payment-retry-limit` | ✅ no drift |
| 1 | **REF-1** Allow refunds within 30 days of the order | `refund-service` `story/refund-window-30-days` | ✅ no drift |
| 2 | **CHK-1** Show 'awaiting approval' for orders over 50,000 | `checkout-service` `story/checkout-awaiting-approval` | ✅ no drift |
| 2 | **PAY-2** Orders over 50,000 wait for manager approval | `payment-service` `story/payment-approval-threshold` | ✅ no drift |
| 2 | **REF-2** Require a reason code for every refund | `refund-service` `story/refund-reason-codes` | ✅ no drift |
| 3 | **CHK-2** Validate customer phone numbers at checkout | `checkout-service` `story/checkout-phone-validation` | ✅ no drift |
| 3 | **PAY-3** Back off on payment gateway timeouts | `payment-service` `story/payment-gateway-backoff` | ❌ drift — a review change stopped counting timeouts as attempts, so a gateway that keeps timing out is retried forever. The --fix branch counts them again. |
| 4 | **CHK-3** Loyalty members get an extra 5% off | `checkout-service` `story/checkout-loyalty-discount` | ❌ drift (missing) — the 2,000 cap on the total discount is not in the code. The --fix branch adds it. |
| 4 | **REF-3** Instant refunds for small amounts | (epic, no PR) | parent of REF-4 and REF-5 (no PR of its own) |
| 4 | **REF-4** Approve refunds under 2,000 instantly (child of REF-3) | `refund-service` `story/refund-instant-small` | ✅ no drift |
| 4 | **REF-5** Pay out instantly approved refunds at once (child of REF-3) | `payment-service` `story/payment-refund-payout` | ❌ drift — every payout is held until a manager approves it, so instant refunds (REF-4) are never paid at once. Sibling conflict inside epic REF-3. |
| 5 | **PAY-4** Faster checkout for returning customers | `payment-service` `story/payment-faster-checkout` | ❌ needs clarification — the story sets no rules; the PR skips card verification for returning customers and removes PAY-2's manager approval for orders over 50,000. |
| 6 | (live in the demo) | | open the drift PRs above and accept or fix them on stage |

Production today, before sprint 1: payment tries a charge up to 5 times, checkout gives 10% off above
5,000, refunds are allowed for 15 days.

### The three moments the demo is built around

1. **Plain drift (PAY-3):** the story says 3 attempts in total; a review change stops counting
   timeouts, so a slow gateway is retried forever. The `--fix` branch shows the developer fixing it.
2. **Rule erosion (PAY-4):** "Make checkout faster for returning customers" names no rules. The PR
   skips card verification and silently removes PAY-2's manager approval above 50,000. GateMarshal
   asks the story owner questions instead of guessing.
3. **Sibling conflict (REF-5):** epic REF-3 promises instant small refunds. REF-4 approves them
   instantly in refund-service, but REF-5 in payment-service holds every payout for a manager.

## Set up Jira (once)

1. In Jira, create three projects: **Projects → Create project → Scrum → Team-managed**, named
   *Payments* (key `PAY`), *Checkout* (key `CHK`) and *Refunds* (key `REF`). Check the key before
   you confirm: Jira suggests one from the name. Leave the projects empty.
2. Create an API token at **id.atlassian.com → Security → API tokens**. Never paste it into chat or Git.
3. In `.env` (git-ignored) set:
   ```
   JIRA_BASE_URL=https://gatemarshal.atlassian.net
   JIRA_EMAIL=<your Atlassian login email>
   JIRA_API_TOKEN=<the token>
   ```
4. From the `gatemarshal` folder, check, then create:
   ```
   python scripts/seed_jira.py --dry-run
   python scripts/seed_jira.py
   ```
   The script stops if a project is not empty, because the keys must match the branches and PR titles.

Sprints are labels (`sprint-1` … `sprint-5`), with the service as a second label, so no board setup is needed.

## PR titles for the demo

Open each PR from its branch to `main` with this title, so T14 finds the story key:

| Repo | Branch | PR title |
|---|---|---|
| `payment-service` | `story/payment-retry-limit` | `PAY-1: Limit payment retries to 3` |
| `payment-service` | `story/payment-approval-threshold` | `PAY-2: Orders over 50,000 wait for manager approval` |
| `payment-service` | `story/payment-gateway-backoff` | `PAY-3: Back off on payment gateway timeouts` |
| `refund-service` | `story/refund-window-30-days` | `REF-1: Allow refunds within 30 days of the order` |
| `refund-service` | `story/refund-reason-codes` | `REF-2: Require a reason code for every refund` |
| `refund-service` | `story/refund-instant-small` | `REF-4: Approve refunds under 2,000 instantly` |
| `payment-service` | `story/payment-refund-payout` | `REF-5: Pay out instantly approved refunds at once` |
| `checkout-service` | `story/checkout-awaiting-approval` | `CHK-1: Show 'awaiting approval' for orders over 50,000` |
| `checkout-service` | `story/checkout-phone-validation` | `CHK-2: Validate customer phone numbers at checkout` |
| `checkout-service` | `story/checkout-loyalty-discount` | `CHK-3: Loyalty members get an extra 5% off` |
| `payment-service` | `story/payment-faster-checkout` | `PAY-4: Faster checkout for returning customers` |

**Order matters.** Each branch is built on the one before it (sprint by sprint), so a PR from a late
branch straight to `main` would also contain all the earlier stories. Before the demo, open and merge
the earlier stories in sprint order (PAY-1, PAY-2, PAY-3 via its `--fix` branch; REF-1, REF-2; CHK-1,
CHK-2), so `main` is "production after sprint 3". Then the drift PRs (CHK-3, REF-5, PAY-4) show only
their own change, and PAY-4's removal of PAY-2's approval rule is visible against a `main` that has it.
Alternatively, set each PR's base to the previous story branch.

Until the Claude client (T16) is in, only PAY-1, PAY-3 and PAY-4 have results (from
`prompts/samples`); the others get a neutral "No drift check yet".
