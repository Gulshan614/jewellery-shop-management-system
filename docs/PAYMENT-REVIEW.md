# Payment integration review

See [staging and verification](PAYMENT-DEPLOYMENT.md). Includes Billing #3 on top of main after the Order #24 merge. Payment uses
OrderService.updatePaymentStatus and skips repeated states. A confirmed order
supplies prices and customer details to Billing through `{"orderId":123}`.
A second active invoice returns 409. Payment history excludes pending amounts
from received totals. Full refunds require ADMIN. Order rules are unchanged.

## Accounting and audit

Signed callbacks and scheduled lookups use OrderService.updatePaymentStatusFromSystem
with the fixed audit actor `system:payment-gateway`. Authenticated desk actions keep the
staff identity. No client parameter selects the actor. A retry retains unresolved events.
A webhook acknowledgment alone does not authorize another collection.

Admin partial refunds on eligible receipts reopen the invoice and move PAID to
PARTIALLY_PAID. A subsequent payment can close the balance. REFUNDED remains
terminal. The desk and receipt show no collectible balance on a fully refunded order.
Gateway-managed payments cannot be refunded through the manual refund API.
No live provider refund or bank transfer is performed.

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
