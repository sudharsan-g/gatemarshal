# Demo storyline (T08)

**ShopFlow** is an e-commerce backend with three services (payment, checkout and refund), each owned
by its own squad. The team has worked in two-week sprints since 28 Sep 2026. **GateMarshal joins at
the start of sprint 6.**

| Sprints | Dates | What happens | In the ledger |
|---|---|---|---|
| 1–5 | 28 Sep – 6 Dec 2026 | The team works without GateMarshal | Nothing |
| start of 6 | 7 Dec 2026 | GateMarshal installed | A baseline of the rules production follows that day |
| 6–7 | 7 Dec 2026 – 3 Jan 2027 | Every PR checked; drifts caught and fixed | Every merged story, drift and rule change |
| 8 | 4 – 17 Jan 2027 (hackathon week) | **Live demo**: 6 PRs raised on stage | Live PRs are checked against the ledger |

The stories (owners, descriptions, rules, plan comments, epics, sprints) are in
[`stories.json`](stories.json); [`scripts/seed_jira.py`](../scripts/seed_jira.py) creates them in
Jira projects **PAY**, **CHK** and **REF**. The review workbook *GateMarshal_Demo_Storyline.xlsx*
has the same storyline with the stage script.

## The team (fictional)

| Name | Role | Squad |
|---|---|---|
| Ananya Rao | Product Owner | All |
| Vikram Shah | Tech Lead | Payments |
| Priya Nair | Developer | Payments |
| Arjun Mehta | Developer | Payments |
| Meera Iyer | Tech Lead | Checkout |
| Rohan Das | Developer | Checkout |
| Kavya Reddy | Developer | Checkout |
| Farhan Qureshi | Tech Lead | Refunds |
| Sneha Pillai | Developer | Refunds |
| Deepa Menon | QA Engineer | All |

Jira can assign only real accounts, so each story names its owner in the first line of its description.

## Before GateMarshal: sprints 1–5

| Sprint | Story | Owner | Rules it put in production |
|---|---|---|---|
| 1 | **PAY-1** Take card payments for confirmed orders (story) | Priya Nair | A confirmed order is charged through the payment gateway.; The payment status is PAID when the charge goes through, FAILED when it doesn't. |
| 1 | **PAY-2** Simulated gateway for local testing (task) | Arjun Mehta | (no business rule) |
| 1 | **CHK-1** Price the cart and confirm the order (story) | Rohan Das | The total is the subtotal minus any discount.; A valid order is CONFIRMED. |
| 1 | **REF-1** Customers can request a refund (story) | Sneha Pillai | Every refund request waits for a manager's review (PENDING_REVIEW). |
| 2 | **PAY-3** Charge only verified cards (story) | Priya Nair | A card that is not verified is never charged.; Until the card is verified, the payment status is VERIFICATION_REQUIRED. |
| 2 | **CHK-2** Phone number is required at checkout (story) | Kavya Reddy | An order without a phone number is rejected with REJECTED_INVALID_PHONE. |
| 3 | **CHK-3** 10% off big orders (story) | Rohan Das | An order with a subtotal above 5,000 gets 10% off.; Orders of 5,000 or less get no discount. |
| 3 | **REF-2** Refunds only within 15 days of the order (story) | Sneha Pillai | A refund can be requested up to 15 days after the order date.; Later requests are rejected with REJECTED_WINDOW_EXPIRED. |
| 4 | **PAY-4** Retry failed charges (story) | Arjun Mehta | A failed charge is tried again, up to 5 attempts in total.; If all 5 attempts fail, the payment is FAILED. |
| 5 | **CHK-4** Show the discount and the total on the confirmation (story) | Kavya Reddy | The order confirmation shows the discount and the final total to pay. |
| 5 | **REF-3** Refunds requested on day 15 were rejected (bug) | Sneha Pillai | A request on day 15 after the order is still allowed.; A request on day 16 is rejected. |

## Sprint 6: GateMarshal joins, the ledger starts with a baseline

GateMarshal does not rebuild five sprints of history. On day one it reads each service's code and
writes what production does **today** into `gatemarshal-ledger`:

- `services/<service>.md` lists the service's current rules, marked *baseline, in production before
  GateMarshal (sprint 6)*, with the file and line where each lives.
- `rules/<rule>.md` starts each rule's timeline with that value, e.g. *payment.max_attempts: 5 (baseline)*.
- There are **no story nodes for sprints 1–5**. The ledger says plainly that this is where it began.

From sprint 6 on, every merged story adds `stories/<year>/<sprint>/<KEY>.md` and an entry on each
rule's timeline, e.g. *5 attempts (baseline) → 3 attempts (sprint 6, PAY-7)*. The tech lead can
confirm or correct the baseline (T30).

## Epics

Jira allows an epic's children only in its own project. A child in another project gets a
*Relates* link to the epic, and every epic and child carries the label `epic-<EPIC KEY>`, which is
how GateMarshal finds the siblings of a story.

| Epic | Sprint | Children |
|---|---|---|
| **PAY-5** Payment reliability | 6 | PAY-7 (payment), PAY-9 (payment), PAY-11 (payment) |
| **PAY-6** Large-order approval | 6 | PAY-8 (payment), CHK-6 (checkout), PAY-10 (payment) |
| **REF-4** Refund policy refresh | 6 | REF-5 (refund), REF-6 (refund), REF-11 (refund) |
| **CHK-5** Loyalty programme | 6 | CHK-7 (checkout), CHK-10 (checkout) |
| **CHK-8** Cart and order flow | 6 | CHK-9 (checkout), CHK-11 (checkout), CHK-14 (checkout), CHK-15 (checkout) |
| **REF-7** Instant refunds for small amounts | 7 | REF-8 (refund), REF-9 (payment) |
| **CHK-12** Guest checkout | 8 | CHK-13 (checkout), REF-10 (refund) |

## With GateMarshal: sprints 6–7

| Sprint | Story | Owner | Branch | What GateMarshal says | Outcome |
|---|---|---|---|---|---|
| 6 | **PAY-7** Limit payment retries to 3 | Priya Nair | `story/payment-retry-limit` | ✅ No drift | Merged |
| 6 | **PAY-8** Orders over 50,000 wait for manager approval | Arjun Mehta | `story/payment-approval-threshold` | ✅ No drift | Merged |
| 6 | **PAY-9** Back off on payment gateway timeouts | Priya Nair | `story/payment-gateway-backoff` | ❌ Drift: timeouts retried forever | Fixed by developer in the same PR (--fix), then merged |
| 6 | **CHK-6** Show 'awaiting approval' for orders over 50,000 | Rohan Das | `story/checkout-awaiting-approval` | ✅ No drift | Merged |
| 6 | **CHK-7** Validate customer phone numbers at checkout | Kavya Reddy | `story/checkout-phone-validation` | ✅ No drift | Merged |
| 6 | **REF-5** Allow refunds within 30 days of the order | Sneha Pillai | `story/refund-window-30-days` | ✅ No drift | Merged |
| 6 | **REF-6** Require a reason code for every refund | Sneha Pillai | `story/refund-reason-codes` | ✅ No drift | Merged |
| 6 | **CHK-9** Reserve stock when a product is added to the cart | Kavya Reddy | `story/checkout-stock-reservation` | ✅ No drift | Merged; ledger rule: stock is reserved at add-to-cart |
| 7 | **CHK-10** Loyalty members get an extra 5% off | Rohan Das | `story/checkout-loyalty-discount` | ❌ Drift (missing): 2,000 cap not in code | Fixed by developer (--fix), then merged |
| 7 | **REF-8** Approve refunds under 2,000 instantly | Sneha Pillai | `story/refund-instant-small` | ✅ No drift | Merged |
| 7 | **REF-9** Pay out instantly approved refunds at once | Priya Nair | `story/payment-refund-payout` | ❌ Drift (sibling conflict): every payout held for a manager | Fixed by developer, then merged |
| 7 | **CHK-11** Checkout charges the order through payment-service | Rohan Das | `story/checkout-payment-call` | ✅ No drift | Merged; ledger records the contract: POST /payments returns the status, used by checkout-service |
| 7 | **PAY-10** Faster checkout for returning customers | Priya Nair | `story/payment-faster-checkout` | ❌ Needs clarification: PR skips card verification and the 50,000 approval | PO answered the questions; developer kept both checks; merged |
| 7 | **PAY-11** Show the decline reason to the customer | Arjun Mehta | `story/payment-decline-reason` | ❌ Drift (extra): also shows the raw gateway error code | Accepted by Vikram Shah (TL): 'support needs the code'; recorded in ledger |

Two of these set up the live sprint: **CHK-9** writes the rule *stock is reserved when a product is
added to the cart* into the ledger, and **CHK-11** records the contract *`POST /payments` returns the
payment status, read by checkout-service*.

## Sprint 8: the live demo

| Step | Story | Owner | What GateMarshal says |
|---|---|---|---|
| 1 | **CHK-15** Show 'Only N left' when stock is low | Rohan Das | ✅ passes |
| 2 | **CHK-14** Speed up add to cart | Kavya Reddy | ❌ rule drift; stock is now reserved at payment instead of add-to-cart, so two customers can buy the last item |
| 3 | **PAY-12** Show payment details on the order confirmation page | Arjun Mehta | ❌ 2 drifts: contract conflict (POST /payments response changed from a status to an object; works for the UI but breaks checkout-service, which still reads the status) and the transaction ID is made from the order number. Developer fixes the contract; tech lead accepts the transaction ID |
| 4 | **CHK-13** Guest checkout with just an email | Rohan Das | ✅ passes (merged first) |
| 5 | **REF-10** Refunds go to store credit on the customer's account | Sneha Pillai | ❌ sibling clash; guest orders (sibling CHK story) have no account, so their refunds have nowhere to go |
| 6 | **REF-11** Email the customer when a refund is approved | Farhan Qureshi | ✅ passes |
| optional | A PR titled *Quick fix* with no story key | — | ❌ Story key missing (merge blocked) |

The three drifts:

1. **Inventory lock (CHK-14).** "Speed up add to cart" asks only for speed. The PR moves the stock
   reservation from add-to-cart to payment. Tests pass and the code is faster, but two customers can
   now buy the last item. GateMarshal points at the CHK-9 rule from sprint 6.
2. **Contract conflict (PAY-12).** To show payment details on the confirmation page, the PR changes
   the `POST /payments` response from a status to an object. The UI works; checkout-service, which
   still reads the status (CHK-11, sprint 7), breaks. Contract tests see a changed field; GateMarshal
   also knows who depends on it and which story agreed it. GateMarshal also finds a second drift:
   the "transaction ID" is the order number with `txn-` in front, not an ID from the payment. On
   stage the developer fixes the contract (adds a new field instead of changing the shape), and
   Vikram Shah (TL) accepts the transaction ID drift ("support finds payments by order number for now"),
   which turns the check green and records the accepted drift in the ledger.
3. **Sibling clash (REF-10, epic CHK-12 Guest checkout).** The checkout squad's CHK-13 lets guests
   order without an account; the refunds squad's REF-10 sends every refund to store credit on the
   customer's account. Each squad reviews only its own service, and both PRs look right. GateMarshal
   reads the whole epic: guest orders have nowhere to be refunded. Whichever PR comes second is blocked.

## With and without GateMarshal

Each service repo gets a second base branch, `demo/without-gatemarshal`, made from `main` before
the live sprint. GateMarshal skips PRs into it (`GATEMARSHAL_IGNORE_BASE_BRANCHES`), and branch
protection requires the GateMarshal check only on `main`. The same live PR is opened into both:

- **Without:** CI and review pass, it merges, and a short script shows the damage: two orders for
  the last item, failed checkouts, or a guest refund with nowhere to go.
- **With:** the PR into `main` is blocked, with the story sentence and the ledger rule next to the code.

## Set up Jira (once)

1. In Jira, create three projects: **Projects → Create project → Scrum → Team-managed**, named
   *Payments* (key `PAY`), *Checkout* (key `CHK`) and *Refunds* (key `REF`). Check the key before
   you confirm. Leave the projects empty.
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
   The script stops if a project is not empty, because the keys must match the branches and PR
   titles. It creates Sprint 1–8 on each board, dated so sprint 8 starts on 4 Jan 2027 (change with
   `--sprint8-start YYYY-MM-DD`): sprints 1–7 closed with their stories Done, sprint 8 active with
   its stories To Do. Jira still shows today as each story's created date; it cannot be back-dated.
5. If it printed *sprints skipped* (no board with sprints), turn sprints on for each project
   (**Project settings → Features → Sprints**, or use a Scrum project), then create only the
   sprints on the existing issues:
   ```
   python scripts/seed_jira.py --sprints-only --dry-run
   python scripts/seed_jira.py --sprints-only
   ```

## Seed the ledger (T34)

The ledger repo (`gatemarshal-ledger`) starts with the rules the services follow after sprint 7:
21 rules in [`ledger_seed.json`](ledger_seed.json). Sprint 1–5 rules come from the baseline read
when GateMarshal was installed; sprint 6–7 rules from the merged PRs. Among them are the two the
live demo needs: `checkout.stock_reserved_at_add_to_cart` (CHK-9, broken by CHK-14) and
`contract.post_payments_returns_status` (CHK-11, binds payment-service and checkout-service, broken
by PAY-12). Each rule finds its code by a snippet, so line numbers always match `main`:

```
python scripts/seed_ledger.py --services-dir <folder with the three service clones> --ledger-dir <gatemarshal-ledger clone>
```

The service clones must be on an up-to-date `main`. The script rebuilds `ledger.json`,
`services/`, `stories/` and `rules/`; it stops if a snippet is missing or found twice. Install the
GateMarshal App on `gatemarshal-ledger` and set `LEDGER_REPO=sudharsan-g/gatemarshal-ledger`.

## Record M1: the first red check (T22)

M1 is a live PR that GateMarshal fails, with a comment naming the drift and the merge blocked. Record
it with **CHK-14** (one rule drift; passes every eval run). PAY-12 stays open for the accept flow.

Before recording:

1. **Require the check.** In GitHub Settings for `checkout-service` (and `refund-service`, for REF-10):
   Branches → the `main` rule → required status checks → add **GateMarshal** next to *Build and test*.
   `payment-service` already has it.
2. **Laptop `.env`:** no `LEDGER_BRANCH` line (the ledger fixes are on `main`), and
   `GATEMARSHAL_DRIFT_ENGINE=claude-code`. Then `git pull` on `main` in `F:\Hackathon\gatemarshal`.
3. **Start GateMarshal** as usual. The startup log should show `Ledger: sudharsan-g/gatemarshal-ledger
   branch main`, `GitHub App authenticated` and `Jira … signed in`.
4. **Start the webhook relay** (`scripts/webhook-relay.sh`, or the same `npx smee-client` command in
   PowerShell) and leave it running.

Record (about 1 minute):

5. In `checkout-service` on GitHub: **Pull requests → New**, base `main`, compare
   `story/checkout-faster-add-to-cart`. Title `CHK-14: Speed up add to cart`, body `Implements CHK-14.`
   Create it.
6. On the PR, wait for the **GateMarshal** check: in progress, then red after about 30 s, titled
   *1 drift from CHK-14*.
7. Show the GateMarshal comment: the CHK-9 rule from sprint 6 (stock is reserved at add-to-cart), the
   story quote and the code line. Then scroll to the merge box: **Merging is blocked**.

Afterwards close the PR without merging; it is opened again on stage.

## PR titles

Open each PR to `main` with its title, so GateMarshal finds the story key:

| Sprint | Repo | Branch | PR title |
|---|---|---|---|
| 6 | `payment-service` | `story/payment-retry-limit` | `PAY-7: Limit payment retries to 3` |
| 6 | `payment-service` | `story/payment-approval-threshold` | `PAY-8: Orders over 50,000 wait for manager approval` |
| 6 | `payment-service` | `story/payment-gateway-backoff` | `PAY-9: Back off on payment gateway timeouts` |
| 6 | `checkout-service` | `story/checkout-awaiting-approval` | `CHK-6: Show 'awaiting approval' for orders over 50,000` |
| 6 | `checkout-service` | `story/checkout-phone-validation` | `CHK-7: Validate customer phone numbers at checkout` |
| 6 | `refund-service` | `story/refund-window-30-days` | `REF-5: Allow refunds within 30 days of the order` |
| 6 | `refund-service` | `story/refund-reason-codes` | `REF-6: Require a reason code for every refund` |
| 6 | `checkout-service` | `story/checkout-stock-reservation` | `CHK-9: Reserve stock when a product is added to the cart` |
| 7 | `checkout-service` | `story/checkout-loyalty-discount` | `CHK-10: Loyalty members get an extra 5% off` |
| 7 | `refund-service` | `story/refund-instant-small` | `REF-8: Approve refunds under 2,000 instantly` |
| 7 | `payment-service` | `story/payment-refund-payout` | `REF-9: Pay out instantly approved refunds at once` |
| 7 | `checkout-service` | `story/checkout-payment-call` | `CHK-11: Checkout charges the order through payment-service` |
| 7 | `payment-service` | `story/payment-faster-checkout` | `PAY-10: Faster checkout for returning customers` |
| 7 | `payment-service` | `story/payment-decline-reason` | `PAY-11: Show the decline reason to the customer` |
| 8 | `checkout-service` | `story/checkout-guest` | `CHK-13: Guest checkout with just an email` |
| 8 | `refund-service` | `story/refund-store-credit` | `REF-10: Refunds go to store credit on the customer's account` |
| 8 | `payment-service` | `story/payment-confirmation-details` | `PAY-12: Show payment details on the order confirmation page` |
| 8 | `checkout-service` | `story/checkout-faster-add-to-cart` | `CHK-14: Speed up add to cart` |
| 8 | `checkout-service` | `story/checkout-low-stock-hint` | `CHK-15: Show 'Only N left' when stock is low` |
| 8 | `refund-service` | `story/refund-approved-email` | `REF-11: Email the customer when a refund is approved` |

**Merge sprints 6–7 into `main` before the live sprint, in this order.** The branches are stacked,
each built on the one before it, so a PR from a later branch also contains the earlier stories
until those are merged. Where a story has a `--fix` branch, open the PR from the story branch (to
show the drift), push or switch to the `--fix` branch, then merge.

| Repo | Merge in this order |
|---|---|
| `payment-service` | PAY-7 `story/payment-retry-limit` → PAY-8 `story/payment-approval-threshold` → PAY-9 `story/payment-gateway-backoff--fix` → REF-9 `story/payment-refund-payout--fix` → PAY-10 `story/payment-faster-checkout--fix` → PAY-11 `story/payment-decline-reason` (drift accepted by the tech lead) |
| `checkout-service` | CHK-6 `story/checkout-awaiting-approval` → CHK-7 `story/checkout-phone-validation` → CHK-10 `story/checkout-loyalty-discount--fix` → CHK-9 `story/checkout-stock-reservation` → CHK-11 `story/checkout-payment-call` |
| `refund-service` | REF-5 `story/refund-window-30-days` → REF-6 `story/refund-reason-codes` → REF-8 `story/refund-instant-small` |

CHK-9 is a sprint 6 story but its branch sits on top of CHK-10's, so CHK-10 merges first.

Then, in each service repo, make the "without" branch from `main` and push it:

```
git checkout main && git pull
git checkout -b demo/without-gatemarshal && git push -u origin demo/without-gatemarshal
```

**Live sprint 8.** Open each live PR into `main` (GateMarshal checks it) and the same branch into
`demo/without-gatemarshal` (nothing checks it). The fixes shown on stage are on
`story/checkout-faster-add-to-cart--fix` (CHK-14) and `story/payment-confirmation-details--fix`
(PAY-12). The scripts in [`damage/`](damage/README.md) show what each merged drift breaks.
