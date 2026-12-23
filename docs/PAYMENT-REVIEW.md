# Payment integration review

See [staging and verification](PAYMENT-DEPLOYMENT.md). Depends on Billing PR #3. Order and Customer come from main. Payment uses
OrderService.updatePaymentStatus and skips repeated states. A confirmed order
supplies prices and customer details to Billing through `{"orderId":123}`.
A second active invoice returns 409. Payment history excludes pending amounts
from received totals. Full refunds require ADMIN. Order rules are unchanged.

## Review blockers

- A signed webhook can be accepted before JMS accounting commits. The scheduled
  job can query the provider. Neither has a logged-in actor for OrderService.currentUser().
  A transition requiring that actor rolls back, preserving pending payment and
  retryable event state. Keep the sandbox desk signed in for authenticated
  reconciliation. If interrupted, reopen the pending checkout and use **Check
  gateway now**. Do not pay again. The Order owner needs to define a supported
  audit path for background updates. No synthetic login is used.
- PAID to PARTIALLY_PAID is prohibited. This includes refunding one of several
  instalments on a settled bill when other funds remain. The transaction rolls
  back until Order defines this rule. A full single-payment refund is covered.

## Public routes and settings

- POST `/api/payment-gateway/sandbox/webhook` and `/api/payment-gateway/live/webhook`
  use signature verification. Only the configured mode is active.
- POST `/api/personal-upi/status` is for the optional personal UPI flow.
- GET `/personal-upi.html`, `/gateway.html`, `/personal-qr.js`. Desk data and
  payment actions require authentication. The vendored QR Code Generator for
  JavaScript by Kazuhiko Arase uses the [MIT license](QR-LICENSE.txt).

Gateway settings are `payment.gateway.enabled`, `payment.gateway.mode`,
`payment.gateway.base-url`, `payment.gateway.account-id`, `payment.gateway.live-catalog`,
`payment.gateway.api-key`, `payment.gateway.api-secret`, `payment.gateway.webhook-secret`
and `payment.gateway.reconcile-delay-ms`. Personal UPI uses
`payment.personal-upi.enabled` and `payment.personal-upi.receiver-file`.
Both integrations default to disabled. Keep private values outside Git.

## Reproduce

Use JDK 21 and `./mvnw test` for H2 without MySQL or Kafka.
Run `./mvnw test -Dtest=GatewayLiveContractTest -Djms.gateway.live.contract=true`
for mocked provider responses. For the local Laravel sandbox, follow
[setup](PAYMENT-GATEWAY-SANDBOX.md) and use
`./mvnw test -Dtest=GatewayLaravelSandboxTest -Djms.gateway.acceptance=true`.
Use port 8081 for disposable HTTP and Postman checks. Port 8084 uses a separate
H2 file named jms_gateway_sandbox_desk_v2. It does not automatically migrate older files.
The demo launcher seeds only a fresh isolated catalog and mocks Kafka delivery.
A local test does not establish live settlement or public webhook delivery.
