package com.myhourly.jewellery.order.event;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.myhourly.jewellery.order.entity.Order;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Message sent on the {@code order-events} Kafka topic when an order's stock must move.
 * The field names follow the inventory module's contract (inventory/event/OrderEvent):
 * OrderConfirmed deducts stock, OrderCancelled gives it back. order_id carries the order number.
 */
public record OrderStockEvent(
        @JsonProperty("event_id") String eventId,
        @JsonProperty("event_type") String eventType,
        @JsonProperty("order_id") String orderId,
        @JsonProperty("occurred_at") Instant occurredAt,
        @JsonProperty("items") List<Item> items
) {

    public static final String ORDER_CONFIRMED = "OrderConfirmed";
    public static final String ORDER_CANCELLED = "OrderCancelled";

    public record Item(
            @JsonProperty("product_id") Long productId,
            @JsonProperty("quantity") int quantity
    ) {
    }

    public static OrderStockEvent confirmed(Order order, Instant now) {
        return of(ORDER_CONFIRMED, order, now);
    }

    public static OrderStockEvent cancelled(Order order, Instant now) {
        return of(ORDER_CANCELLED, order, now);
    }

    private static OrderStockEvent of(String type, Order order, Instant now) {
        List<Item> items = order.getItems().stream()
                .map(item -> new Item(item.getProductId(), item.getQuantity()))
                .toList();
        return new OrderStockEvent(UUID.randomUUID().toString(), type, order.getOrderNumber(), now, items);
    }
}
