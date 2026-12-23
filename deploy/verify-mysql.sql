-- Read only. Every check must return zero before cutover.
SELECT 'invoice_active_key' AS check_name, COUNT(*) AS problems FROM invoices
WHERE NOT(active_order_id <=> CASE WHEN status IN ('GENERATED','PAID') THEN order_id END)
UNION ALL SELECT 'duplicate_active', COUNT(*) FROM (
 SELECT order_id FROM invoices WHERE status IN ('GENERATED','PAID') GROUP BY order_id HAVING COUNT(*) > 1
) duplicates
UNION ALL SELECT 'missing_unique_key', IF(COUNT(*)=0,1,0) FROM (
 SELECT index_name FROM information_schema.statistics WHERE table_schema=DATABASE()
 AND table_name='invoices' AND non_unique=0 GROUP BY index_name
 HAVING COUNT(*)=1 AND MAX(column_name)='active_order_id'
) indexes_found
UNION ALL SELECT 'invoice_order', COUNT(*) FROM invoices i LEFT JOIN orders o ON o.id=i.order_id
 WHERE o.id IS NULL OR o.customer_id<>i.customer_id OR (o.order_status='CANCELLED' AND i.status<>'CANCELLED')
UNION ALL SELECT 'payment_invoice', COUNT(*) FROM payments p LEFT JOIN invoices i ON i.id=p.invoice_id
 WHERE i.id IS NULL OR p.refunded_amount<0 OR p.refunded_amount>p.amount
UNION ALL SELECT 'stock_product', COUNT(*) FROM inventory s LEFT JOIN products p ON p.id=s.product_id
 WHERE p.id IS NULL OR s.available_quantity<0
UNION ALL SELECT 'bill_totals',COUNT(*) FROM invoices i LEFT JOIN (
 SELECT invoice_id, SUM(IF(status IN ('COMPLETED','PARTIALLY_REFUNDED'),amount-refunded_amount,0)) AS received,
 SUM(IF(status='PENDING',amount,0)) AS reserved FROM payments GROUP BY invoice_id
) r ON r.invoice_id=i.id
 WHERE (i.status='PAID' AND COALESCE(r.received,0)<>i.grand_total)
 OR (i.status='CANCELLED' AND COALESCE(r.received+r.reserved,0)<>0)
 OR COALESCE(r.received+r.reserved,0)>i.grand_total;
