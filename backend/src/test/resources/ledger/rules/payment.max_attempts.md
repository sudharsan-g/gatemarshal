# payment.max_attempts

**Current rule** (current, from [[PAY-9]]): A failed payment is tried at most 3 times in total, gateway timeouts included.

- Service: [[payment-service]]
- Code: [`src/main/java/com/shopflow/payment/PaymentService.java` lines 11-11](https://github.com/sudharsan-g/payment-service/blob/758c57390428fbad4fc10501599cd8f9683ef082/src/main/java/com/shopflow/payment/PaymentService.java#L11)
- Recorded from: a merged PR checked by GateMarshal

```java
    static final int MAX_ATTEMPTS = 3;
```

## Timeline

- Sprint 4, [[PAY-4]] (superseded): A failed charge is tried again, up to 5 attempts in total; if all fail the payment is FAILED.
- Sprint 6, [[PAY-7]] (superseded): A failed payment is tried at most 3 times in total.
- Sprint 6, [[PAY-9]] (current): A failed payment is tried at most 3 times in total, gateway timeouts included.
