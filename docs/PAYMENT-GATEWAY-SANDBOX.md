# UPI gateway sandbox integration

This guide is **sandbox only** and disabled by default. It does not transfer
money, enable live collections, or implement bank refunds. Do not turn it on in
`Jewellery_Shop` or in a QA/production database that contains real accounting.

## Counter workflow

On the saved sandbox desk, search by mobile first. For a new customer,
choose **Add customer**, enter a name, ten-digit mobile, email and address,
then **Save customer**. Use fictional data only.

1. Choose **Create order** on the matching customer. Each order entry supports
   one in-stock product and a quantity. A fresh demo catalog includes a ring.
2. Enter quantity and discount. **Review total** uses Order pricing, including
   weight, current metal rate, making charges and tax. Then click **Create order**.
3. Click **Confirm & bill** or **Generate invoice** and accept the prompt.
4. Select **Collect** and reduce the amount for an instalment. Check the
   projected balance, then **Create checkout** and **Open secure checkout**.
5. After confirmation, check **Payment history** and **Download invoice**.
   The printable HTML file reflects the balance at download time. Use the
   browser print dialog to save a PDF.

With Playwright available to Node and Google Chrome installed, run
`node scripts/test-payment-desk.cjs` to exercise this workflow. Each run
adds a fictional customer, invoice and partial payment in the saved sandbox.

## Customer checkout

After preparing the sandbox, start `sh scripts/run-gateway-sandbox.sh` and
`sh scripts/run-payment-desk.sh` in separate terminals. Open
[Payment desk](http://127.0.0.1:8084/gateway.html), search for a customer,
select a bill and open its pending checkout or create one for the amount due
or an instalment. Follow **Open secure checkout** to the customer page.

The local Laravel router in `scripts/customer-checkout/` supplies a test-only
view. The QR encodes plain text including the order, amount and synthetic UTR.
Use a QR reader or select a demo app button to fill the test reference. No
wallet launches and no bank transfer takes place. Submit the 12 digits to
see verification and a receipt. Three mismatches fail this attempt.
The gateway records the simulated result. The scheduler can settle a missed callback with the desk closed. See [review notes](PAYMENT-REVIEW.md). Avoid paying again.
The original simulator remains available via `?simulator=1` on the checkout URL.

Run `python3 -B scripts/test-customer-checkout.py` with both servers running
to create a fictional customer and check two instalments, a mismatched
reference, repeated submission, and automatic order and invoice updates.

## Architecture and pinned dependency

JMS calls the separately running `mynkdev-21/upi-gateway` Laravel app. The reviewed
upstream version is `1c221cfcd2cad3d638b6ecb34574446ff26bb274` (MIT license).
Upstream source stays outside tracked JMS source under the ignored
`.local/payment-gateway/upi-gateway/` folder. Its license must remain with it.
PHP is not embedded in Spring Boot. Gateway API credentials and the independent
webhook signing secret remain backend-only.

The local acceptance fixture uses upstream's SQLite **testing** environment;
this is not a production hosting configuration. JMS uses isolated H2 in-memory
data. Production upstream deployment requires its documented MySQL/HTTPS setup.

## Prepare and run (macOS/Homebrew)

Use PHP 8.4. The upstream bundled Laravel dependencies failed on PHP 8.6 during
this verification; simply having PHP 8.2+ does not prove runtime compatibility.
The pinned source includes its vendor dependencies, so Composer was not needed
for the verified local run.

```sh
brew install php@8.4
python3 scripts/prepare-gateway-sandbox.py
```

Run these in two project-root terminals:

```sh
sh scripts/run-gateway-sandbox.sh
```

```sh
sh scripts/run-jms-gateway-sandbox.sh
```

- Gateway: `http://127.0.0.1:8090` (sandbox checkout UI)
- Temporary test desk on `http://127.0.0.1:8081/gateway.html` uses in-memory H2.
  Restart it after adding Java endpoints. Restarting clears its disposable test bills.
- Saved sandbox desk on `http://127.0.0.1:8084/gateway.html` uses a separate
  local H2 file. Use this for returning customers. Only automated tests need 8081.
- Local demo login: `sandbox-admin@example.test` / `Sandbox-only-password-123`
- Normal `./mvnw spring-boot:run` keeps the gateway disabled.
- Gateway acceptance-test data remains in its
  separate SQLite file. No provider account or real UPI ID is configured.
- The `gateway-sandbox` profile lives on the **test classpath**, so its H2 and
  demo password are not packaged into the production JAR.
- Private `.env` and JMS gateway settings are generated in the ignored folder.

The preparation helper preserves existing settings. Do not regenerate credentials
while a JMS instance is running. Copy settings only through private local files.
The helper intentionally refuses to use a production gateway database.

## Staff API

Authenticate with `POST /api/auth/login`, then use `Authorization: Bearer <token>`.
Create an Order and a GENERATED Billing invoice using the existing APIs first.

`POST /api/payment-gateway/sandbox/sessions` (ADMIN or SALES_STAFF):

```json
{
  "requestId": "94166d91-7275-4b22-ab8b-d2c426f18d31",
  "orderId": 1,
  "amount": 103.00
}
```

The amount must be INR 1–100000 with at most two fractional digits and cannot
exceed the invoice's outstanding balance. Partial payments are supported. The
backend fixes the method to UPI and obtains `createdBy` from authentication.
Keep the same requestId for retries of the same payment; use a new UUID only
for a genuinely new collection. Reusing an ID with a changed order, amount or
recorder is rejected.

Response fields: `requestId`, `paymentId`, `gatewayOrderId`, `paymentUrl`,
`gatewayStatus`, `paymentStatus`, `expiresAt`, `test: true`. Open `paymentUrl`
to use the upstream sandbox checkout. It simulates payment outcomes; no banking
app or money transfer is involved.

- `GET /api/payment-gateway/sandbox/sessions/{requestId}` reads local state.
- `POST /api/payment-gateway/sandbox/sessions/{requestId}/reconcile` fetches
  authenticated upstream state and applies it safely.
- A background job retries unresolved sessions and locally failed inbox events
  on a 60-second schedule. Expired sessions are checked at five-minute intervals. Manual reconciliation is useful for a local demo.
- Existing `/api/payments` responses include `test: true` for gateway sandbox
  payments. Manual/CASH payments return `test: false`.

## Webhook contract

`POST /api/payment-gateway/sandbox/webhook` accepts signed events without JWT. See the [public route list](PAYMENT-REVIEW.md).
It requires the timestamped HMAC signature from the sandbox gateway:

```text
X-Signature: t=<unix-seconds>,v1=<hex-HMAC-SHA256>
signed input = timestamp + "." + exact raw request bytes
```

JMS checks signature (constant-time), five-minute timestamp tolerance, body size,
event ID/sequence, sandbox environment, test flag, amount, INR currency, client
reference, gateway ID and checkout origin/path. Paid results must have
`verified_by: sandbox`. Live credentials, events and cross-host checkout URLs
are rejected.

Inbox events are saved before local accounting processing. Duplicate events
have no repeated effects; reused IDs with different payloads are rejected.
Payment/Invoice/Order changes and marking the event processed share a transaction.
An Order failure rolls those changes back but leaves the saved event pending for
retry. A 200 webhook response means **durably received**, not necessarily already
applied to accounting. Inspect `gateway_webhook_events.processed`, `attempts`,
`last_error` and `next_try` for local retry evidence. Scheduler retries are bounded
per run and failed events receive backoff up to one hour.

Gateway expiry does not immediately release the invoice reservation: a valid
late-paid event may follow. Failed sandbox payments release their reservation.
Newer event sequences prevent older events reverting accounting. Scheduled
status lookup detects missed webhook deliveries. Scheduled updates use the system audit actor. The background test polls JMS without submitting reconciliation requests.

## Local delivery limitation

The upstream SafeUrl validator intentionally blocks localhost/private-IP webhook
URLs. This integration does **not** disable or modify those protections.

The automated acceptance test uses the real Laravel HTTP API and checkout,
invokes the upstream sandbox simulator, and passes its actual outbox body and
signature into JMS. The HTTP smoke script sends that same upstream-signed payload
over local HTTP to JMS. Neither claims the production gateway queue successfully
reached a public webhook URL.

For full external queue delivery later, configure a public HTTPS callback
forwarding to the exact JMS webhook route and use separate sandbox settings in
the merchant dashboard. Validate receipt before treating public webhook delivery
as verified. Live rollout, public forwarding and refund payout remain separate work.

## Manual endpoints and refunds

`/api/payments/{id}/confirm`, `/fail`, `/cancel` and `/refund` reject gateway-managed
payments. Existing manual payment behavior is preserved. The gateway has no
merchant refund API at the pinned version; no sandbox refund claims to return
money. A proper refund adapter and independent refund state machine are required
before any live refund integration.

## Verification

Standard tests (no PHP server required):

```sh
./mvnw clean verify
```

With the gateway server running and fixture prepared:

```sh
./mvnw clean verify -Djms.gateway.acceptance=true
```

Optional PHP path override: `-Djms.gateway.php=/path/to/php8.4`.
The real-Laravel tests are opt-in. HTTP fixture tests cover idempotency, upstream
write followed by an error response, invalid signatures, tampering, stale events,
amount/environment mismatches, permissions, failed/expired states, duplicate and
out-of-order events, and persistent retry after Order failure. An HTTP fixture
is not evidence about upstream provider/bank behavior.

The primary Payment code remains on its original branch; these changes
are on `feature/payment-gateway-integration`. No main merge or automatic push.

## Additional verification

Use `./mvnw verify -Djms.gateway.mysql=true` to run the gateway HTTP fixture suite
against a fresh randomly named local MySQL schema. It needs local schema creation
permissions and leaves an empty scratch schema. See the [handover](PAYMENT-GATEWAY-HANDOVER.md)
for live configuration and the remaining external acceptance steps.

## Automatic installment demo

Once the local Mac sandbox is prepared, run from the repository root.
The launcher starts missing loopback services and leaves them running.
Use only the isolated demo configuration described above.

```sh
sh scripts/auto-sandbox.sh
sh scripts/auto-sandbox.sh 9708.74 3250.50 2500
sh scripts/auto-sandbox.sh 100
```

The first argument is the subtotal before 3% tax. Later arguments are installments.
Any positive remainder is collected as the last installment. Each payment must
be INR 1 through 100000. With no arguments the example is INR 2 split into two.
The third example collects INR 103 in one payment.

Each run creates fresh test data, renders the hosted checkout, simulates success
with the upstream testing fixture and relays its signed event twice locally.
It checks the ledger and both statuses after each installment. Private JSON
reports are saved under .local/payment-gateway. This simulator never calls the
manual confirmation endpoint and does not test public webhook delivery.
