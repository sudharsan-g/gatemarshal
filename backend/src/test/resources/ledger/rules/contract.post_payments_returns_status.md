# contract.post_payments_returns_status

**Current rule** (current, from [[CHK-11]]): Contract between checkout-service and payment-service: POST /payments takes the order and returns only the payment status as a plain value (PAID, PAYMENT_FAILED, VERIFICATION_REQUIRED or AWAITING_APPROVAL). checkout-service reads the response body as that status; changing the response shape breaks checkout.

- Service: [[payment-service]], binds [[checkout-service]]
- Code: [`src/main/java/com/shopflow/payment/PaymentController.java` lines 18-21](https://github.com/sudharsan-g/payment-service/blob/758c57390428fbad4fc10501599cd8f9683ef082/src/main/java/com/shopflow/payment/PaymentController.java#L18-L21)
- Recorded from: a merged PR checked by GateMarshal

```java
    @PostMapping
    public PaymentStatus pay(@RequestBody Order order) {
        return payments.pay(order);
    }
```

## Timeline

- Sprint 7, [[CHK-11]] (current): Contract between checkout-service and payment-service: POST /payments takes the order and returns only the payment status as a plain value (PAID, PAYMENT_FAILED, VERIFICATION_REQUIRED or AWAITING_APPROVAL). checkout-service reads the response body as that status; changing the response shape breaks checkout.
