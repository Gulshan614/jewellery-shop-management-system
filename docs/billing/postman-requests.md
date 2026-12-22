# Billing Postman Requests (for Payment and QA)

Base URL: `http://localhost:8080`. In Postman, put the method in the dropdown and only the address in the URL box. In the Body tab choose raw and JSON. For every request except the login, open the Authorization tab, choose Bearer Token, and paste the token.

The examples assume a fresh database, so the first id of everything is 1.

## Setup

1. Start MySQL and set the environment variables from the main README in the same PowerShell window. Never paste or screenshot passwords.
2. Run `.\mvnw spring-boot:run` and wait for the Started line. Kafka connection warnings are normal when no Kafka server runs.
3. Log in (below) and use the token.

## 1. Data the order needs

An invoice needs a confirmed order. An order needs a customer, a product, a gold rate and stock. These requests belong to other modules, so check their own docs if a field changes.

**Login** `POST /api/auth/login`

```json
{
  "email": "YOUR_ADMIN_EMAIL",
  "password": "YOUR_ADMIN_PASSWORD"
}
```

**Gold rate (ADMIN)** `POST /api/metal-rates`

```json
{
  "metalType": "GOLD",
  "purity": "K22",
  "ratePerGram": 6000.00,
  "remarks": "demo rate"
}
```

Check it with `GET /api/metal-rates/current?metalType=GOLD&purity=K22`.

**Product (ADMIN)** `POST /api/products`

```json
{
  "name": "Gold Ring",
  "category": "Rings",
  "metalType": "GOLD",
  "purity": "K22",
  "grossWeight": 10.000,
  "stoneWeight": 0.000,
  "makingChargeType": "FIXED",
  "makingChargeValue": 5000.00
}
```

**Inventory stock (ADMIN)** `POST /api/inventory`

```json
{
  "productId": 1,
  "initialQuantity": 10,
  "reorderLevel": 2
}
```

**Customer** `POST /api/customers`

```json
{
  "name": "Demo Customer",
  "phone": "9876543210",
  "email": "demo.customer@example.com",
  "address": "12 MG Road, Bengaluru"
}
```

Phone must be exactly 10 digits.

## 2. Order

**Create the order** `POST /api/orders`

```json
{
  "customerId": 1,
  "discountAmount": 100.00,
  "items": [
    { "productId": 1, "quantity": 2 }
  ]
}
```

The client sends only the customer, an optional discount, and product and quantity. The server prices the order. Note the `id` and the totals in the response.

**Confirm the order** `PATCH /api/orders/1/status`

```json
{ "status": "CONFIRMED" }
```

Confirming deducts stock. Without a Kafka server this request can be slow, because Order sends a message after the status change.

## 3. Invoice requests

| Request | Expected result |
|---------|-----------------|
| `POST /api/billing/invoices` with `{"orderId": 1}` | 201. The invoice subtotal, discount, tax and grand total equal the order's subtotalAmount, discountAmount, taxAmount and totalAmount. Customer details and item quantity are filled. |
| Same request again | 409 (active invoice already exists) |
| `POST /api/billing/invoices` with `{"orderId": 888888}` | 404 |
| `POST /api/billing/invoices` with `{}` | 400, fieldErrors has `orderId` |
| `POST /api/billing/invoices` for a PENDING order | 400 |
| `POST /api/billing/invoices` for a CANCELLED order | 400 |
| Body with extra fields such as `customerId`, `items` or `ratePerGram` | The extra fields are not used. The invoice always shows the order's values. |
| `GET /api/billing/invoices/1` | 200 |
| `GET /api/billing/invoices/by-number/INV-000001` | 200 |
| `GET /api/billing/invoices/by-number/INV-999999` | 404 |
| `GET /api/billing/invoices?orderId=1` | 200, list of invoices of the order |
| `GET /api/billing/invoices/1/print` | 200, printable HTML with quantity and customer details (use the Preview tab) |
| Any request without a token | 401 |

## 4. Cancel an invoice (ADMIN only)

`PATCH /api/billing/invoices/1/status`

```json
{ "status": "CANCELLED" }
```

| Case | Expected result |
|------|-----------------|
| ADMIN token | 200 |
| SALES_STAFF token | 403 |
| Body with PAID or GENERATED | 400 (PAID is set only by Payment) |
| Invoice that has payments | Blocked by Payment's cancellation check |

After cancelling, `POST /api/billing/invoices` with the same `orderId` works again and creates a new invoice number.

**Create a sales-staff user (ADMIN)** `POST /api/admin/sales_staff`

```json
{
  "name": "Demo Staff",
  "email": "demo.staff@example.com",
  "password": "YOUR_STAFF_PASSWORD"
}
```

Log in with this user to get a SALES_STAFF token. SALES_STAFF can calculate, create, read and print invoices, but cannot cancel.

## 5. Price preview

`POST /api/billing/calculate`

```json
{
  "items": [
    {
      "productId": 1,
      "netWeight": 10.000,
      "ratePerGram": 6000.00,
      "makingChargeType": "PER_GRAM",
      "makingChargeValue": 500.00
    }
  ],
  "discountType": "PERCENTAGE",
  "discountValue": 10
}
```

Expect subtotal 65000.00, discount 6500.00, taxable 58500.00, tax 1755.00, grand total 60255.00 (with the default 3% tax). A calculated amount above 999999999999.99 returns 400.

## 6. Shared error responses

| Request | Expected result |
|---------|-----------------|
| `GET /api/does-not-exist` | 404 |
| `DELETE /api/billing/invoices/1` | 405 |
| A POST with Content-Type `text/plain` | 415 |
| `GET /api/billing/invoices` without `orderId` | 400 |

## 7. Parallel requests check (PowerShell)

This sends 5 invoice requests for the same confirmed order at the same moment. Use an order that has no active invoice yet. Paste an admin token when asked, and do not share a screenshot of it.

```powershell
$token = Read-Host "Paste admin token"
$jobs = 1..5 | ForEach-Object {
  Start-Job -ArgumentList $token -ScriptBlock {
    param($t)
    try {
      (Invoke-WebRequest -Uri "http://localhost:8080/api/billing/invoices" -Method Post -ContentType "application/json" -Headers @{Authorization = "Bearer $t"} -Body '{"orderId":1}' -UseBasicParsing).StatusCode
    } catch {
      $_.Exception.Response.StatusCode.value__
    }
  }
}
$jobs | Wait-Job | Receive-Job
```

Expected: exactly one 201 and four 409. `GET /api/billing/invoices?orderId=1` then lists one invoice.

## 8. Notes for Payment testing

- PAID is set by Payment, not through the public endpoint. Payment adds up the successful payments and calls Billing when the total reaches the invoice grand total.
- A refund that drops the net paid below the grand total moves the invoice from PAID back to GENERATED through `markUnpaid`. Refunds are ADMIN only.
- The create-invoice body is only `orderId`. Old bodies with `customerId` and `items` must be updated, and every request needs a login token.
