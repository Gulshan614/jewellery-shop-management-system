# Jewellery Shop Management System

## Overview

The Jewellery Shop Management System is a modular monolithic application designed to manage jewellery shop operations, including product management, inventory, suppliers, customers, sales, billing, payments, and reporting.

The project is developed collaboratively by a team of 10 members using Java, Spring Boot, MySQL, Maven, Git, and GitHub.

## Technology Stack

- **Backend:** Java, Spring Boot
- **Persistence:** Spring Data JPA, Hibernate
- **Database:** MySQL
- **Build Tool:** Maven
- **Security:** Spring Security
- **API Testing:** Postman
- **Version Control:** Git and GitHub
- **Messaging:** Apache Kafka, where required by the approved architecture

## Architecture

The application follows a modular monolithic architecture. All business modules are part of a single Spring Boot application and share the application's infrastructure.

## Modules

1. Authentication and User Management
2. Product Management
3. Inventory Management
4. Supplier Management
5. Customer Management
6. Sales Management
7. Billing and Invoice Management
8. Testing and Quality Assurance
9. Payment Management
10. Reports and Dashboard

## Prerequisites

- Compatible JDK
- Maven
- MySQL
- Git
- IntelliJ IDEA&#x20;
- Postman

## Getting Started

1. Clone this repository.
2. Create a local MySQL database.
3. Configure database credentials using environment variables or a local, untracked configuration file.
4. Run database migrations.
5. Build and test the application with `mvn clean verify`.
6. Start the application using `mvn spring-boot:run`.

## API documentation

While the application runs, Swagger UI lists every endpoint with its request and response fields:

- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI JSON: `http://localhost:8080/v3/api-docs`

To try secured endpoints, call `POST /api/auth/login`, click **Authorize** and paste the `accessToken`.
Endpoints behind feature switches (personal UPI, payment desk) appear only when those switches are on.
Set `SWAGGER_ENABLED=false` in production to turn both pages off.

## Run with Docker

The whole backend (app, MySQL and Kafka) runs with one command. You only need Docker Desktop:

```
docker compose up --build      # start; the first build takes a few minutes
docker compose down -v         # stop and delete the local database
```

- App: `http://localhost:8080`, Swagger: `http://localhost:8080/swagger-ui.html`
- Local login: `admin@local.test` / `Local-Admin-Pass-2026` (test values from `docker-compose.yml`; never use them on a real server)

The root `Dockerfile` builds the jar from source, so cloud platforms such as Railway or Render can build straight from GitHub.
On a platform, set the same environment variables as for a local run (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`,
`DB_DRIVER_CLASS_NAME`, `JWT_SECRET`, `JWT_EXPIRATION`, `CORS_ALLOWED_ORIGINS`, `KAFKA_BOOTSTRAP_SERVERS`,
`INITIAL_ADMIN_*`). The app uses the platform's `PORT` (default 8080). `CORS_ALLOWED_ORIGINS` accepts patterns,
for example `https://*.vercel.app`.
```
## Project Structure
jewellery-shop-management/
├── pom.xml
├── src/
│   ├── main/
│   │   ├── java/com/myhourly/jewellery/
│   │   │   ├── JewelleryShopManagementSystemApplication.java
│   │   │   ├── common/
│   │   │   │   ├── exception/
│   │   │   │   └── response/
│   │   │   ├── product/
│   │   │   │   ├── controller/
│   │   │   │   ├── dto/
│   │   │   │   ├── entity/
│   │   │   │   ├── enums/
│   │   │   │   ├── mapper/
│   │   │   │   ├── repository/
│   │   │   │   └── service/
│   │   │   ├── metalrate/
│   │   │   ├── inventory/
│   │   │   ├── customer/
│   │   │   ├── order/
│   │   │   ├── billing/
│   │   │   ├── payment/
│   │   │   ├── notification/
│   │   │   ├── reporting/
│   │   │   └── security/
│   │   └── resources/
│   │       └── application.properties
│   └── test/
│       └── java/com/company/jewellery/
└── README.md
```
## Contribution Guidelines

- Create a feature branch for each task.
- Follow the agreed package structure and coding standards.
- Write and run tests before pushing code.
- Submit a pull request for review.
- Do not push directly to the protected `main` branch.
- Do not commit passwords, secrets, or production data.

## Team

Developed by a 10-member team, coordinated by the project team lead.

## Project Status

Under development.

## Payment integration branch

Use `feature/payment-gateway-integration`. Review [the integration notes](docs/PAYMENT-REVIEW.md)
before testing. Order #24 and Billing #3 are in main. See the [release audit](docs/JMS-AUDIT.md).

- Payment creation, reading, confirmation, failure and cancellation allow ADMIN
  and SALES_STAFF. Refunds allow ADMIN only.
- Log in with `POST /api/auth/login`, then send the returned `accessToken` as
  `Authorization: Bearer <token>`. Payment `createdBy` uses the authenticated email.
- Confirmation/refunds update Invoice and Order payment statuses in the same
  transaction. If the Order update fails, all changes roll back.
- OrderService validates changes and records the actor. The payment adapter skips unchanged statuses.

Run `./mvnw clean verify` for unit, controller and integration tests. Full-context
tests activate the `test` profile with an isolated in-memory H2 database and
test-only authentication settings; MySQL and real login credentials are not
needed. Integration tests cover actual JWT login, Payment/Billing/Order status
changes and committed database state after rollback. MySQL/Postman smoke testing
is a separate runtime check.

To repeat Payment integration and repository checks on local MySQL, run:

```sh
./mvnw clean verify -Djms.mysql.database=jms_payment_verify_2026112501
```

The opt-in tests only accept a database name beginning with
`jms_payment_verify_` followed by digits. Use a fresh numeric suffix for a new
scratch schema. The MySQL profile uses the existing private database credentials
and creates/drops tables in that scratch schema, so the configured user needs
schema creation permission. Never point these tests at the shop database.
The empty scratch schema remains available after the test tables are dropped.

For a normal local MySQL run, use environment variables `DB_URL`, `DB_USERNAME`,
`DB_PASSWORD`, `JWT_SECRET` (a Base64-encoded key of at least 32 random bytes),
`JWT_EXPIRATION` (milliseconds) and `CORS_ALLOWED_ORIGINS`. Existing private
`application-local.properties` overrides are still imported. On a database with
no administrator, also set `INITIAL_ADMIN_NAME`, `INITIAL_ADMIN_EMAIL` and
`INITIAL_ADMIN_PASSWORD`. Keep their values private; never reuse the test
configuration for normal runs. Start with `./mvnw spring-boot:run`.

## Local Postman regression

The collection in `postman/collections/payment-regression` checks actual HTTP
endpoints, including ADMIN/SALES_STAFF access, split payments, overpayment,
refund limits, invoice and order status changes, failed/cancelled payments and
revoked tokens after logout. The 48 requests include 100 assertions. Start the
[temporary sandbox](docs/PAYMENT-GATEWAY-SANDBOX.md) on 8081 with its seeded
GOLD K22 rate of INR 5000/g. Run `python3 scripts/run-payment-postman.py`.
The runner creates fictional records and uses a temporary data file with cloud
reporting disabled. The older MySQL preparation script is unnecessary here.

## Optional UPI gateway

The gateway is disabled by default. Use [isolated sandbox setup](docs/PAYMENT-GATEWAY-SANDBOX.md)
for local testing. See [QA handover and activation checklist](docs/PAYMENT-GATEWAY-HANDOVER.md)
for the separate live configuration, pending merchant acceptance and refund limitations.

## Personal UPI · Manual full and partial receipts

This opt-in flow is independent of provider checkout. Use it at a trusted counter only.
The admin saves the shop UPI ID once on the server. JMS does not identify the payee,
contact a bank, or automatically verify the credit. The QR transfers real money.
A bank reference and an admin attestation are required. Treat the reference and
checkout link as private. Never collect a UPI PIN in the browser.

For a local demo run `sh scripts/run-personal-upi-demo.sh` from the project root.
It uses loopback port 8082 and the temporary H2 demo account from the
[sandbox guide](docs/PAYMENT-GATEWAY-SANDBOX.md). Restarting erases demo records.
Use the normal customer, order and billing APIs first. For a ₹1 invoice use one
item at ₹0.97, no discount, no making charge, and the default 3% tax.
For a separate configured JMS instance, enable `payment.personal-upi.enabled=true`
only after reviewing database changes, access and the manual receipt process.
Do not deploy the local demo profile or demo credentials.

Set `payment.personal-upi.receiver-file` to a private writable path unique to this shop.
The launch scripts use separate files in the ignored .local/payment-gateway directory.
Protect and back up this file. Arrange any receiver change offline after resolving
all pending transfers. Never share a receiver file between demo and real instances.

1. Sign in at `/personal-upi.html#admin`. On first use enter the bank-verified shop
   UPI ID twice. Check the recipient in the payer app before sending real money.
2. Select Collect by UPI for an order, or open `/personal-upi.html#order/123`
   for order 123. The desk waits for its invoice and reserves the available
   balance. Reopening the order reuses its pending personal checkout.
3. The QR omits the amount. The payer enters the agreed amount in their UPI app.
   Use Customer display on a separate screen to keep the admin controls private.
   The QR itself cannot be revoked. It does not prove credit or identify the sale.
4. Match payer, time, amount and 12-digit reference in the receiving account.
   Enter the actual credit and reference, then click Payment Received to attest.
   Never rely on screenshots. On timeout reopen by payment ID before retrying.
   Cancel only after ruling out late credit. Reconcile excess transfers separately.
5. Each confirmed credit becomes one completed payment. The printed invoice and
   desk show net received and balance due. A partial receipt leaves the invoice
   GENERATED and order payment PARTIALLY_PAID. Use Collect remaining balance
   for another transfer with a different reference. Full payment settles both.
   The customer page reports only its individual receipt. No bank lookup occurs.

Run `node scripts/test-personal-upi-ui.cjs` for the offline screen checks.
Test with `./mvnw test -Dtest=PersonalUpiTest` or enable the isolated MySQL checks
with `./mvnw test -Dtest=PersonalUpiMySqlTest -Djms.personal.mysql=true`.
The browser QR library is qrcode-generator 1.4.4 by Kazuhiko Arase (MIT).

### Local MySQL verification

Use `sh scripts/run-personal-upi-mysql.sh` with the built JAR and existing private
local and Postman settings. It binds to 127.0.0.1:8083 and uses persistent
Jewellery_Shop data. The schema must already contain the personal UPI columns.
The script disables automatic schema changes and the external gateway.
Use the existing shop admin login. The temporary H2 credentials are separate.
Run [the read-only Workbench query](docs/personal-upi-workbench.sql) with the
payment ID from the admin screen before and after verification. The order's
payment_status is separate from its fulfilment status. Test records count
toward reports. Never apply one bank credit to two different sales.

### Hosted checkout desk

For returning test customers, start the local Laravel sandbox with
`sh scripts/run-gateway-sandbox.sh` if it is offline. In another terminal run
`sh scripts/run-payment-desk.sh` and open http://127.0.0.1:8084/gateway.html.
The local sandbox must have been prepared first. Its private H2 file under
`.local/payment-gateway/` survives restarts. Use fictional customer details
only. The temporary port 8081 demo and real shop are separate databases.

Sign in as ADMIN or SALES_STAFF. Search by name, phone, email, order number or
invoice number. Confirm the phone/email before selecting a namesake. Select
**All bills for this customer** for their history or **Balance due** for open bills.
For an unbilled order, review the total before confirming and generating a bill.
A tax or discount mismatch rolls the action back. For an invoiced order, use
**Payment history** to check receipts and refunds. **View pending checkout**
allows resuming an existing gateway attempt. Pending amounts are not receipts.
Use **Collect** to accept all or part of an outstanding balance. Open the hosted
checkout in a separate tab. Sandbox payments are simulated.
The desk reads JMS every four seconds. The backend can settle verified receipts without an open desk. The sandbox desk requests an authenticated lookup every 15 seconds while pending. Use **Check gateway now** for an immediate lookup. The current
tab retains the request ID to resume after refresh. Reopen the same tab after
a timeout to avoid creating a second collection.

Only use `/gateway.html?mode=live` with a separately provisioned live backend.
Changing the URL cannot enable the gateway or change server mode.
