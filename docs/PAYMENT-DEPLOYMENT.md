# Payment staging candidate

Source revision `5524a751ef2e` includes Billing `fdb29aa` and main `9249971`.
This is the JMS backend with static payment pages. The Laravel gateway is a
separate service. Keep live collection disabled until the blockers in
[Payment review](PAYMENT-REVIEW.md) are resolved, Billing is integrated into
main, and the release has passed QA on the intended environment.

## Build and verify

Run `python3 scripts/build-payment-release.py` from a committed checkout using
JDK 21 and Python 3. The script builds in a temporary directory, runs Maven
verify, checks for stale classes and unwanted config files, then writes to
`target/release/<revision>/`. Use the JAR in that directory. Verify its hash
with `shasum -a 256 -c SHA256SUMS` against the trusted release checksum.
The release omits the local H2 launcher, developer settings, database and credentials.

## Staging

1. Use a dedicated database and Kafka environment. Back up the target before
   schema changes. Test restoration on a separate copy. For a blank disposable
   schema only, bootstrap once with Hibernate update. On an existing schema,
   review migrations separately. Check active invoice uniqueness and backfill
   active_order_id for GENERATED and PAID invoices before enabling writes.
   Hibernate validate alone cannot verify business data or all unique indexes.
   Never run create-drop on a shared database.
2. Copy `payment-staging.properties.example` outside the release and restrict it
   to the service account. Supply DB_URL (JDBC MySQL), DB_USERNAME, DB_PASSWORD,
   KAFKA_BOOTSTRAP_SERVERS, JWT_SECRET (Base64 of at least 32 random bytes),
   JWT_EXPIRATION (milliseconds) and CORS_ALLOWED_ORIGINS via private configuration.
   On a fresh database supply INITIAL_ADMIN_NAME, INITIAL_ADMIN_EMAIL and
   INITIAL_ADMIN_PASSWORD for bootstrap. Remove bootstrap credentials afterwards.
   Use TLS and appropriate broker security settings on a networked deployment.
   Provision order-events and inventory-events with the environment's replication
   policy and grant the application publish and consume permissions.
3. Start behind a TLS reverse proxy with the private properties file. The sample
   binds to loopback and validates an already prepared schema.

   ```sh
   java -jar jewellery-shop-management-system-0.0.1-SNAPSHOT.jar \
     --spring.config.additional-location=file:/secure/payment-staging.properties
   ```

4. Verify anonymous access to the pending payments API returns 401. Check login,
   customer lookup and an approved test order. Confirm a pending payment blocks
   cancellation, then cancel that payment and order. Verify invoice cancellation,
   publication and consumption of both stock events, and exactly one stock return.
   Recheck after restart. For sandbox checkout use a separate jms_gateway_sandbox
   database, dedicated test credentials and the separate gateway described in
   [sandbox setup](PAYMENT-GATEWAY-SANDBOX.md). Never reuse test credentials for live.
5. On rollback, stop new checkouts, preserve pending receipts and webhook records,
   and reconcile against the provider. Restore a compatible application version
   and schema. Do not overwrite newer payment records with an older backup.

## Local verification evidence

- JDK 21 default verify passed 661 tests. The 60 opt-in tests ran separately
  and passed, including 53 MySQL, four Laravel sandbox and three mocked live
  contract tests. No real provider transactions were sent.
- The packaged application used an isolated MySQL 9.7.1 server and Kafka 4.2.2
  single-node broker. Stock went from 1000 to 998 at confirmation, stayed at 998
  on refused cancellation and returned to 1000 after successful cancellation.
  Both events were published and consumed. The invoice became CANCELLED.
- 48 Postman requests with 100 assertions and 73 sandbox HTTP checks passed.
  Chrome verified customer creation, order confirmation, invoicing, partial
  checkout, mobile lookup, history and the updated invoice download.
- An INR 10300 bill settled in three test receipts of 4000, 1300 and 5000.
  After restarting with schema validation and the gateway disabled, the
  invoice and order payment were PAID, all three receipts remained and a
  new gateway checkout was refused. The order fulfilment status was CONFIRMED.
- Signed events were relayed locally. The successful checkout used signed-in
  reconciliation. No public webhook, unattended settlement, bank settlement,
  production schema migration or multi-broker failover was validated.
