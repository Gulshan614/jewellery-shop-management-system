# Billing Module

Owner: Pavin Chengappa. Package: `com.myhourly.jewellery.billing`.

Billing creates and stores invoices for confirmed orders, controls the invoice status, renders a printable invoice page, and offers a price preview. An invoice is built only from the order and its customer. The client never sends prices, weights, rates or customer details.

> Items marked **Planned** are agreed but not implemented yet.

## 1. What Billing does and does not do

- An invoice is created for one order. Billing loads the order from the Order module and the customer from the Customer module, and copies their data.
- Billing does not take payments. The Payment module owns payment status.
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
               InvoiceHtmlRenderer, InvoiceCancellationCheck,
               OrderCancelledInvoiceListener
```

`BillingCalculatorService` and `MakingChargeType` serve the price preview (`/api/billing/calculate`). Invoices themselves copy the order's own amounts.

## 3. API

Base URL: `http://localhost:8080`. Every endpoint needs a JWT (`Authorization: Bearer TOKEN`). Log in at `POST /api/auth/login`.

| Method | Path | Roles | Behaviour |
|--------|------|-------|-----------|
| POST | `/api/billing/calculate` | ADMIN, SALES_STAFF | Price preview. Nothing is saved. |
| POST | `/api/billing/invoices` | ADMIN, SALES_STAFF | Create an invoice for an order. Returns 201. |
| GET | `/api/billing/invoices/{id}` | ADMIN, SALES_STAFF | Fetch by id. |
| GET | `/api/billing/invoices/by-number/{invoiceNumber}` | ADMIN, SALES_STAFF | Fetch by number, for example `INV-000001`. |
| GET | `/api/billing/invoices?orderId=` | ADMIN, SALES_STAFF | All invoices of an order. |
| GET | `/api/billing/invoices/{id}/print` | ADMIN, SALES_STAFF | Printable HTML with quantity and customer details. Stays JWT-protected. The front end fetches it with the Authorization header and shows it in a new tab. |
| PATCH | `/api/billing/invoices/{id}/status` | ADMIN only | Body `{"status": "CANCELLED"}`. Only CANCELLED is accepted. PAID and GENERATED return 400, because PAID is set only by Payment. |

### Create invoice request

```json
{ "orderId": 1 }
```

`orderId` is required. Any other field in the body is not used.

## 4. Creating an invoice from an order

Checks run in this order:

1. The order exists (`OrderService.getById`). Unknown order: 404.
2. The order status is `CONFIRMED` or `READY_FOR_BILLING`. Any other status: 400.
3. The customer exists (`CustomerService.getCustomerById`). Unknown customer: 404.
4. The order has no active invoice. Otherwise: 409.
5. The order's own numbers add up: the line totals equal the subtotal, and subtotal minus discount plus tax equals the total. Otherwise: 400.

What is copied from the order:

- Subtotal, discount, tax and grand total. The invoice total equals the order total. The Order module prices the order on the server with the same property `billing.tax.rate-percent`, so Billing does not recalculate tax.
- Each order line: product, quantity, net weight of one piece, rate per gram, and the stored metal value, making charge and line total. Order stores metal value and making charge per piece, so the invoice line shows them for all pieces (per-piece value times quantity). The rate is the one frozen in the order, so later gold-rate changes never change an old invoice.
- The customer's name, phone, email and address, stored on the invoice as a snapshot, so the printed invoice stays the same if the customer's details change later or the customer is deactivated.

Other rules:

- Invoice number: `INV-%06d` from the database id, set in the same transaction. It is unique and never reused.
- Only one active invoice per order. PAID counts as active. A cancelled invoice does not count, so a new invoice can be created after cancelling.
- The one-active-invoice rule is also enforced by the database: `invoices.active_order_id` holds the order id while the invoice is GENERATED or PAID, is empty when it is CANCELLED, and has a unique constraint. If two requests arrive at the same moment, only one succeeds and the other gets 409.
- Billing writes nothing back to the order.

## 5. Price preview (`/api/billing/calculate`)

- `metalValue = netWeight x ratePerGram`
- Making charge by type: PER_GRAM (value x weight), PERCENTAGE (of metal value), FIXED (flat amount).
- `subtotal` = sum of lines.
- Discount: PERCENTAGE must be 100 or less. FLAT must not be more than the subtotal. A discount type needs a value and a value needs a type.
- `taxable = subtotal - discount`
- `tax = taxable x rate / 100`
- `grandTotal = taxable + tax`
- Money is rounded to 2 decimals, HALF_UP.

Limits: `netWeight` is greater than 0. `ratePerGram` is greater than 0. `makingChargeValue` is 0 or more (percentage 100 or less). Every calculated amount (metal value, making charge, line total, subtotal, grand total) must be 999999999999.99 or less, the limit of the `DECIMAL(14,2)` columns. A larger amount returns 400 with a message that names the field.

**Tax rate:** the property `billing.tax.rate-percent`, default `3`. It must be between 0 and 100, otherwise the app refuses to start. The Order module uses the same property. The 3% is not yet confirmed by the manager, so it stays configurable.

**Check example:** 10 g at 6000.00, making charge 500.00 PER_GRAM, 10 percent discount. Subtotal 65000.00, discount 6500.00, taxable 58500.00, tax 1755.00, grand total 60255.00.

## 6. Invoice status rules

| From | To | Who triggers it |
|------|----|-----------------|
| GENERATED | PAID | Payment module (all successful payments reach the grand total) |
| GENERATED | CANCELLED | ADMIN, through the PATCH endpoint |
| PAID | GENERATED | Payment module, after a refund drops the net paid below the grand total (`markUnpaid`) |

Everything else is rejected with 400. This includes PAID to CANCELLED (refund first) and any change from CANCELLED.
**Repeat-safe:**
- Sending the status an invoice already has returns the invoice unchanged and does nothing else. A second cancel does not run the payment check again. `markUnpaid` on an invoice that is already GENERATED also returns it unchanged. Invalid moves (PAID to CANCELLED, or any change from CANCELLED) still return 400.

**Who may change the status:** the PATCH endpoint is ADMIN only and accepts CANCELLED only. `updateStatus` and `markUnpaid` have no role check inside `InvoiceService`, because Payment calls them from the public gateway webhook and the scheduled reconcile job, which run without a logged-in user. Who may confirm or refund is decided by Payment's own controllers (refund is ADMIN only). `markUnpaid` is not exposed over REST.

**When the order is cancelled:** `OrderCancelledInvoiceListener` listens for the Order module's in-app `OrderStockEvent` of type `OrderCancelled`. It runs synchronously inside the order's status-change transaction, looks the order up by its number, and calls `InvoiceService.cancelForCancelledOrder`:
- A GENERATED invoice is cancelled with the order (every `InvoiceCancellationCheck` still runs, so Payment can still block it).
- A PAID invoice blocks the order cancel with 400 ("… cannot be cancelled because invoice INV-… is PAID. Refund the payment first"). The whole cancel rolls back, including the stock that was given back.
- An order with no active invoice cancels as before.

## 7. How Payment uses Billing

Payment calls `InvoiceService` in-process. Billing never calls Payment.

- `getById`, `getByInvoiceNumber`, `getByOrderId`
- `getActiveByOrderId` (a PAID invoice counts as active)
- `getByIdForUpdate` (PESSIMISTIC_WRITE lock; call it inside the caller's transaction)
- `updateStatus` (takes the same lock). CANCELLED runs every `InvoiceCancellationCheck` bean.
- `markUnpaid` (PAID to GENERATED, not exposed over REST)

Payment adds up the successful payments and calls Billing to mark the invoice PAID when the total reaches the invoice grand total. Cancelling goes through the interface `InvoiceCancellationCheck`, which Billing defines and Payment implements (it blocks cancelling when payments exist). This keeps Billing independent of Payment.
Payment calls `updateStatus` and `markUnpaid` from its REST endpoints and also from paths with no logged-in user (the gateway webhook and the scheduled reconcile job), so these two methods do not check roles themselves.

## 8. Errors

Errors use the shared `ApiError` (timestamp, status, error, message, path, fieldErrors), produced by `GlobalExceptionHandler`.

| Status | When |
|--------|------|
| 400 | Missing `orderId`, order status not billable, order amounts that do not add up, validation errors (field keys like `items[0].netWeight`), amount above the limit, invalid status move, unreadable JSON or bad enum, missing request parameter |
| 401 | No or invalid token |
| 403 | Role not allowed (for example SALES_STAFF cancelling an invoice) |
| 404 | Unknown invoice, order or customer, or a URL that matches no endpoint |
| 405 | HTTP method not supported by the endpoint |
| 409 | A second active invoice for the same order |
| 415 | Unsupported content type |

## 9. Database

Schema is built by Hibernate (`ddl-auto=update`). Hibernate does not change existing columns. After an entity change, reset the local database in MySQL Workbench, one line at a time: `DROP DATABASE jewellery_shop;` then `CREATE DATABASE jewellery_shop CHARACTER SET utf8mb4;`

**invoices:** `id`, `invoice_number` (unique), `customer_id`, `order_id`, `active_order_id` (unique, empty when cancelled), `subtotal`, `discount_amount`, `taxable_amount`, `tax_amount`, `grand_total` (all `DECIMAL(14,2)`), `status` (string), `created_at`, `customer_name`, `customer_phone`, `customer_email`, `customer_address`.

**invoice_items:** `id`, `invoice_id`, `product_id`, `quantity`, `net_weight` (`DECIMAL(12,3)`, one piece), `rate_per_gram`, `metal_value`, `making_charge`, `line_total` (`DECIMAL(14,2)`).

Links to other modules are plain `Long` ids. There are no JPA relations and no foreign keys across modules.

**Existing databases:** the new `active_order_id` column is empty for invoices created earlier. To protect them too, run once: `UPDATE invoices SET active_order_id = order_id WHERE status <> 'CANCELLED';`

## 10. Open items

- **Order cancelled after invoicing:** done, see section 6. A PAID invoice blocks the order cancel until the payment is refunded. A partly paid GENERATED invoice is blocked by Payment's `InvoiceCancellationCheck`, which in turn blocks the order cancel.
- **Known limit:** an order cancel and an invoice create for the same order at the very same moment can both succeed, because they lock different rows. Low risk at a shop counter. Locking the order row while invoicing would close it.
- **Order statuses:** only `CONFIRMED` and `READY_FOR_BILLING` can be invoiced. `COMPLETED` and `DELIVERED` orders are refused. The lead has not confirmed this.
- **Totals:** the invoice copies the order total. The earlier rule (Billing recalculates with its own tax rate) was dropped because Order now uses the same rate. The lead has not confirmed this.
- **Tax rate:** 3% awaits confirmation from the manager.
- Billing tests: JUnit 5 and Mockito. The start-up test needs MySQL and the environment variables from the main README.
