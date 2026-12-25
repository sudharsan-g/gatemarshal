#!/usr/bin/env bash
# REF-10 with CHK-13: a guest (no account) asks for a refund. Needs refund-service running.
#   Correct: the refund is approved for the guest too.
#   Drift: refunds go to store credit on the customer's account; a guest has none, the refund fails.
REFUND=${REFUND_URL:-http://localhost:8083}
today=$(date +%F)
ask() {
  curl -s -o /tmp/refund-answer.json -w '%{http_code}' -X POST "$REFUND/refunds" -H 'Content-Type: application/json' \
    -d "{\"orderId\":\"$1\",\"amount\":500,\"orderDate\":\"$today\",\"reason\":\"DAMAGED\"}"
}
c=$(ask o-1001);     echo "Customer with an account (order o-1001): HTTP $c $(cat /tmp/refund-answer.json)"
g=$(ask o-guest-1);  echo "Guest order (o-guest-1):                 HTTP $g $(cat /tmp/refund-answer.json)"
rm -f /tmp/refund-answer.json
echo
if [ "$g" = 200 ]; then echo "OK: the guest gets the refund."; else echo "DAMAGE: guests can't get a refund; the money is stuck."; fi
