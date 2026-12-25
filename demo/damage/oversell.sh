#!/usr/bin/env bash
# CHK-14: two customers try to buy the last lamp. Needs checkout-service running.
#   Correct (stock reserved at add-to-cart): the second customer gets OUT_OF_STOCK; one order.
#   Drift (stock taken at payment): both buy it; two orders for one lamp.
CHECKOUT=${CHECKOUT_URL:-http://localhost:8082}
post() { curl -s -X POST "$CHECKOUT$1" -H 'Content-Type: application/json' ${2:+-d "$2"}; }
status() { sed -E 's/.*"status":"([A-Z_]+)".*/\1/'; }

echo "LAMP-01 has 1 in stock."
a=$(post /cart/asha/items '{"sku":"LAMP-01","quantity":1}' | status); echo "Asha adds it to her cart:  $a"
b=$(post /cart/ben/items '{"sku":"LAMP-01","quantity":1}' | status);  echo "Ben adds it to his cart:   $b"
a=$(post /cart/asha/purchase | status); echo "Asha pays:                 $a"
b=$(post /cart/ben/purchase | status);  echo "Ben pays:                  $b"
echo
if [ "$a" = PURCHASED ] && [ "$b" = PURCHASED ]; then
  echo "DAMAGE: 2 orders for 1 lamp. One customer will get a cancellation."
else
  echo "OK: the lamp was sold once."
fi
