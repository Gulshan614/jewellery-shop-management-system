#!/bin/sh
# Loopback only; upstream database is an automated acceptance-test fixture.
set -eu
cd "$(dirname "$0")/../.local/payment-gateway/upi-gateway"
exec /opt/homebrew/opt/php@8.4/bin/php -S 127.0.0.1:8090 -t public vendor/laravel/framework/src/Illuminate/Foundation/resources/server.php
