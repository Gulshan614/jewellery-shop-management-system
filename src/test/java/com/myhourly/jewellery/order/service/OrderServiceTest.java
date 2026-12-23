package com.myhourly.jewellery.order.service;

import com.myhourly.jewellery.audit.enums.AuditAction;
import com.myhourly.jewellery.audit.service.AuditService;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.common.exception.InsufficientStockException;
import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.inventory.event.OrderEvent;
import com.myhourly.jewellery.inventory.service.InventoryService;
import com.myhourly.jewellery.metalrate.dto.MetalValueResponse;
import com.myhourly.jewellery.metalrate.service.MetalRateService;
import com.myhourly.jewellery.order.customer.CustomerLookup;
import com.myhourly.jewellery.order.dto.CreateOrderRequest;
import com.myhourly.jewellery.order.dto.OrderItemRequest;
import com.myhourly.jewellery.order.dto.OrderResponse;
import com.myhourly.jewellery.order.entity.Order;
import com.myhourly.jewellery.order.entity.OrderItem;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.enums.PaymentStatus;
import com.myhourly.jewellery.order.event.OrderStockEvent;
import com.myhourly.jewellery.order.mapper.OrderMapper;
import com.myhourly.jewellery.order.repository.OrderRepository;
import com.myhourly.jewellery.product.entity.Product;
import com.myhourly.jewellery.product.enums.MakingChargeType;
import com.myhourly.jewellery.product.enums.MetalType;
import com.myhourly.jewellery.product.enums.Purity;
import com.myhourly.jewellery.product.repository.ProductRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 18, 10, 30, 0);
    private static final String USER = "staff@shop.com";
    private static final BigDecimal GOLD_RATE = new BigDecimal("7000.00");

    @Mock OrderRepository orderRepository;
    @Mock ProductRepository productRepository;
    @Mock MetalRateService metalRateService;
    @Mock InventoryService inventoryService;
    @Mock CustomerLookup customerLookup;
    @Mock AuditService auditService;
    @Mock ApplicationEventPublisher eventPublisher;

    private OrderService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW.toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
        service = new OrderService(orderRepository, productRepository, metalRateService, inventoryService,
                customerLookup, new OrderMapper(), auditService, eventPublisher, new BigDecimal("3"), clock);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                USER, null, List.of(new SimpleGrantedAuthority("ROLE_SALES_STAFF"))));
        lenient().when(orderRepository.save(any(Order.class))).thenAnswer(inv -> withId(inv.getArgument(0), 42L));
        lenient().when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ create

    @Test
    void createPricesEveryLineOnTheServerAndAppliesTaxAfterDiscount() {
        // Ring: 10 g at 7000/g = 70000, making 500/g = 5000, x2 = 150000
        // Chain: 5 g at 7000/g = 35000, making 10% = 3500, x1 = 38500
        givenActiveCustomer(1L);
        givenProduct(product(10L, "10.000", "0.000", MakingChargeType.PER_GRAM, "500"), "70000.00");
        givenProduct(product(11L, "6.000", "1.000", MakingChargeType.PERCENTAGE, "10"), "35000.00");
        givenStock(true);

        OrderResponse response = service.createOrder(new CreateOrderRequest(1L, new BigDecimal("1000"),
                List.of(new OrderItemRequest(10L, 2), new OrderItemRequest(11L, 1))));

        assertThat(response.id()).isEqualTo(42L);
        assertThat(response.orderNumber()).matches("ORD-20261218-[A-Z0-9]{8}");
        assertThat(response.orderStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(response.paymentStatus()).isEqualTo(PaymentStatus.UNPAID);
        assertThat(response.subtotalAmount()).isEqualByComparingTo("188500.00");
        assertThat(response.discountAmount()).isEqualByComparingTo("1000.00");
        assertThat(response.taxRatePercent()).isEqualByComparingTo("3.00");
        assertThat(response.taxAmount()).isEqualByComparingTo("5625.00");      // 3% of 187500
        assertThat(response.totalAmount()).isEqualByComparingTo("193125.00");
        assertThat(response.createdBy()).isEqualTo(USER);
        assertThat(response.createdAt()).isEqualTo(NOW);

        assertThat(response.items()).hasSize(2);
        var ring = response.items().get(0);
        assertThat(ring.productId()).isEqualTo(10L);
        assertThat(ring.quantity()).isEqualTo(2);
        assertThat(ring.ratePerGram()).isEqualByComparingTo(GOLD_RATE);
        assertThat(ring.metalValue()).isEqualByComparingTo("70000.00");
        assertThat(ring.makingCharge()).isEqualByComparingTo("5000.00");
        assertThat(ring.lineTotal()).isEqualByComparingTo("150000.00");
        assertThat(response.items().get(1).makingCharge()).isEqualByComparingTo("3500.00");
        assertThat(response.items().get(1).lineTotal()).isEqualByComparingTo("38500.00");

        verify(auditService).log(eq(AuditAction.ORDER_CREATED), eq("ORDER"), eq(42L), anyString());
    }

    @Test
    void createWithoutDiscountTaxesTheWholeSubtotal() {
        givenActiveCustomer(1L);
        givenProduct(product(10L, "10.000", "0.000", MakingChargeType.FIXED, "2000"), "70000.00");
        givenStock(true);

        OrderResponse response = service.createOrder(new CreateOrderRequest(1L, null, List.of(new OrderItemRequest(10L, 1))));

        assertThat(response.subtotalAmount()).isEqualByComparingTo("72000.00");
        assertThat(response.discountAmount()).isEqualByComparingTo("0.00");
        assertThat(response.taxAmount()).isEqualByComparingTo("2160.00");
        assertThat(response.totalAmount()).isEqualByComparingTo("74160.00");
    }

    @Test
    void createRejectsDiscountAboveSubtotal() {
        givenActiveCustomer(1L);
        givenProduct(product(10L, "1.000", "0.000", MakingChargeType.FIXED, "0"), "7000.00");
        givenStock(true);

        assertThatThrownBy(() -> service.createOrder(
                new CreateOrderRequest(1L, new BigDecimal("7000.01"), List.of(new OrderItemRequest(10L, 1)))))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("must not exceed the order subtotal");
        verify(orderRepository, never()).save(any());
    }

    @Test
    void createRejectsUnknownCustomer() {
        when(customerLookup.findActiveFlag(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createOrder(new CreateOrderRequest(9L, null, List.of(new OrderItemRequest(10L, 1)))))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Customer not found");
    }

    @Test
    void createRejectsInactiveCustomer() {
        when(customerLookup.findActiveFlag(9L)).thenReturn(Optional.of(false));

        assertThatThrownBy(() -> service.createOrder(new CreateOrderRequest(9L, null, List.of(new OrderItemRequest(10L, 1)))))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("inactive");
    }

    @Test
    void createRejectsUnknownProduct() {
        givenActiveCustomer(1L);
        when(productRepository.findById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createOrder(new CreateOrderRequest(1L, null, List.of(new OrderItemRequest(10L, 1)))))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Product not found");
    }

    @Test
    void createRejectsInactiveProduct() {
        givenActiveCustomer(1L);
        Product product = product(10L, "1.000", "0.000", MakingChargeType.FIXED, "0");
        product.changeStatus(false);
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));

        assertThatThrownBy(() -> service.createOrder(new CreateOrderRequest(1L, null, List.of(new OrderItemRequest(10L, 1)))))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("inactive");
    }

    @Test
    void createRejectsWhenStockIsShort() {
        givenActiveCustomer(1L);
        when(productRepository.findById(10L))
                .thenReturn(Optional.of(product(10L, "1.000", "0.000", MakingChargeType.FIXED, "0")));
        when(inventoryService.checkAvailability(10L, 3)).thenReturn(false);

        assertThatThrownBy(() -> service.createOrder(new CreateOrderRequest(1L, null, List.of(new OrderItemRequest(10L, 3)))))
                .isInstanceOf(InsufficientStockException.class);
        verify(orderRepository, never()).save(any());
    }

    @Test
    void createRejectsTheSameProductTwice() {
        assertThatThrownBy(() -> service.createOrder(new CreateOrderRequest(1L, null,
                List.of(new OrderItemRequest(10L, 1), new OrderItemRequest(10L, 2)))))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("more than once");
    }

    @Test
    void createRequiresAnAuthenticatedUser() {
        SecurityContextHolder.clearContext();
        givenActiveCustomer(1L);

        assertThatThrownBy(() -> service.createOrder(new CreateOrderRequest(1L, null, List.of(new OrderItemRequest(10L, 1)))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void invalidTaxRateStopsStartup() {
        assertThatThrownBy(() -> new OrderService(orderRepository, productRepository, metalRateService, inventoryService,
                customerLookup, new OrderMapper(), auditService, eventPublisher, new BigDecimal("101"), Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class);
    }

    // ------------------------------------------------------------------ status

    @Test
    void confirmDeductsStockInInventoryAndPublishesOrderConfirmed() {
        Order order = existingOrder(OrderStatus.PENDING);
        when(orderRepository.findById(5L)).thenReturn(Optional.of(order));
        givenActiveCustomer(1L);

        OrderResponse response = service.updateStatus(5L, OrderStatus.CONFIRMED);

        assertThat(response.orderStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(response.updatedBy()).isEqualTo(USER);
        ArgumentCaptor<OrderEvent> deducted = ArgumentCaptor.forClass(OrderEvent.class);
        verify(inventoryService).processOrderEvent(deducted.capture());
        assertThat(deducted.getValue().getEventType()).isEqualTo(OrderStockEvent.ORDER_CONFIRMED);
        assertThat(deducted.getValue().getOrderId()).isEqualTo(order.getOrderNumber());
        assertThat(deducted.getValue().getItems()).singleElement()
                .satisfies(item -> assertThat(item.getProductId()).isEqualTo(10L))
                .satisfies(item -> assertThat(item.getQuantity()).isEqualTo(2));

        ArgumentCaptor<OrderStockEvent> event = ArgumentCaptor.forClass(OrderStockEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().eventType()).isEqualTo(OrderStockEvent.ORDER_CONFIRMED);
        assertThat(event.getValue().orderId()).isEqualTo(order.getOrderNumber());
        assertThat(event.getValue().items()).containsExactly(new OrderStockEvent.Item(10L, 2));
        // Same event_id, so inventory's Kafka listener skips the copy as already processed.
        assertThat(event.getValue().eventId()).isEqualTo(deducted.getValue().getEventId());
        verify(auditService).log(eq(AuditAction.ORDER_STATUS_CHANGED), eq("ORDER"), eq(5L), anyString());
    }

    @Test
    void confirmFailsWhenInventoryCannotDeduct() {
        when(orderRepository.findById(5L)).thenReturn(Optional.of(existingOrder(OrderStatus.PENDING)));
        givenActiveCustomer(1L);
        doThrow(new InsufficientStockException("Insufficient stock for product 10 (requested 2)"))
                .when(inventoryService).processOrderEvent(any());

        assertThatThrownBy(() -> service.updateStatus(5L, OrderStatus.CONFIRMED))
                .isInstanceOf(InsufficientStockException.class);
        verify(eventPublisher, never()).publishEvent(any());
        verify(auditService, never()).log(any(), anyString(), anyLong(), anyString());
    }

    @Test
    void confirmIsRejectedWhenTheCustomerWasDeactivated() {
        when(orderRepository.findById(5L)).thenReturn(Optional.of(existingOrder(OrderStatus.PENDING)));
        when(customerLookup.findActiveFlag(1L)).thenReturn(Optional.of(false));

        assertThatThrownBy(() -> service.updateStatus(5L, OrderStatus.CONFIRMED))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("inactive");
        verify(orderRepository, never()).saveAndFlush(any());
        verify(inventoryService, never()).processOrderEvent(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void pendingOrderOfADeactivatedCustomerCanStillBeCancelledOrRejected() {
        when(orderRepository.findById(5L))
                .thenReturn(Optional.of(existingOrder(OrderStatus.PENDING)))
                .thenReturn(Optional.of(existingOrder(OrderStatus.PENDING)));

        assertThat(service.updateStatus(5L, OrderStatus.CANCELLED).orderStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(service.updateStatus(5L, OrderStatus.REJECTED).orderStatus()).isEqualTo(OrderStatus.REJECTED);
        verify(customerLookup, never()).findActiveFlag(anyLong());
    }

    @Test
    void cancellingAConfirmedOrderRestoresStockAndPublishesOrderCancelled() {
        when(orderRepository.findById(5L)).thenReturn(Optional.of(existingOrder(OrderStatus.IN_PROGRESS)));

        service.updateStatus(5L, OrderStatus.CANCELLED);

        ArgumentCaptor<OrderEvent> restored = ArgumentCaptor.forClass(OrderEvent.class);
        verify(inventoryService).processOrderEvent(restored.capture());
        assertThat(restored.getValue().getEventType()).isEqualTo(OrderStockEvent.ORDER_CANCELLED);
        ArgumentCaptor<OrderStockEvent> event = ArgumentCaptor.forClass(OrderStockEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().eventType()).isEqualTo(OrderStockEvent.ORDER_CANCELLED);
    }

    @Test
    void cancellingAPendingOrderMovesNoStock() {
        when(orderRepository.findById(5L)).thenReturn(Optional.of(existingOrder(OrderStatus.PENDING)));

        assertThat(service.updateStatus(5L, OrderStatus.CANCELLED).orderStatus()).isEqualTo(OrderStatus.CANCELLED);
        verify(inventoryService, never()).processOrderEvent(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void laterLifecycleStepsMoveNoStock() {
        when(orderRepository.findById(5L)).thenReturn(Optional.of(existingOrder(OrderStatus.CONFIRMED)));

        service.updateStatus(5L, OrderStatus.IN_PROGRESS);

        verify(inventoryService, never()).processOrderEvent(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void movesThatSkipTheLifecycleAreRejected() {
        when(orderRepository.findById(5L)).thenReturn(Optional.of(existingOrder(OrderStatus.CANCELLED)));

        assertThatThrownBy(() -> service.updateStatus(5L, OrderStatus.COMPLETED))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("cannot move from CANCELLED to COMPLETED");
        verify(orderRepository, never()).saveAndFlush(any());
    }

    @Test
    void unknownOrderIsNotFound() {
        when(orderRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateStatus(99L, OrderStatus.CONFIRMED))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ------------------------------------------------------------------ payment

    @Test
    void paymentFollowsItsLifecycle() {
        when(orderRepository.findById(5L)).thenReturn(Optional.of(existingOrder(OrderStatus.CONFIRMED)));

        assertThat(service.updatePaymentStatus(5L, PaymentStatus.PAID).paymentStatus()).isEqualTo(PaymentStatus.PAID);
        verify(auditService).log(eq(AuditAction.ORDER_PAYMENT_STATUS_CHANGED), eq("ORDER"), eq(5L), anyString());
    }

    @Test
    void refundOfAnUnpaidOrderIsRejected() {
        when(orderRepository.findById(5L)).thenReturn(Optional.of(existingOrder(OrderStatus.CONFIRMED)));

        assertThatThrownBy(() -> service.updatePaymentStatus(5L, PaymentStatus.REFUNDED))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void cancelledOrderCanOnlyBeRefunded() {
        Order order = existingOrder(OrderStatus.PENDING);
        order.changePaymentStatus(PaymentStatus.PARTIALLY_PAID, USER, NOW);
        order.changeStatus(OrderStatus.CANCELLED, USER, NOW);
        when(orderRepository.findById(5L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.updatePaymentStatus(5L, PaymentStatus.PAID))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("only a refund");
        assertThat(service.updatePaymentStatus(5L, PaymentStatus.REFUNDED).paymentStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    void partialRefundOfAPaidOrderMovesItBackToPartiallyPaid() {
        Order order = existingOrder(OrderStatus.CONFIRMED);
        order.changePaymentStatus(PaymentStatus.PAID, USER, NOW);
        when(orderRepository.findById(5L)).thenReturn(Optional.of(order));

        assertThat(service.updatePaymentStatus(5L, PaymentStatus.PARTIALLY_PAID).paymentStatus())
                .isEqualTo(PaymentStatus.PARTIALLY_PAID);
    }

    // ------------------------------------------------------------------ payment, no logged-in user

    @Test
    void systemUpdateNeedsNoLoggedInUserAndIsAuditedAsTheSystem() {
        SecurityContextHolder.clearContext();
        Order order = existingOrder(OrderStatus.CONFIRMED);
        when(orderRepository.findById(5L)).thenReturn(Optional.of(order));

        assertThat(service.updatePaymentStatusFromSystem(5L, PaymentStatus.PAID, "payment-gateway").paymentStatus())
                .isEqualTo(PaymentStatus.PAID);

        assertThat(order.getUpdatedBy()).isEqualTo("system:payment-gateway");
        verify(auditService).logSystem(eq(AuditAction.ORDER_PAYMENT_STATUS_CHANGED), eq("ORDER"), eq(5L),
                eq("ORD-20261218-ABCDEFGH payment UNPAID -> PAID"), eq("payment-gateway"));
        verify(auditService, never()).log(any(), any(), any(), any());
    }

    @Test
    void userUpdateStillFailsWithoutALoggedInUser() {
        SecurityContextHolder.clearContext();
        when(orderRepository.findById(5L)).thenReturn(Optional.of(existingOrder(OrderStatus.CONFIRMED)));

        assertThatThrownBy(() -> service.updatePaymentStatus(5L, PaymentStatus.PAID))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void systemUpdateFollowsTheSameRules() {
        SecurityContextHolder.clearContext();
        when(orderRepository.findById(5L)).thenReturn(Optional.of(existingOrder(OrderStatus.CONFIRMED)));
        assertThatThrownBy(() -> service.updatePaymentStatusFromSystem(5L, PaymentStatus.REFUNDED, "payment-gateway"))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> service.updatePaymentStatusFromSystem(5L, PaymentStatus.UNPAID, "payment-gateway"))
                .isInstanceOf(BusinessValidationException.class);

        Order cancelled = existingOrder(OrderStatus.PENDING);
        cancelled.changePaymentStatus(PaymentStatus.PARTIALLY_PAID, USER, NOW);
        cancelled.changeStatus(OrderStatus.CANCELLED, USER, NOW);
        when(orderRepository.findById(6L)).thenReturn(Optional.of(cancelled));
        assertThatThrownBy(() -> service.updatePaymentStatusFromSystem(6L, PaymentStatus.PAID, "payment-gateway"))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("only a refund");
        verify(auditService, never()).logSystem(any(), any(), any(), any(), any());
    }

    @Test
    void systemUpdateRejectsAnInvalidSourceBeforeTouchingTheOrder() {
        for (String bad : new String[] {null, "", "Payment Gateway", "system:x", "a".repeat(41)}) {
            assertThatThrownBy(() -> service.updatePaymentStatusFromSystem(5L, PaymentStatus.PAID, bad))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        verify(orderRepository, never()).findById(any());
    }

    // ------------------------------------------------------------------ search

    @Test
    void searchValidatesPaging() {
        assertThatThrownBy(() -> service.search(null, null, -1, 20)).isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> service.search(null, null, 0, 0)).isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> service.search(null, null, 0, 101)).isInstanceOf(BusinessValidationException.class);
    }

    // ------------------------------------------------------------------ helpers

    private void givenActiveCustomer(Long id) {
        when(customerLookup.findActiveFlag(id)).thenReturn(Optional.of(true));
    }

    private void givenStock(boolean available) {
        when(inventoryService.checkAvailability(anyLong(), anyInt())).thenReturn(available);
    }

    private void givenProduct(Product product, String metalValue) {
        when(productRepository.findById(product.getId())).thenReturn(Optional.of(product));
        when(metalRateService.calculateMetalValue(eq(MetalType.GOLD), eq(Purity.K22), eq(product.getNetWeight()), isNull()))
                .thenReturn(new MetalValueResponse(MetalType.GOLD, Purity.K22, product.getNetWeight(), 3L, GOLD_RATE,
                        "INR", NOW.minusHours(1), new BigDecimal(metalValue)));
    }

    static Product product(Long id, String gross, String stone, MakingChargeType type, String making) {
        Product product = Product.create();
        product.updateDetails("Item " + id, "Rings", MetalType.GOLD, Purity.K22,
                new BigDecimal(gross), new BigDecimal(stone), type, new BigDecimal(making));
        ReflectionTestUtils.setField(product, "id", id);
        product.generateSku();
        return product;
    }

    private Order existingOrder(OrderStatus status) {
        Order order = new Order("ORD-20261218-ABCDEFGH", 1L, "admin@shop.com", NOW.minusDays(1));
        order.addItem(new OrderItem(10L, "GOLD-000010", "Ring", 2, new BigDecimal("10.000"), 3L, GOLD_RATE,
                new BigDecimal("70000.00"), new BigDecimal("5000.00"), new BigDecimal("150000.00")));
        order.applyTotals(new BigDecimal("150000.00"), new BigDecimal("0.00"), new BigDecimal("3.00"),
                new BigDecimal("4500.00"), new BigDecimal("154500.00"));
        ReflectionTestUtils.setField(order, "id", 5L);
        ReflectionTestUtils.setField(order, "orderStatus", status);
        return order;
    }

    private static Order withId(Order order, Long id) {
        ReflectionTestUtils.setField(order, "id", id);
        return order;
    }
}
