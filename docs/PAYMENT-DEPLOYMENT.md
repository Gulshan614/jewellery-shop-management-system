# Payment staging candidate

Source revision `507a6a91764a` includes Billing `fdb29aa` and Order `9175732` on main `9249971`.
This is the JMS backend with static payment pages. The Laravel gateway is a
separate service. Keep live collection disabled until the release checks in
[the audit](JMS-AUDIT.md) pass, Billing and Order are integrated into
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
   schema changes. Test restoration on a separate copy. For a blank database only,
   load `deploy/001-empty-mysql.sql` with the MySQL client and stop on any error. On an existing schema,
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

## Container alternative

From the repository root, set RELEASE to the directory holding one verified JAR.
Build with `docker build -f deploy/Dockerfile -t jms:staging "$RELEASE"`.
Use a private, mounted properties file readable by UID 10001, with server.address
set to 0.0.0.0 inside the container. Publish only on loopback behind the proxy.
Configure database and Kafka addresses reachable from inside the container,
including advertised broker listeners. Limit filesystem writes to temporary storage.

```sh
docker run --read-only --tmpfs /tmp:rw,size=128m --cap-drop ALL \
  --security-opt no-new-privileges --restart on-failure:5 \
  -p 127.0.0.1:8080:8080 \
  --mount type=bind,source=/secure/jms.properties,target=/config/staging.properties,readonly \
  jms:staging --spring.config.additional-location=file:/config/staging.properties
```

See [release evidence and checks](JMS-AUDIT.md). Run the SQL checks before and after
rollout. Alert on nonzero discrepancies, growing event backlogs or Kafka delivery failures.
