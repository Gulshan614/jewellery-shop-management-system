> **Current review** — See [Payment integration](PAYMENT-REVIEW.md) for current checks and release blockers. The December 15 results below are historical.

# JMS payment gateway | QA release candidate | 15 December 2026

**Release decision** — Ready for isolated QA. Live collections are disabled. A real merchant transaction, settlement and public webhook delivery have not been verified. This package contains the JMS backend. The hosted checkout runs separately.

## What was verified

- Full Maven verification on 15 December ran 283 tests with zero failures, errors or skips. This includes 19 gateway tests on isolated MySQL, 19 on H2, six configuration tests, four Laravel sandbox tests and three live-mode contract tests with a mocked client. The remaining tests cover existing JMS behavior.
- 70 local HTTP checks passed. The local runner forwarded signed Laravel sandbox events. A public gateway queue did not deliver these events.
- The executable archive was checked for the gateway classes and exclusion of local settings, demo configuration and H2. Avoid distributing the target directory, local environment files, logs or an older JAR.
- No QA sign-off or bank settlement is implied.

## Deployment prerequisites

1. Deploy the separate [UPI gateway source](https://github.com/mynkdev-21/upi-gateway/tree/1c221cfcd2cad3d638b6ecb34574446ff26bb274) following its VPS guide with its own database, stable HTTPS origin, scheduler and queue worker. Serve only its public directory. Retain the MIT license. Keep the testing fixture off this server.
2. Plan a database backup and rehearse on a disposable copy before deploying JMS. Review the Hibernate schema update. Existing payments need gateway_managed default false and nullable gateway_mode. New tables are gateway_payment_attempts and gateway_webhook_events. Confirm the payload column is LONGTEXT, even on a database previously created by a sandbox build. Verify old payments still have gateway_managed=false. Never use a development database as the live catalog.
3. Use Java 21 or compatible runtime and MySQL. Configure DB_URL, DB_USERNAME, DB_PASSWORD, JWT_SECRET (Base64 of at least 32 random bytes), JWT_EXPIRATION in milliseconds and CORS_ALLOWED_ORIGINS. For first startup without an admin, set INITIAL_ADMIN_NAME, INITIAL_ADMIN_EMAIL and INITIAL_ADMIN_PASSWORD privately. The JAR has no local overrides.
4. Inject the following properties with an external protected configuration file or secrets manager. Keep the file outside source control. Start the packaged application with
   `java -jar jms.jar --spring.config.additional-location=file:/secure/jms.properties`.
   Use an HTTPS reverse proxy for JMS. Do not expose a test server or demo credentials.

| Property | Isolated QA | Live candidate |
|---|---|---|
| payment.gateway.enabled | true for QA | false until activation approval |
| payment.gateway.mode | sandbox | live |
| payment.gateway.base-url | HTTPS gateway origin | HTTPS gateway origin |
| payment.gateway.api-key | sandbox merchant key | live merchant key |
| payment.gateway.api-secret | sandbox API secret | live API secret |
| payment.gateway.webhook-secret | separate sandbox signing secret | separate live signing secret |
| payment.gateway.account-id | omit | numeric hosted PG account ID in the gateway |
| payment.gateway.live-catalog | omit | exact JMS MySQL catalog name |

QA requires an isolated JMS MySQL catalog beginning with jms_gateway_sandbox. Use a database user scoped to that catalog. Live mode rejects that prefix. Never switch an existing catalog between modes. Keep the same merchant, account and gateway origin while sessions are outstanding.

## Staff workflow

Use POST /api/auth/login and keep the JWT in memory. Staff requests require a Bearer token with ADMIN or SALES_STAFF. In the paths below replace MODE with sandbox or live. The gateway credentials stay on the backend.

1. Create the customer, order and GENERATED invoice. Use the internal numeric order ID.
2. POST /api/payment-gateway/MODE/sessions with a fresh requestId per collection. For example, for an invoice with at least INR 103 due, substitute the actual order ID in this request.

```json
{"requestId":"13b364cf-1081-4e1e-82be-455830057ab5","orderId":123,"amount":103.00}
```

3. Save requestId and paymentId. Open paymentUrl for the customer. Retry the same UUID and exact details after a timeout. A new ID can start another collection. The requestId is also the JMS externalReference for gateway sessions. It is not a bank UTR.
4. GET /api/payment-gateway/MODE/sessions/{requestId} to display paymentStatus. Never mark a sale paid based on the browser return. POST /api/payment-gateway/MODE/sessions/{requestId}/reconcile for an immediate authenticated lookup. Check invoice and order totals separately for split payments.
5. ADMIN can inspect GET /api/payment-gateway/MODE/sessions/unresolved?page=0 in pages of 50. Review CREATING, pending, review and expired sessions. The scheduler polls in batches of 20. Escalate repeated errors or aging sessions. Expired sessions keep the reservation because late success can arrive. There is no automatic release. Do not collect again without resolving the original payment.

## Activation checklist

- Confirm the merchant has an approved production hosted PhonePe PG or Paytm PG account configured in Laravel. Verify its account ID and payee in the merchant dashboard. The order response does not identify the selected account. Confirm this independently before activation.
- Configure the matching public HTTPS POST /api/payment-gateway/MODE/webhook in each merchant environment. Preserve the raw body and X-Signature header. Keep clocks synchronized and limit requests to 32 KiB at the edge. Verify delivery on public sandbox infrastructure, including duplicate delivery and an outage followed by retry.
- A successful live webhook acknowledges the inbox. JMS then checks the merchant API independently before settlement. Confirm that only provider-verified paid results settle and that manual overrides remain in review. Check gateway_webhook_events for unprocessed rows and rising attempts. Restrict access and retention of payloads because customer data may be present.
- With merchant approval, enable live mode for controlled acceptance. Verify a permitted payment against the provider dashboard, bank settlement, JMS payment, invoice and order. Test recovery after a missed callback. Release to users only after reconciliation and approval.
- This gateway version exposes no merchant refund endpoint. Manual JMS refund, cancellation, failure and confirmation are blocked on managed payments. Agree a separate provider refund and accounting process before launch. Do not promise automated payouts.
- To pause new collections, block POST sessions at the proxy while keeping status lookup, signed callbacks and reconciliation running. Resolve pending payments before changing accounts or disabling the integration. Disabling the feature stops background processing.
