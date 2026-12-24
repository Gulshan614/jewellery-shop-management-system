# Order Management

Package `com.myhourly.jewellery.order`. Creates customer orders, prices them on the server, moves them
through their lifecycle, and tells the inventory module when stock must move.

## Endpoints

All endpoints need a JWT. ADMIN and SALES_STAFF can use everything except payment changes, which are ADMIN only.

| Method | Path | Body / params | Result |
|---|---|---|---|
| POST | `/api/orders` | `{"customerId":1,"discountAmount":500,"items":[{"productId":10,"quantity":2}]}` | 201 + `Location`, the priced order |
| GET | `/api/orders/{id}` | | the order |
| GET | `/api/orders/number/{orderNumber}` | | the order |
| GET | `/api/orders` | `customerId`, `status`, `page` (0+), `size` (1-100, default 20) | page of orders, newest first |
| PATCH | `/api/orders/{id}/status` | `{"status":"CONFIRMED"}` | the order |
| PATCH | `/api/orders/{id}/payment-status` | `{"paymentStatus":"PAID"}` (ADMIN) | the order |

The client sends only `customerId`, optional `discountAmount`, and `productId` + `quantity` per item.
Rates, making charges, tax, totals and `createdBy` are never taken from the request.

## Pricing

Same rules as the billing module's `BillingCalculatorService`, so an order and its invoice match:

1. **Metal value per piece** = product `netWeight` x current rate from the gold-rate module (`MetalRateService.calculateMetalValue`).
2. **Making charge per piece** from the product: `PER_GRAM` = netWeight x value, `PERCENTAGE` = metal value x value / 100, `FIXED` = value.
3. **Line total** = (metal value + making charge) x quantity.
4. **Subtotal** = sum of line totals. **Discount** is a flat amount and cannot exceed the subtotal.
5. **Tax** = (subtotal - discount) x `billing.tax.rate-percent` (default 3, GST on jewellery), once on the whole order.
6. **Total** = (subtotal - discount) + tax.

All amounts are `BigDecimal`, rounded to 2 decimals with `HALF_UP`. The rate id, rate, metal value and
making charge are stored on each item, so later rate or product changes do not alter past orders.

## Checks on create

| Problem | Response |
|---|---|
| Missing/invalid fields, empty items, quantity < 1, negative discount | 400 with `fieldErrors` |
| Same product listed twice | 400 (use `quantity`) |
| Customer not found / inactive | 404 / 400 |
| Product not found / inactive | 404 / 400 |
| No gold rate for the product's metal and purity | 404 |
| Not enough stock, or no inventory record | 409 / 404 |
| Discount above subtotal | 400 |

## Lifecycle

```
PENDING -> CONFIRMED -> IN_PROGRESS -> READY_FOR_BILLING -> COMPLETED -> DELIVERED
   |            \______________\__________________\
   +-> REJECTED                 +--> CANCELLED (from PENDING up to READY_FOR_BILLING)
```

Confirming also re-checks the customer: if they were deactivated while the order was `PENDING`, the confirm
returns 400 (the order can still be cancelled or rejected).

Payment: `UNPAID -> PARTIALLY_PAID -> PAID -> REFUNDED` (also `UNPAID -> PAID`, `PARTIALLY_PAID -> REFUNDED`,
and `PAID -> PARTIALLY_PAID` when part of a fully paid order is refunded and money is still held).
A cancelled or rejected order can only be moved to `REFUNDED`. Any other move returns 400.
Orders use optimistic locking; if two people change the same order at once, the second gets 409.

## Inventory integration

Stock moves **inside the same database transaction as the status change**: `OrderService` calls
`InventoryService.processOrderEvent` directly, which uses inventory's atomic deduct/restore.

- `PENDING -> CONFIRMED` deducts stock. If any item no longer has enough stock (for example another
  order was confirmed first), the confirm is rolled back: 409, the order stays `PENDING`, no stock moves.
- `CONFIRMED / IN_PROGRESS / READY_FOR_BILLING -> CANCELLED` restores exactly what was deducted.
- Cancelling a `PENDING` order moves nothing (no stock was taken).

So two orders can never be confirmed against the same pieces.

### Kafka

After the commit, the same event is also sent to topic `order-events` (`order.kafka.events-topic`),
keyed by order number, for other listeners:

```json
{"event_id":"<uuid>","event_type":"OrderConfirmed","order_id":"ORD-20261218-7KQ2M9XA",
 "occurred_at":"2026-12-18T05:00:00Z","items":[{"product_id":10,"quantity":2}]}
```

- **OrderConfirmed** on confirm, **OrderCancelled** on cancelling an order that held stock; nothing otherwise.
- Inventory's own listener on this topic sees the `event_id` is already processed and skips it, so stock
  is never moved twice.
- If the app stops between the commit and the Kafka send, only the notification is lost; stock is already correct.

Stock is also checked when the order is created, so staff hear early if an item is short.

## Dependencies on other modules

- **Customer**: looked up by id in the `customers` table (`id`, `active`) through `CustomerLookup`.
  The order module does not import customer classes. The customer module must be deployed before orders can be created.
- **Product, gold rate, inventory, audit**: already on `main`.
- **Sales reports** read `orders` (`order_status`, `payment_status`, `subtotal_amount`, `discount_amount`,
  `tax_amount`, `total_amount`, `created_at`) and `order_items` (`product_id`, `quantity`, `net_weight` per piece,
  `line_total`). Do not rename these columns.

## Audit

`ORDER_CREATED`, `ORDER_STATUS_CHANGED` and `ORDER_PAYMENT_STATUS_CHANGED` are written to the audit log with the acting user.

Payment status changed by the application itself, with no logged-in user (the payment gateway webhook and the
scheduled reconcile job), goes through `OrderService.updatePaymentStatusFromSystem(id, status, "payment-gateway")`.
It applies the same rules, is not exposed over REST, and records `system:payment-gateway` as the order's
`updated_by` and as the audit row's `actor_email` (with no actor user id). Paths with a logged-in user keep using
`updatePaymentStatus`, so the real user is recorded.

## Tests

- `OrderServiceTest`: pricing, discount/tax, every create check, transitions, events, payments.
- `OrderPricingTest`, `OrderStatusRulesTest`: money rules and allowed moves.
- `OrderControllerTest`: HTTP validation and error codes.
- `OrderAccessControlTest`: role rules with real method security.
- `OrderFlowIntegrationTest`: real database; create, confirm, inventory deducts, cancel, inventory restores.
