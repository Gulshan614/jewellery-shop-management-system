#!/bin/sh
# Local Mac sandbox only. Never run the personal UPI launcher here.
set -eu
cd "$(dirname "$0")/.."
umask 077
dir=.local/payment-gateway
if [ ! -s "$dir/jms-gateway.properties" ] || [ ! -f "$dir/upi-gateway/vendor/autoload.php" ]; then
  echo 'Prepare the local sandbox first (docs/PAYMENT-GATEWAY-SANDBOX.md).' >&2
  exit 1
fi
export NO_PROXY=127.0.0.1,localhost no_proxy=127.0.0.1,localhost
start_local() {
  port=$1
  script=$2
  probe=$3
  if ! curl -s --max-time 3 -o /dev/null "http://127.0.0.1:$port$probe"; then
    nohup sh "$script" </dev/null >"$dir/server-$port.log" 2>&1 &
    pid=$!
    n=0
    until curl -s --max-time 3 -o /dev/null "http://127.0.0.1:$port$probe"; do
      if ! kill -0 "$pid" 2>/dev/null || [ "$n" -ge 90 ]; then
        echo "Sandbox startup failed. Check private log server-$port.log." >&2
        exit 1
      fi
      n=$((n+1))
      sleep 1
    done
  fi
}
start_local 8090 scripts/run-gateway-sandbox.sh /
start_local 8081 scripts/run-jms-gateway-sandbox.sh /gateway.html
if [ "$#" -eq 0 ]; then set -- 1.94 1; fi
exec python3 -B scripts/verify-gateway-sandbox.py --auto "$@"
