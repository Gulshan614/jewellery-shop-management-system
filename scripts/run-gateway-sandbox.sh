#!/bin/sh
# Loopback only. No changes to the pinned Laravel source tree.
set -eu
cd "$(dirname "$0")/.."
router="$PWD/scripts/customer-checkout/router.php"
cd .local/payment-gateway/upi-gateway
exec /opt/homebrew/opt/php@8.4/bin/php -S 127.0.0.1:8090 -t public "$router"
