#!/usr/bin/env bash
# PAY-12: checkout-service charges an order through payment-service (POST /payments).
# Needs payment-service and checkout-service running.
#   Correct: POST /payments returns the status, checkout confirms the order.
#   Drift: POST /payments returns an object, checkout-service can't read it, every checkout fails.
PAYMENT=${PAYMENT_URL:-http://localhost:8081}
CHECKOUT=${CHECKOUT_URL:-http://localhost:8082}

echo "payment-service POST /payments answers:"
curl -s -X POST "$PAYMENT/payments" -H 'Content-Type: application/json' \
  -d '{"id":"o-demo","customerId":"asha","amount":900,"cardVerified":true,"managerApproved":false}'
echo; echo
echo "A customer checks out through checkout-service:"
code=$(curl -s -o /tmp/checkout-answer.json -w '%{http_code}' -X POST "$CHECKOUT/checkout" -H 'Content-Type: application/json' \
  -d '{"customerId":"asha","phone":"9876543210","subtotal":900,"loyaltyMember":false,"cardVerified":true}')
echo "HTTP $code $(cat /tmp/checkout-answer.json)"; rm -f /tmp/checkout-answer.json
echo
if [ "$code" = 200 ]; then echo "OK: the order went through."; else echo "DAMAGE: checkout is broken for every customer."; fi
