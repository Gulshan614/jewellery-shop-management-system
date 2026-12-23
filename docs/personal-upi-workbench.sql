-- In MySQL Workbench, place the cursor in SELECT and press Cmd + Return.
-- Run again after admin verification. Replace 283 for another payment.
SELECT p.id AS payment_id, p.amount, p.status AS payment_status,
       i.id AS invoice_id, i.grand_total, i.status AS invoice_status,
       o.id AS order_id, o.payment_status AS order_payment_status,
       p.verified_at
FROM Jewellery_Shop.payments p
JOIN Jewellery_Shop.invoices i ON i.id = p.invoice_id
JOIN Jewellery_Shop.orders o ON o.id = i.order_id
WHERE p.id = 283 AND p.personal_upi_token IS NOT NULL;
