# JMS technical audit and release gates

Reviewed the backend and its static payment pages on the Payment branch. The tested
application revision is a88ce5e7a5df. It includes main 27a756f, Billing fdb29aa
and Order 9175732. Payment approval and a build from the final merged Payment revision are pending.

| Area | Evidence | Remaining owner action |
|---|---|---|
| Authentication, employee roles, audit | Anonymous pending API returned 401. Sales confirmation, refund denial and admin refund passed. Verified background audit against MySQL. | Operations supplies private keys, TLS and approved origins. |
| Customer and desk | Chrome created a customer, confirmed an order, collected a partial receipt, searched by phone and downloaded the revised invoice. | QA checks the required frontend scope and customer records on staging. |
| Product, rates, inventory | Real product, K22 price and stock used in test. Kafka published and consumed confirmation and cancellation. Stock returned once. | InventoryService.createInventory has a TODO for product existence. Inventory and Product owners should confirm the intended rule and test unknown IDs. |
| Billing and Order | Duplicate active invoice, cancellation rollback, partial refund and re-collection covered. | Inspect any existing active invoice backfill before migration. |
| Payment | Six competing reservations on a single bill produced one admissible receipt. Repeated callbacks did not duplicate credits. | QA should validate the target workload. This was a concurrency check, not a production capacity benchmark. |
| Reporting | Existing reporting, controller and repository tests ran in the default suite. | QA reconciles staging sales, refunds and stock reports with the approved accounting rules. |
| Notifications | Separate PR #15 was outside the Payment branch. | TL confirms release scope and coordinates conflict resolution with its owner if included. |
| Deployment | Clean JAR, MySQL schema validation, local Kafka and non-root Docker startup tested. | Operations must provision the actual target, monitor it, restore a backup in rehearsal and sign off rollback. |

## Reproduction and limits

- The default suite ran 670 tests successfully. All 62 gated tests passed separately
  (55 isolated MySQL, four Laravel sandbox, three mocked live contract). No real funds.
- On the prior packaged JAR (7663278ebf0b, identical application source), 73 HTTP checks and 48 Postman requests with 100 assertions passed.
  INR 10300 settled as 4000, 1300, 5000 through signed sandbox events. MySQL recorded three receipts, zero due and PAID on both invoice and order payment.
- In a previous run on the same application source (507a6a91764a), with no
  manual reconciliation, the scheduler recovered INR 99.90 and 100 against a
  199.90 bill. MySQL recorded PAID on invoice and order payment and two COMPLETED
  receipts with the order updated by system:payment-gateway.
- A clean MySQL 9.7.1 instance used the baseline SQL. Seven checks in
  `deploy/verify-mysql.sql` returned zero findings on populated fixtures.
  `deploy/monitor.sql` returned no delayed events, manual reviews or stale pending
  entries at inspection. Run both against a restored staging copy before production.
  The baseline is for empty databases only. No existing shop data was migrated.
- On that same application source, test broker Kafka 4.2.2 was local and single-node. Docker smoke testing used a
  read-only filesystem and UID 10001 with Kafka consumers disabled. Kafka delivery
  ran separately on the packaged JVM. The container returned 200 for gateway.html
  and 401 for unauthenticated access to the pending-payment API.
- No production credentials, public callback delivery, bank settlement, provider
  refunds or external infrastructure were validated. The hosted checkout service
  is separate from the JAR. The repository contains two static Payment pages.
  Confirm any separate frontend, supplier module and notification deliverables
  with the TL before calling the full JMS release complete.
