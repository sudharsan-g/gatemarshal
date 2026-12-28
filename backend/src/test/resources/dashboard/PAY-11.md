# PAY-11: Show the decline reason to the customer

- Service: [[payment-service]] · Epic: PAY-5
- Sprint 7 · Done · Accepted by Vikram Shah (TL): 'support needs the code'; recorded in ledger
- Pull request: [#9](https://github.com/sudharsan-g/payment-service/pull/9)

## Rules

- [[payment.failure_notice]]

## Story

Owner: Arjun Mehta (Developer, Payments squad). Reporter: Ananya Rao (Product Owner).
Customers whose payment fails don't know what to do next.
Rules:
- The failure notice says why the payment failed: declined, timeout or verification needed.
- The reason is in plain words the customer understands.
