# Billing Postman Requests (for Payment and QA)

Base URL: `http://localhost:8080`. In Postman, put the method in the dropdown and only the address in the URL box. In the Body tab choose raw and JSON.

The create-invoice body here (`orderId` only) applies after the Order and Customer modules are merged into `main`.

## Setup

1. Start MySQL and set the environment variables from the main README in the same PowerShell window. Never paste or screenshot passwords.
2. Run `.\mvnw spring-boot:run` and wait for the Started line.
3. Log in (below) and put the token in the Authorization tab as Bearer Token.

## 1. Login

`POST /api/auth/login`

```json
{
  "email": "YOUR_ADMIN_EMAIL",
  "password": "YOUR_ADMIN_PASSWORD"
}
```

## 2. Create a sales-staff user (as ADMIN)

`POST /api/admin/sales_staff`

```json
{
  "name": "Demo Staff",
  "email": "demo.staff@example.com",
  "password": "YOUR_STAFF_PASSWORD"
}
```

Log in with this user to get a SALES_STAFF token.

## 3. Price preview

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

Expect subtotal 65000.00, discount 6500.00, taxable 58500.00, tax 1755.00, grand total 60255.00 (with the default 3% tax).

## 4. Create a customer

`POST /api/customers`

```json
{
  "name": "Demo Customer",
  "phone": "9876543210",
  "email": "demo.customer@example.com",
  "address": "12 MG Road, Bengaluru"
}
```

Phone must be exactly 10 digits. Note the `id` in the response.

## 5. Create and confirm an order

`POST /api/v1/orders` (the body belongs to the Order module; this is an example)

```json
{
  "customerId": 1,
  "discountAmount": 6500.00,
  "createdBy": "Demo",
  "items": [
    {
      "productId": 1,
      "quantity": 1,
      "netWeight": 10.000,
      "ratePerGramSnapshot": 6000.00,
      "makingChargeSnapshot": 5000.00,
      "taxSnapshot": 1950.00,
      "lineTotal": 66950.00
    }
  ]
}
```

Note the `id` and the `orderNumber` in the response. Then confirm the order, with no body:

`PATCH /api/v1/orders/ORDER_NUMBER/status?status=CONFIRMED`

Replace `ORDER_NUMBER` with the real value. Only CONFIRMED or READY_FOR_BILLING orders can be invoiced.

## 6. Invoice requests

| Request | Expected result |
|---------|-----------------|
| `POST /api/billing/invoices` with `{"orderId": 1}` | 201, grand total 60255.00 |
| Same request again | 409 (active invoice already exists) |
| `GET /api/billing/invoices/1` | 200 |
| `GET /api/billing/invoices/by-number/INV-000001` | 200 |
| `GET /api/billing/invoices?orderId=1` | 200, list of invoices of the order |
| `GET /api/billing/invoices/1/print` | 200, printable HTML |
| `POST /api/billing/invoices` with an unknown `orderId` | 404 |
| `POST /api/billing/invoices` for an order that is not CONFIRMED or READY_FOR_BILLING | 400 |
| Any request without a token | 401 |

## 7. Cancel an invoice (ADMIN only)

`PATCH /api/billing/invoices/1/status`

```json
{
  "status": "CANCELLED"
}
```

| Case | Expected result |
|------|-----------------|
| ADMIN token | 200 |
| SALES_STAFF token | 403 |
| Body with PAID or GENERATED | 400 (PAID is set only by Payment) |
| Invoice that has payments | Blocked by Payment's cancellation check |

After cancelling, `POST /api/billing/invoices` with the same `orderId` works again and creates a new invoice number.

## 8. Notes for Payment testing

- PAID is set by Payment, not through the public endpoint. Payment adds up the successful payments and calls Billing when the total reaches the invoice grand total.
- A refund that drops the net paid below the grand total moves the invoice from PAID back to GENERATED through `markUnpaid`. Refunds are ADMIN only.
- Update your old create-invoice bodies: `customerId` and `items` are replaced by `orderId` only, and every request needs a login token.
