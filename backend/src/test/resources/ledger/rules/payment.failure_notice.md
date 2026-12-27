# payment.failure_notice

**Current rule** (current, from [[PAY-11]]): After the last failed attempt the customer is told the payment failed, why in plain words (declined, timeout or verification needed), and the gateway's error code for support.

- Service: [[payment-service]]
- Code: [`src/main/java/com/shopflow/payment/PaymentService.java` lines 58-61](https://github.com/sudharsan-g/payment-service/blob/758c57390428fbad4fc10501599cd8f9683ef082/src/main/java/com/shopflow/payment/PaymentService.java#L58-L61)
- Recorded from: a merged PR checked by GateMarshal

```java
    String failureMessage(Order order, FailureReason reason) {
        String code = gateway.lastErrorCode(order.id());
        return code == null ? reason.message() : reason.message() + " (gateway code: " + code + ")";
    }
```

## Timeline

- Sprint 6, [[PAY-7]] (superseded): After the last failed attempt the customer is told the payment failed.
- Sprint 7, [[PAY-11]] (current): After the last failed attempt the customer is told the payment failed, why in plain words (declined, timeout or verification needed), and the gateway's error code for support.

## Accepted drift

[[PAY-11]]: The notice also shows the gateway's error code, which the story did not ask for. Accepted by Vikram Shah (TL): "Support needs the gateway code to look the case up."
