package com.myhourly.jewellery.order;

import com.myhourly.jewellery.common.exception.InsufficientStockException;
import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.inventory.dto.CreateInventoryRequest;
import com.myhourly.jewellery.inventory.kafka.OrderEventConsumer;
import com.myhourly.jewellery.inventory.service.InventoryService;
import com.myhourly.jewellery.metalrate.entity.MetalRate;
import com.myhourly.jewellery.metalrate.repository.MetalRateRepository;
import com.myhourly.jewellery.order.dto.CreateOrderRequest;
import com.myhourly.jewellery.order.dto.OrderItemRequest;
import com.myhourly.jewellery.order.dto.OrderResponse;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.service.OrderService;
import com.myhourly.jewellery.product.entity.Product;
import com.myhourly.jewellery.product.enums.MakingChargeType;
import com.myhourly.jewellery.product.enums.MetalType;
import com.myhourly.jewellery.product.enums.Purity;
import com.myhourly.jewellery.product.repository.ProductRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * Full flow against the real database: price an order from product + gold-rate data, confirm it,
 * hand the published event to the inventory consumer, and check stock goes down and back up.
 */
@SpringBootTest
@ActiveProfiles("test")
class OrderFlowIntegrationTest {

    /** Seeded by InitialAdminInitializer from application-test.properties; audit logging needs a real user. */
    private static final String ADMIN = "admin@test.local";

    @SuppressWarnings("rawtypes")
    @MockitoBean
    KafkaTemplate kafkaTemplate;

    @Autowired OrderService orderService;
    @Autowired OrderEventConsumer inventoryConsumer;
    @Autowired InventoryService inventoryService;
    @Autowired ProductRepository productRepository;
    @Autowired MetalRateRepository metalRateRepository;
    @Autowired JdbcTemplate jdbc;

    private Long productId;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                ADMIN, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));

        // The customers table belongs to the customer module. When that module is present, Hibernate
        // creates the table; otherwise create one with the same required columns so the rows below fit both.
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS customers (
                    id BIGINT PRIMARY KEY,
                    name VARCHAR(100) NOT NULL,
                    phone VARCHAR(10) NOT NULL,
                    email VARCHAR(150) NOT NULL,
                    address VARCHAR(255) NOT NULL,
                    active BOOLEAN NOT NULL,
                    created_at TIMESTAMP NOT NULL)
                """);
        jdbc.update("""
                MERGE INTO customers (id, name, phone, email, address, active, created_at) KEY (id) VALUES
                    (1, 'Active Customer', '9000000001', 'active@order.test', 'Test address', TRUE, CURRENT_TIMESTAMP),
                    (2, 'Inactive Customer', '9000000002', 'inactive@order.test', 'Test address', FALSE, CURRENT_TIMESTAMP)
                """);

        if (metalRateRepository.count() == 0) {
            MetalRate rate = new MetalRate();
            rate.setMetalType(MetalType.GOLD);
            rate.setPurity(Purity.K22);
            rate.setRatePerGram(new BigDecimal("7000.00"));
            rate.setEffectiveFrom(LocalDateTime.now().minusDays(1));
            rate.setCreatedBy(ADMIN);
            metalRateRepository.save(rate);
        }

        Product product = Product.create();
        product.updateDetails("Bangle", "Bangles", MetalType.GOLD, Purity.K22,
                new BigDecimal("12.000"), new BigDecimal("2.000"), MakingChargeType.PER_GRAM, new BigDecimal("500.00"));
        productId = productRepository.save(product).getId();
        inventoryService.createInventory(new CreateInventoryRequest(productId, 5, 1), ADMIN);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @SuppressWarnings("unchecked")
    void orderLifecycleMovesStockThroughInventory() {
        OrderResponse created = orderService.createOrder(
                new CreateOrderRequest(1L, new BigDecimal("500"), List.of(new OrderItemRequest(productId, 2))));

        // 10 g x 7000 = 70000 metal + 10 g x 500 = 5000 making, x2 = 150000; -500 discount; 3% tax on 149500
        assertThat(created.subtotalAmount()).isEqualByComparingTo("150000.00");
        assertThat(created.taxAmount()).isEqualByComparingTo("4485.00");
        assertThat(created.totalAmount()).isEqualByComparingTo("153985.00");
        assertThat(created.createdBy()).isEqualTo(ADMIN);
        verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());

        // Columns read by the sales reports module.
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT order_status, payment_status, subtotal_amount, discount_amount, tax_amount, total_amount, created_at "
                        + "FROM orders WHERE id = ?", created.id());
        assertThat(row.get("order_status")).isEqualTo("PENDING");
        assertThat((BigDecimal) row.get("total_amount")).isEqualByComparingTo("153985.00");
        Map<String, Object> itemRow = jdbc.queryForMap(
                "SELECT product_id, quantity, net_weight, line_total FROM order_items WHERE order_id = ?", created.id());
        assertThat((BigDecimal) itemRow.get("net_weight")).isEqualByComparingTo("10.000");
        assertThat((BigDecimal) itemRow.get("line_total")).isEqualByComparingTo("150000.00");

        // Confirm: inventory deducts 2 of 5 in the same transaction; an OrderConfirmed copy goes to Kafka.
        orderService.updateStatus(created.id(), OrderStatus.CONFIRMED);
        assertThat(availableStock()).isEqualTo(3);
        String confirmed = captureSentEvent(created.orderNumber());
        assertThat(confirmed).contains("\"event_type\":\"OrderConfirmed\"")
                .contains("\"order_id\":\"" + created.orderNumber() + "\"")
                .contains("\"product_id\":" + productId);
        // Inventory's own Kafka listener receiving that copy must not deduct again.
        inventoryConsumer.consume(confirmed);
        assertThat(availableStock()).isEqualTo(3);

        // Cancel: inventory puts the 2 back straight away; the Kafka copy is again a no-op.
        clearInvocations(kafkaTemplate);
        orderService.updateStatus(created.id(), OrderStatus.CANCELLED);
        assertThat(availableStock()).isEqualTo(5);
        String cancelled = captureSentEvent(created.orderNumber());
        assertThat(cancelled).contains("\"event_type\":\"OrderCancelled\"");
        inventoryConsumer.consume(cancelled);
        assertThat(availableStock()).isEqualTo(5);

        assertThat(orderService.getById(created.id()).orderStatus()).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    void rejectedRequestsSaveNothing() {
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM orders", Long.class);

        assertThatThrownBy(() -> orderService.createOrder(
                new CreateOrderRequest(1L, null, List.of(new OrderItemRequest(productId, 6)))))
                .isInstanceOf(InsufficientStockException.class);
        assertThatThrownBy(() -> orderService.createOrder(
                new CreateOrderRequest(404L, null, List.of(new OrderItemRequest(productId, 1)))))
                .isInstanceOf(ResourceNotFoundException.class);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM orders", Long.class)).isEqualTo(before);
    }

    @Test
    void twoOrdersCannotBeConfirmedAgainstTheSameStock() {
        // Both orders fit the 5 in stock when created, but only one can be confirmed.
        OrderResponse first = orderService.createOrder(
                new CreateOrderRequest(1L, null, List.of(new OrderItemRequest(productId, 4))));
        OrderResponse second = orderService.createOrder(
                new CreateOrderRequest(1L, null, List.of(new OrderItemRequest(productId, 4))));

        orderService.updateStatus(first.id(), OrderStatus.CONFIRMED);
        assertThat(availableStock()).isEqualTo(1);

        clearInvocations(kafkaTemplate);
        assertThatThrownBy(() -> orderService.updateStatus(second.id(), OrderStatus.CONFIRMED))
                .isInstanceOf(InsufficientStockException.class);

        // The refused confirm left nothing behind: order still PENDING, stock untouched, nothing sent.
        assertThat(orderService.getById(second.id()).orderStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(availableStock()).isEqualTo(1);
        verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());

        // Once the first order is cancelled, the second one can be confirmed.
        orderService.updateStatus(first.id(), OrderStatus.CANCELLED);
        orderService.updateStatus(second.id(), OrderStatus.CONFIRMED);
        assertThat(availableStock()).isEqualTo(1);
    }

    private int availableStock() {
        return inventoryService.getInventory(productId).getAvailableQuantity();
    }

    @SuppressWarnings("unchecked")
    private String captureSentEvent(String orderNumber) {
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq("order-events"), eq(orderNumber), json.capture());
        return json.getValue();
    }
}
