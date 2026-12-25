# Damage scripts (with vs without GateMarshal)

Each script shows what one live-sprint drift does once it is merged without GateMarshal. Run the
services from the `demo/without-gatemarshal` branch (drift merged) and from `main` (drift blocked),
and run the script against each.

| Script | Drift | Services it needs |
|---|---|---|
| `oversell.sh` | CHK-14 stock taken at payment | checkout-service |
| `contract.sh` | PAY-12 `POST /payments` response changed | payment-service and checkout-service |
| `guest-refund.sh` | REF-10 refunds need an account (with CHK-13 guests) | refund-service |

Start the services on these ports (GateMarshal itself uses 8080):

```
mvn spring-boot:run -Dspring-boot.run.arguments=--server.port=8081   # payment-service
mvn spring-boot:run -Dspring-boot.run.arguments=--server.port=8082   # checkout-service
mvn spring-boot:run -Dspring-boot.run.arguments=--server.port=8083   # refund-service
```

Restart checkout-service between runs of `oversell.sh`: the stock is kept in memory.
Override the addresses with `PAYMENT_URL`, `CHECKOUT_URL` and `REFUND_URL`. On Windows, run them in Git Bash.
