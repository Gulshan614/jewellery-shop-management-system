# Billing Module

Owner: Pavin Chengappa. Package: `com.myhourly.jewellery.billing`.

Billing calculates prices (metal value, making charge, discount, tax), creates and stores invoices, controls the invoice status, and renders a printable invoice page.

> Status note: the create-invoice request described in section 3 (only `orderId`) applies after the Order and Customer modules are merged into `main`. Until then the pushed branch still accepts `customerId` and `items`. Items marked **Planned** are agreed but not implemented yet.

## 1. What Billing does and does not do

- Billing calculates and stores invoices. It does not take payments. The Payment module owns payment status.
- Billing never modifies an Order. Order status stays the Order module's job.
- Billing never imports the Payment module and never reads Payment data.
- Cancelled invoices stay in the database for audit. An invoice number is never reused.
- All money is INR, `DECIMAL(14,2)`, scale 2, rounding HALF_UP. `BigDecimal` only, never `double`.

## 2. Folder structure

```
billing/
  controller/  BillingController, InvoiceController
  dto/         BillCalculationRequest/Response, BillItemRequest/Response,
               InvoiceCreateRequest, InvoiceItemResponse, InvoiceResponse,
               InvoiceStatusUpdateRequest
  entity/      Invoice, InvoiceItem
  enums/       DiscountType (NONE, PERCENTAGE, FLAT)
               InvoiceStatus (GENERATED, PAID, CANCELLED)
               MakingChargeType (PER_GRAM, PERCENTAGE, FIXED)
  repository/  InvoiceRepository
  service/     BillingCalculatorService, InvoiceService,
               InvoiceHtmlRenderer, InvoiceCancellationCheck
```

## 3. API

Base URL: `http://localhost:8080`. Every endpoint needs a JWT (`Authorization: Bearer TOKEN`). Log in at `POST /api/auth/login`.

| Method | Path | Roles | Behaviour |
|--------|------|-------|-----------|
| POST | `/api/billing/calculate` | ADMIN, SALES_STAFF | Price preview. Nothing is saved. |
| POST | `/api/billing/invoices` | ADMIN, SALES_STAFF | Create an invoice. Returns 201. A second active invoice for the same order returns 409. |
| GET | `/api/billing/invoices/{id}` | ADMIN, SALES_STAFF | Fetch by id. |
| GET | `/api/billing/invoices/bynumber/{invoiceNumber}` | ADMIN, SALES_STAFF | Fetch by number, for example `INV-000001`. |
| GET | `/api/billing/invoices?orderId=` | ADMIN, SALES_STAFF | All invoices of an order. |
| GET | `/api/billing/invoices/{id}/print` | ADMIN, SALES_STAFF | Printable HTML. Stays JWT-protected. The front end fetches it with the Authorization header and shows it in a new tab. |
| PATCH | `/api/billing/invoices/{id}/status` | ADMIN only | Body `{"status": "CANCELLED"}`. Only CANCELLED is accepted. PAID and GENERATED return 400, because PAID is set only by Payment. |

### Create invoice request (after the Order and Customer integration)

```json
{ "orderId": 1 }
```

Billing loads the order and the customer itself. An unknown order or customer returns 404.

### Create invoice request (current pushed branch, old shape)

`customerId` (required), `orderId`, `items` (`productId`, `netWeight`, `ratePerGram`, `makingChargeType`, `makingChargeValue`), `discountType`, `discountValue`.

## 4. Calculation rules

- `metalValue = netWeight x ratePerGram`
- Making charge by type: PER_GRAM (value x weight), PERCENTAGE (of metal value), FIXED (flat amount).
- `subtotal` = sum of all lines.
- Discount: PERCENTAGE must be 100 or less. FLAT must not be more than the subtotal. A discount type needs a value and a value needs a type.
- `taxable = subtotal - discount`
- `tax = taxable x rate / 100`
- `grandTotal = taxable + tax`
- Money is rounded to 2 decimals, HALF_UP.

Limits: `netWeight` is greater than 0 (up to 9 integer and 3 decimal digits). `ratePerGram` is greater than 0 (up to 12 integer and 2 decimal digits). `makingChargeValue` is 0 or more (percentage 100 or less).

**Tax rate:** the property `billing.tax.rate-percent`, default `3`. It must be between 0 and 100, otherwise the app refuses to start. The 3% is not yet confirmed by the manager, so it stays configurable.

**Check example:** 10 g at 6000.00, making charge 500.00 PER_GRAM, 10 percent discount.
Subtotal 65000.00, discount 6500.00, taxable 58500.00, tax 1755.00, grand total 60255.00.

## 5. Creating an invoice from an order (after the integration)

- Only orders with status CONFIRMED or READY_FOR_BILLING can be invoiced. Any other status is rejected.
- Weight and making charge in the order are per piece. Billing expands each line: total weight = weight x quantity, and a FIXED making charge = charge x quantity.
- The order discount is applied as a FLAT discount.
- The order's client-supplied tax is not used. Billing recomputes tax with its own rate (agreed Option A). So the invoice total can differ from the order total (example: 60255.00 on the invoice against 60450.00 on the order).
- The invoice stores a customer snapshot (name, phone, email, address), because customers are hard-deleted.
- Only one active invoice per order. A cancelled invoice does not count as active, so a new invoice can be created after cancelling.
- Invoice number: `INV-%06d` from the database id, set in the same transaction. It is unique and never reused.

## 6. Invoice status rules

| From | To | Who triggers it |
|------|----|-----------------|
| GENERATED | PAID | Payment module (all successful payments reach the grand total) |
| GENERATED | CANCELLED | ADMIN, through the PATCH endpoint |
| PAID | GENERATED | Payment module, after a refund drops the net paid below the grand total (`markUnpaid`) |

Everything else is rejected with 400. This includes PAID to CANCELLED (refund first) and any change from CANCELLED.

**Planned (agreed with the lead):**
- The status update is idempotent. Sending the status an invoice already has returns the invoice unchanged and does not fail.
- Method-level role checks on `updateStatus` (ADMIN any valid status, SALES_STAFF only PAID) and `markUnpaid` (ADMIN only). Refunds are ADMIN only.

## 7. How Payment uses Billing

Payment calls `InvoiceService` in-process. Billing never calls Payment.

- `getById`, `getByInvoiceNumber`, `getByOrderId`
- `getActiveByOrderId` (a PAID invoice counts as active)
- `getByIdForUpdate` (PESSIMISTIC_WRITE lock; call it inside the caller's transaction)
- `updateStatus` (takes the same lock). CANCELLED runs every `InvoiceCancellationCheck` bean.
- `markUnpaid` (PAID to GENERATED, not exposed over REST)

Payment decides when to mark an invoice PAID: it adds up the successful payments and calls Billing when the total reaches the invoice grand total.

Cancelling goes through the interface `InvoiceCancellationCheck`, which Billing defines and Payment implements (it blocks cancelling when payments exist). This keeps Billing independent of Payment.

## 8. Errors

Errors use the shared `ApiError` (timestamp, status, error, message, path, fieldErrors), produced by `GlobalExceptionHandler`.

| Status | When |
|--------|------|
| 400 | Validation errors (field keys like `items[0].netWeight`), unreadable JSON, bad enum, invalid status move, order status not billable |
| 401 | No or invalid token |
| 403 | Role not allowed (for example SALES_STAFF cancelling an invoice) |
| 404 | Unknown invoice, order or customer |
| 409 | A second active invoice for the same order |

## 9. Database

Schema is built by Hibernate (`ddl-auto=update`). Hibernate does not change existing columns. After an entity change, reset the local database in MySQL Workbench, one line at a time: `DROP DATABASE jewellery_shop;` then `CREATE DATABASE jewellery_shop CHARACTER SET utf8mb4;`

**invoices:** `id`, `invoice_number` (unique), `customer_id`, `order_id` (nullable), `subtotal`, `discount_amount`, `taxable_amount`, `tax_amount`, `grand_total` (all `DECIMAL(14,2)`), `status` (string), `created_at`. After the integration: `customer_name`, `customer_phone`, `customer_email`, `customer_address`.

**invoice_items:** `id`, `invoice_id`, `product_id`, `net_weight` (`DECIMAL(12,3)`), `rate_per_gram`, `metal_value`, `making_charge`, `line_total` (`DECIMAL(14,2)`). After the integration: `quantity`.

Links to other modules are plain `Long` ids. There are no JPA relations and no foreign keys across modules.

## 10. Known limits and open items

- **One active invoice per order** is enforced only in `InvoiceService`. Two simultaneous requests could both pass. Planned fix: lock the order row while invoicing, or restore a database rule.
- **Order cancelled after invoicing:** the active invoice must go through cancellation. Order publishes a cancellation event and Billing consumes it. The mechanism (Kafka or an in-app Spring event) is not decided yet.
- **Tax rate:** 3% awaits confirmation from the manager.
- Billing tests: JUnit 5 and Mockito. The start-up test needs MySQL and the environment variables from the main README.
