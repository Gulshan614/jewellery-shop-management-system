-- Investigate nonzero counts before retrying collections. No customer data.
SELECT CURRENT_TIMESTAMP AS checked_at,
 (SELECT COUNT(*) FROM gateway_webhook_events WHERE processed=0 AND received_at<NOW()-INTERVAL 5 MINUTE) AS delayed_events,
 (SELECT COUNT(*) FROM gateway_payment_attempts WHERE state='review') AS manual_review,
 (SELECT COUNT(*) FROM payments WHERE gateway_managed=1 AND status='PENDING' AND created_at<NOW()-INTERVAL 30 MINUTE) AS stale_pending;
