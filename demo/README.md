# Demo storyline (T08)

**ShopFlow** is a small shop with three services: payment, checkout and refund. Its team has been
working in two-week sprints for months. **GateMarshal joins at the start of sprint 6.**

- **Sprints 1–5, before GateMarshal:** 11 stories, all Done. Their code is what runs in production
  today (`main` in each service repo). GateMarshal never saw these PRs.
- **Sprint 6, GateMarshal is installed:** it takes a **baseline** of the business rules production
  follows right now, and from then on checks every PR and records every merged story.
- **Sprints 6–8, with GateMarshal:** 12 stories, each on a `story/...` branch. Some match their story;
  some drift from it. Sprint 8 is the live demo.

The stories (descriptions, rules, ideation-plan comments, sprints) are in [`stories.json`](stories.json);
[`scripts/seed_jira.py`](../scripts/seed_jira.py) creates them in Jira projects **PAY**, **CHK** and **REF**.

## Before GateMarshal: sprints 1–5 (history)

| Sprint | Story | Rules it put in production |
|---|---|---|
| 1 | **CHK-1** Price the cart and confirm the order (story) | The total is the subtotal minus any discount.; A valid order is CONFIRMED. |
| 1 | **PAY-1** Take card payments for confirmed orders (story) | A confirmed order is charged through the payment gateway.; The payment status is PAID when the charge goes through, FAILED when it doesn't. |
| 1 | **PAY-2** Simulated gateway for local testing (task) | (no business rule) |
| 1 | **REF-1** Customers can request a refund (story) | Every refund request waits for a manager's review (PENDING_REVIEW). |
| 2 | **CHK-2** Phone number is required at checkout (story) | An order without a phone number is rejected with REJECTED_INVALID_PHONE. |
| 2 | **PAY-3** Charge only verified cards (story) | A card that is not verified is never charged.; Until the card is verified, the payment status is VERIFICATION_REQUIRED. |
| 3 | **CHK-3** 10% off big orders (story) | An order with a subtotal above 5,000 gets 10% off.; Orders of 5,000 or less get no discount. |
| 3 | **REF-2** Refunds only within 15 days of the order (story) | A refund can be requested up to 15 days after the order date.; Later requests are rejected with REJECTED_WINDOW_EXPIRED. |
| 4 | **PAY-4** Retry failed charges (story) | A failed charge is tried again, up to 5 attempts in total.; If all 5 attempts fail, the payment is FAILED. |
| 5 | **CHK-4** Show the discount and the total on the confirmation (story) | The order confirmation shows the discount and the final total to pay. |
| 5 | **REF-3** Refunds requested on day 15 were rejected (bug) | A request on day 15 after the order is still allowed.; A request on day 16 is rejected. |

## Sprint 6: GateMarshal joins, the ledger starts with a baseline

GateMarshal does not rebuild five sprints of history. On day one it reads each service's code and
writes what production does **today** into the ledger (`gatemarshal-ledger`):

- `services/<service>.md` describes the service and lists its current rules, marked
  *baseline, in production before GateMarshal (sprint 6)*, with the file and line where each lives.
- `rules/<rule>.md` starts each rule's timeline with that baseline value, e.g.
  *payment.max_attempts: 5 (baseline)*.
- There are **no story nodes for sprints 1–5**. The ledger says honestly that this is where it began.

From sprint 6 on, every merged story adds `stories/<year>/<sprint>/<KEY>.md` and a new entry on each
rule's timeline. In the demo, the rule page for *payment.max_attempts* reads:

> 5 attempts (baseline, before GateMarshal) → 3 attempts (sprint 6, PAY-5, PR #…)

The tech lead can confirm or correct the baseline rules (T30) before they count as checked.

## With GateMarshal: sprints 6–8

| Sprint | Story | Branch | What GateMarshal should say |
|---|---|---|---|
| 6 | **CHK-5** Show 'awaiting approval' for orders over 50,000 | `checkout-service` `story/checkout-awaiting-approval` | ✅ no drift |
| 6 | **PAY-5** Limit payment retries to 3 | `payment-service` `story/payment-retry-limit` | ✅ no drift |
| 6 | **PAY-6** Orders over 50,000 wait for manager approval | `payment-service` `story/payment-approval-threshold` | ✅ no drift |
| 6 | **REF-4** Allow refunds within 30 days of the order | `refund-service` `story/refund-window-30-days` | ✅ no drift |
| 6 | **REF-5** Require a reason code for every refund | `refund-service` `story/refund-reason-codes` | ✅ no drift |
| 7 | **CHK-6** Validate customer phone numbers at checkout | `checkout-service` `story/checkout-phone-validation` | ✅ no drift |
| 7 | **CHK-7** Loyalty members get an extra 5% off | `checkout-service` `story/checkout-loyalty-discount` | ❌ drift (missing) — the 2,000 cap on the total discount is not in the code. The --fix branch adds it. |
| 7 | **PAY-7** Back off on payment gateway timeouts | `payment-service` `story/payment-gateway-backoff` | ❌ drift — a review change stopped counting timeouts as attempts, so a gateway that keeps timing out is retried forever. The --fix branch counts them again. |
| 7 | **REF-6** Instant refunds for small amounts | (epic, no PR) | parent of REF-7 and REF-8 (no PR of its own) |
| 7 | **REF-7** Approve refunds under 2,000 instantly (child of REF-6) | `refund-service` `story/refund-instant-small` | ✅ no drift |
| 7 | **REF-8** Pay out instantly approved refunds at once (child of REF-6) | `payment-service` `story/payment-refund-payout` | ❌ drift — every payout is held until a manager approves it, so instant refunds (REF-7) are never paid at once. Sibling conflict inside epic REF-6. |
| 8 | **PAY-8** Faster checkout for returning customers | `payment-service` `story/payment-faster-checkout` | ❌ needs clarification — the story sets no rules; the PR skips card verification for returning customers and removes PAY-6's manager approval for orders over 50,000. |

### The three moments the demo is built around

1. **Plain drift (PAY-7):** the story says 3 attempts in total; a review change stops counting
   timeouts, so a slow gateway is retried forever. The `--fix` branch shows the developer fixing it.
2. **Rule erosion (PAY-8, live in sprint 8):** "Make checkout faster for returning customers" names no
   rules. The PR skips card verification (a baseline rule from PAY-3, before GateMarshal) and removes
   PAY-6's manager approval above 50,000. GateMarshal knows both rules from the ledger and asks the
   story owner questions instead of guessing.
3. **Sibling conflict (REF-8):** epic REF-6 promises instant small refunds. REF-7 approves them
   instantly in refund-service, but REF-8 in payment-service holds every payout for a manager.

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
   It creates Sprint 1–8 on each board (two weeks each): 1–5 closed with past dates and their stories
   Done, 6 active, 7–8 planned. Sprint 6 starts on the Monday of the week you run it; pick another
   date with `--sprint6-start YYYY-MM-DD` so the live-demo sprint lands on demo day. Jira still shows
   today as each story's created date; it cannot be back-dated.

## PR titles for the demo

Open each PR from its branch to `main` with this title, so GateMarshal finds the story key:

| Sprint | Repo | Branch | PR title |
|---|---|---|---|
| 6 | `checkout-service` | `story/checkout-awaiting-approval` | `CHK-5: Show 'awaiting approval' for orders over 50,000` |
| 6 | `payment-service` | `story/payment-retry-limit` | `PAY-5: Limit payment retries to 3` |
| 6 | `payment-service` | `story/payment-approval-threshold` | `PAY-6: Orders over 50,000 wait for manager approval` |
| 6 | `refund-service` | `story/refund-window-30-days` | `REF-4: Allow refunds within 30 days of the order` |
| 6 | `refund-service` | `story/refund-reason-codes` | `REF-5: Require a reason code for every refund` |
| 7 | `checkout-service` | `story/checkout-phone-validation` | `CHK-6: Validate customer phone numbers at checkout` |
| 7 | `checkout-service` | `story/checkout-loyalty-discount` | `CHK-7: Loyalty members get an extra 5% off` |
| 7 | `payment-service` | `story/payment-gateway-backoff` | `PAY-7: Back off on payment gateway timeouts` |
| 7 | `refund-service` | `story/refund-instant-small` | `REF-7: Approve refunds under 2,000 instantly` |
| 7 | `payment-service` | `story/payment-refund-payout` | `REF-8: Pay out instantly approved refunds at once` |
| 8 | `payment-service` | `story/payment-faster-checkout` | `PAY-8: Faster checkout for returning customers` |

**Order matters.** Each branch is built on the one before it, so a PR from a late branch straight to
`main` would also contain the earlier stories. Before the demo, open and merge the sprint 6–7
stories that match in order (PAY-5, PAY-6, PAY-7 via its `--fix` branch; REF-4, REF-5, REF-7;
CHK-5, CHK-6), so the ledger already has story entries on top of the baseline. Keep the drift PRs
(CHK-7, REF-8) and PAY-8 for the stage. Alternatively, set each PR's base to the previous story branch.

Until the Claude client (T16) is in, only PAY-5, PAY-7 and PAY-8 have results (from
`prompts/samples`); the others get a neutral "No drift check yet".
