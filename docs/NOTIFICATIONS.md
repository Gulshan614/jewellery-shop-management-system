# Notification module

Author: Priyanka (priyankamaharanaa).

Creates notifications from Kafka events and sends them by email.

## What creates a notification

| Kafka topic | Event (published by) | Notification | Recipient |
|---|---|---|---|
| `order-events` | `OrderConfirmed` (Order module) | `ORDER_CONFIRMED` | the order's customer (email looked up through the Order and Customer modules) |
| `order-events` | `OrderCancelled` (Order module) | `ORDER_CANCELLED` | the order's customer |
| `inventory-events` | `LowStockDetected` (Inventory module) | `LOW_STOCK` | `notification.low-stock.recipient` |

- Other order event types are ignored.
- A customer without an email is skipped with a warning.
- If no low-stock recipient is configured, low-stock alerts are skipped.
- Each event's `event_id` is stored as unique, so a redelivered event never creates a second notification.
- Bad events (malformed JSON, missing ids, unknown order or product) go to the dead-letter topic `<topic>.DLT` through the application's shared Kafka error handler, without blocking later events.

The consumers use their own consumer group, `notification-service`, so they get every event independently of the Inventory module.

## Email delivery

Notifications are saved with status `CREATED`. When email is enabled, a scheduler (every 30 s) sends them:
- on success, the status becomes `SENT`;
- on failure, it becomes `RETRY_PENDING` with a growing delay (30 s, 60 s, ...);
- after 3 failed attempts, it becomes `FAILED`, and the last error is kept in `lastError`.

## Configuration

| Setting / environment variable | Default | Meaning |
|---|---|---|
| `NOTIFICATION_EMAIL_ENABLED` | `false` | Turn email sending on |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD` | empty, `587` | SMTP server (for Gmail: `smtp.gmail.com`, `587`, an app password) |
| `NOTIFICATION_LOW_STOCK_RECIPIENT` | empty | Email that receives low-stock alerts |
| `notification.kafka.consumer-group-id` | `notification-service` | Kafka consumer group |

With the defaults, the app starts without any mail settings. Notifications are still created and visible through the API, just not emailed.

## API (ADMIN only)

| Method | URL | Purpose |
|---|---|---|
| GET | `/api/notifications` | All notifications, newest first |
| GET | `/api/notifications/{id}` | One notification |
| GET | `/api/notifications/recipient?email=` | By recipient |
| GET | `/api/notifications/type?type=ORDER_CONFIRMED` | By type |
| POST | `/api/notifications` | Manual notification `{ "recipient", "type", "message" }` |

Notification fields: `id, eventId, recipient, type, message, status, attemptCount, lastError, nextAttemptAt, sentAt, createdAt`.

## Tests

- `NotificationConsumerTest`: event handling, using the Order module's real event JSON.
- `NotificationRetrySchedulerTest`: sent, retry and failed states.
- `NotificationEndToEndTest`: embedded Kafka. It covers:
  - real order confirm and cancel, and real low stock;
  - a duplicate delivery and a broken message;
  - admin-only access, and that the old `/test` endpoints are removed.
