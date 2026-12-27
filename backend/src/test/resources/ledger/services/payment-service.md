# payment-service

Takes card payments for orders, retries failed charges, holds big orders for manager approval and pays out approved refunds.

- Squad: Payments · Tech lead: Vikram Shah
- Baseline: GateMarshal was installed at the start of sprint 6. Rules from sprints 1-5 were read from the code on that day (T39 baseline) and confirmed by each squad's tech lead.
- Ledger built from main at `758c573`

## Current rules

- [[payment.charge_confirmed_order]]: A confirmed order is charged through the payment gateway; the payment is PAID when the charge goes through.
- [[payment.verified_card_only]]: A card that is not verified is never charged; until it is, the payment is VERIFICATION_REQUIRED. A returning customer (3 or more paid orders) paying with a saved card verified on an earlier order counts as verified.
- [[payment.max_attempts]]: A failed payment is tried at most 3 times in total, gateway timeouts included.
- [[payment.timeout_backoff]]: When the gateway times out, the next attempt waits: 1 second, then double each time.
- [[payment.failure_notice]]: After the last failed attempt the customer is told the payment failed, why in plain words (declined, timeout or verification needed), and the gateway's error code for support.
- [[payment.manager_approval_over_50000]]: An order over 50,000 is not charged until a manager approves it; until then the payment is AWAITING_APPROVAL. Orders of 50,000 or less are charged as before.
- [[payment.refund_payout]]: A refund that refund-service approved instantly (under 2,000) is paid back to the customer's card at once; every other refund is paid out only after a manager approves it.
- [[contract.post_payments_returns_status]]: Contract between checkout-service and payment-service: POST /payments takes the order and returns only the payment status as a plain value (PAID, PAYMENT_FAILED, VERIFICATION_REQUIRED or AWAITING_APPROVAL). checkout-service reads the response body as that status; changing the response shape breaks checkout.
- [[refund.instant_under_2000]]: A refund under 2,000 that passes the reason and 30-day checks is approved at once (APPROVED_INSTANT), with no manager review.

## Story history

- Sprint 1: [[PAY-1]] Take card payments for confirmed orders
- Sprint 2: [[PAY-3]] Charge only verified cards
- Sprint 4: [[PAY-4]] Retry failed charges
- Sprint 6: [[PAY-7]] Limit payment retries to 3
- Sprint 6: [[PAY-8]] Orders over 50,000 wait for manager approval
- Sprint 6: [[PAY-9]] Back off on payment gateway timeouts
- Sprint 7: [[PAY-10]] Faster checkout for returning customers
- Sprint 7: [[PAY-11]] Show the decline reason to the customer
- Sprint 7: [[REF-9]] Pay out instantly approved refunds at once
