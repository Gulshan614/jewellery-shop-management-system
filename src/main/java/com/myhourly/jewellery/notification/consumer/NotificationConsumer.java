package com.myhourly.jewellery.notification.consumer;

import java.time.Instant;
import java.time.format.DateTimeParseException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import com.myhourly.jewellery.customer.dto.CustomerResponseDto;
import com.myhourly.jewellery.customer.service.CustomerService;
import com.myhourly.jewellery.notification.dto.LowStockEvent;
import com.myhourly.jewellery.notification.dto.OrderEvent;
import com.myhourly.jewellery.notification.service.NotificationService;
import com.myhourly.jewellery.order.dto.OrderResponse;
import com.myhourly.jewellery.order.service.OrderService;
import com.myhourly.jewellery.product.service.ProductService;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns Kafka events into notifications.
 * <ul>
 *   <li>order-events (published by the Order module): OrderConfirmed and OrderCancelled become an
 *       email to the order's customer. The event carries the order number, so the customer's email is
 *       looked up through the Order and Customer modules.</li>
 *   <li>inventory-events (published by the Inventory module): LowStockDetected becomes an alert to
 *       the configured low-stock recipient.</li>
 * </ul>
 * Errors follow the application's shared Kafka error handler (InventoryKafkaConfig): an
 * IllegalArgumentException or a missing order/product goes straight to the dead-letter topic,
 * anything else is retried first. The notification event_id is unique, so a redelivered event
 * never creates a second notification.
 */
@Component
public class NotificationConsumer {

	private static final Logger log = LoggerFactory.getLogger(NotificationConsumer.class);

	private final JsonMapper jsonMapper;
	private final NotificationService notificationService;
	private final ProductService productService;
	private final OrderService orderService;
	private final CustomerService customerService;
	private final String lowStockRecipient;

	public NotificationConsumer(JsonMapper jsonMapper, NotificationService notificationService,
			ProductService productService, OrderService orderService, CustomerService customerService,
			@Value("${notification.low-stock.recipient:}") String lowStockRecipient) {
		this.jsonMapper = jsonMapper;
		this.notificationService = notificationService;
		this.productService = productService;
		this.orderService = orderService;
		this.customerService = customerService;
		this.lowStockRecipient = lowStockRecipient;
	}

	// ================= ORDER EVENT CONSUMER =================

	@KafkaListener(
			id = "notification-order-events",
			topics = "${app.kafka.order-topic:order-events}",
			groupId = "${notification.kafka.consumer-group-id:notification-service}",
			properties = "auto.offset.reset=earliest"
	)
	public void consumeOrderEvent(@Payload String json) {
		OrderEvent event = read(json, OrderEvent.class);

		// 1. Validate event ID
		if (event.getEventId() == null || event.getEventId().isBlank()) {
			throw new IllegalArgumentException("Event ID is required");
		}

		// 2. Only confirmed and cancelled orders are notified. Other event types are ignored, so the
		// Order module can add new events without breaking this consumer.
		String status;
		if (OrderEvent.ORDER_CONFIRMED.equals(event.getEventType())) {
			status = "CONFIRMED";
		} else if (OrderEvent.ORDER_CANCELLED.equals(event.getEventType())) {
			status = "CANCELLED";
		} else {
			log.debug("Order event {} of type {} needs no notification", event.getEventId(), event.getEventType());
			return;
		}

		// 3. Validate order number
		if (event.getOrderNumber() == null || event.getOrderNumber().isBlank()) {
			throw new IllegalArgumentException("Order number (order_id) is required");
		}

		// 4. Find the customer's email (internal service calls, no REST API or JWT needed)
		OrderResponse order = orderService.getByOrderNumber(event.getOrderNumber());
		CustomerResponseDto customer = customerService.getCustomerById(order.customerId());
		String email = customer.getEmail();
		if (email == null || email.isBlank()) {
			log.warn("Order {} {}: customer {} has no email, notification skipped",
					event.getOrderNumber(), status, order.customerId());
			return;
		}

		// 5. Create notification
		boolean created = notificationService.createFromEvent(
				event.getEventId(),
				email,
				"ORDER_" + status,
				"Dear " + customer.getName() + ", your jewellery order " + event.getOrderNumber()
						+ " is " + status.toLowerCase() + ".");
		if (created) {
			log.info("Order {} notification created for order {}", status, event.getOrderNumber());
		}
	}

	// ================= LOW STOCK VALIDATIONS =================

	private void validateOccurredAt(String occurredAt) {
		if (occurredAt == null || occurredAt.isBlank()) {
			throw new IllegalArgumentException("Low-stock event occurred_at is required");
		}
		try {
			Instant.parse(occurredAt);
		} catch (DateTimeParseException ex) {
			throw new IllegalArgumentException(
					"Invalid occurred_at timestamp. Expected ISO-8601 UTC format", ex);
		}
	}

	// Product ID must be greater than zero
	private void validateProductId(Long productId) {
		if (productId == null || productId <= 0) {
			throw new IllegalArgumentException("Invalid product_id. Product ID must be greater than 0");
		}
	}

	// ================= LOW STOCK EVENT CONSUMER =================

	@KafkaListener(
			id = "notification-low-stock-events",
			topics = "${app.kafka.low-stock-topic:inventory-events}",
			groupId = "${notification.kafka.consumer-group-id:notification-service}",
			properties = "auto.offset.reset=earliest"
	)
	public void consumeLowStockEvent(@Payload String json) {
		LowStockEvent event = read(json, LowStockEvent.class);

		// 1. Validate event ID
		if (event.getEventId() == null || event.getEventId().isBlank()) {
			throw new IllegalArgumentException("Event ID is required");
		}

		// 2. Validate event type
		if (!"LowStockDetected".equals(event.getEventType())) {
			throw new IllegalArgumentException("Unsupported event type");
		}

		// 3. Validate event version
		if (event.getEventVersion() != 1) {
			throw new IllegalArgumentException("Unsupported event version");
		}

		// 4. Validate occurred_at timestamp
		validateOccurredAt(event.getOccurredAt());

		// 5. Validate product ID
		validateProductId(event.getProductId());

		// 6. Validate stock quantities
		if (event.getAvailableQuantity() < 0 || event.getReorderLevel() < 0) {
			throw new IllegalArgumentException("Invalid stock information. Quantities cannot be negative");
		}

		// 7. Validate stock quantity against reorder level
		if (event.getAvailableQuantity() > event.getReorderLevel()) {
			throw new IllegalArgumentException("Available quantity is above reorder level");
		}

		// 8. Validate product existence using ProductService (internal call, no REST API or JWT)
		productService.getById(event.getProductId());

		// 9. No recipient configured: nothing to notify
		if (lowStockRecipient == null || lowStockRecipient.isBlank()) {
			log.warn("Low stock for product {} but notification.low-stock.recipient is not set; skipped",
					event.getProductId());
			return;
		}

		// 10. Create notification only after all validations pass
		boolean created = notificationService.createFromEvent(
				event.getEventId(),
				lowStockRecipient,
				"LOW_STOCK",
				"Low stock alert: Product ID " + event.getProductId()
						+ ". Available quantity: " + event.getAvailableQuantity()
						+ ", reorder level: " + event.getReorderLevel() + ".");
		if (created) {
			log.info("Low-stock notification created for product {}", event.getProductId());
		}
	}

	private <T> T read(String json, Class<T> type) {
		try {
			T event = jsonMapper.readValue(json, type);
			if (event == null) {
				throw new IllegalArgumentException("Event message is empty");
			}
			return event;
		} catch (JacksonException e) {
			throw new IllegalArgumentException("Malformed event: " + e.getOriginalMessage(), e);
		}
	}
}
