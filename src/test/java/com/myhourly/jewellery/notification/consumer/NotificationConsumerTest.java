package com.myhourly.jewellery.notification.consumer;

import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.customer.dto.CustomerResponseDto;
import com.myhourly.jewellery.customer.service.CustomerService;
import com.myhourly.jewellery.notification.service.NotificationService;
import com.myhourly.jewellery.order.dto.OrderResponse;
import com.myhourly.jewellery.order.event.OrderStockEvent;
import com.myhourly.jewellery.order.service.OrderService;
import com.myhourly.jewellery.product.service.ProductService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationConsumerTest {

    private static final String ORDER_NUMBER = "ORD-20261224-0001";
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();

    private NotificationService notifications;
    private OrderService orders;
    private CustomerService customers;
    private ProductService products;

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationService.class);
        orders = mock(OrderService.class);
        customers = mock(CustomerService.class);
        products = mock(ProductService.class);
        when(notifications.createFromEvent(anyString(), anyString(), anyString(), anyString())).thenReturn(true);
    }

    private NotificationConsumer consumer(String lowStockRecipient) {
        return new NotificationConsumer(json, notifications, products, orders, customers, lowStockRecipient);
    }

    private void orderBelongsTo(String email) {
        OrderResponse order = mock(OrderResponse.class);
        when(order.customerId()).thenReturn(7L);
        when(orders.getByOrderNumber(ORDER_NUMBER)).thenReturn(order);
        CustomerResponseDto customer = new CustomerResponseDto();
        customer.setId(7L);
        customer.setName("Anita");
        customer.setEmail(email);
        when(customers.getCustomerById(7L)).thenReturn(customer);
    }

    /** The exact JSON the Order module publishes (same record and same Jackson settings). */
    private String orderEvent(String eventId, String type) {
        return json.writeValueAsString(new OrderStockEvent(eventId, type, ORDER_NUMBER,
                Instant.parse("2026-12-24T05:00:00Z"), List.of(new OrderStockEvent.Item(1L, 2))));
    }

    @Test
    void orderConfirmedFromTheOrderModuleNotifiesTheCustomer() {
        orderBelongsTo("anita@example.com");

        consumer("").consumeOrderEvent(orderEvent("e-1", OrderStockEvent.ORDER_CONFIRMED));

        verify(notifications).createFromEvent(eq("e-1"), eq("anita@example.com"), eq("ORDER_CONFIRMED"),
                contains(ORDER_NUMBER + " is confirmed"));
    }

    @Test
    void orderCancelledNotifiesTheCustomer() {
        orderBelongsTo("anita@example.com");

        consumer("").consumeOrderEvent(orderEvent("e-2", OrderStockEvent.ORDER_CANCELLED));

        verify(notifications).createFromEvent(eq("e-2"), eq("anita@example.com"), eq("ORDER_CANCELLED"),
                contains(ORDER_NUMBER + " is cancelled"));
    }

    @Test
    void otherOrderEventTypesAreIgnored() {
        consumer("").consumeOrderEvent(orderEvent("e-3", "OrderShipped"));

        verify(notifications, never()).createFromEvent(any(), any(), any(), any());
        verify(orders, never()).getByOrderNumber(any());
    }

    @Test
    void customerWithoutEmailIsSkippedNotFailed() {
        orderBelongsTo(" ");

        consumer("").consumeOrderEvent(orderEvent("e-4", OrderStockEvent.ORDER_CONFIRMED));

        verify(notifications, never()).createFromEvent(any(), any(), any(), any());
    }

    @Test
    void unknownOrderFailsSoTheEventGoesToTheDeadLetterTopic() {
        when(orders.getByOrderNumber(ORDER_NUMBER)).thenThrow(new ResourceNotFoundException("no order"));

        assertThatThrownBy(() -> consumer("").consumeOrderEvent(orderEvent("e-5", OrderStockEvent.ORDER_CONFIRMED)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void orderEventWithoutEventIdOrOrderNumberIsRejected() {
        assertThatThrownBy(() -> consumer("").consumeOrderEvent(
                "{\"event_type\":\"OrderConfirmed\",\"order_id\":\"" + ORDER_NUMBER + "\"}"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Event ID");
        assertThatThrownBy(() -> consumer("").consumeOrderEvent(
                "{\"event_id\":\"e-6\",\"event_type\":\"OrderConfirmed\"}"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Order number");
    }

    @Test
    void malformedJsonIsRejected() {
        assertThatThrownBy(() -> consumer("").consumeOrderEvent("not json"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Malformed");
        assertThatThrownBy(() -> consumer("x@shop.test").consumeLowStockEvent("{broken"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private String lowStock(String eventId, String type, int available, int reorder) {
        return "{\"event_id\":\"" + eventId + "\",\"event_type\":\"" + type + "\",\"event_version\":1,"
                + "\"occurred_at\":\"2026-12-24T05:00:00Z\",\"product_id\":3,"
                + "\"available_quantity\":" + available + ",\"reorder_level\":" + reorder + "}";
    }

    @Test
    void lowStockAlertGoesToTheConfiguredRecipient() {
        consumer("stock@shop.test").consumeLowStockEvent(lowStock("l-1", "LowStockDetected", 2, 5));

        verify(products).getById(3L);
        verify(notifications).createFromEvent(eq("l-1"), eq("stock@shop.test"), eq("LOW_STOCK"),
                contains("Available quantity: 2"));
    }

    @Test
    void lowStockWithoutRecipientIsSkipped() {
        consumer("").consumeLowStockEvent(lowStock("l-2", "LowStockDetected", 2, 5));

        verify(notifications, never()).createFromEvent(any(), any(), any(), any());
    }

    @Test
    void invalidLowStockEventsAreRejected() {
        NotificationConsumer consumer = consumer("stock@shop.test");
        assertThatThrownBy(() -> consumer.consumeLowStockEvent(lowStock("l-3", "SomethingElse", 2, 5)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> consumer.consumeLowStockEvent(lowStock("l-4", "LowStockDetected", 9, 5)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("above reorder level");
        verify(notifications, never()).createFromEvent(any(), any(), any(), any());
    }

    @Test
    void duplicateEventIsReportedButNotAnError() {
        orderBelongsTo("anita@example.com");
        when(notifications.createFromEvent(anyString(), anyString(), anyString(), anyString())).thenReturn(false);

        consumer("").consumeOrderEvent(orderEvent("e-7", OrderStockEvent.ORDER_CONFIRMED));

        verify(notifications).createFromEvent(eq("e-7"), anyString(), anyString(), anyString());
    }
}
