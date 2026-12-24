package com.myhourly.jewellery.order;

import com.myhourly.jewellery.audit.entity.AuditLog;
import com.myhourly.jewellery.audit.enums.AuditAction;
import com.myhourly.jewellery.audit.repository.AuditLogRepository;
import com.myhourly.jewellery.inventory.dto.CreateInventoryRequest;
import com.myhourly.jewellery.inventory.service.InventoryService;
import com.myhourly.jewellery.metalrate.entity.MetalRate;
import com.myhourly.jewellery.metalrate.repository.MetalRateRepository;
import com.myhourly.jewellery.order.dto.CreateOrderRequest;
import com.myhourly.jewellery.order.dto.OrderItemRequest;
import com.myhourly.jewellery.order.dto.OrderResponse;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.enums.PaymentStatus;
import com.myhourly.jewellery.order.repository.OrderRepository;
import com.myhourly.jewellery.order.service.OrderService;
import com.myhourly.jewellery.product.entity.Product;
import com.myhourly.jewellery.product.enums.MakingChargeType;
import com.myhourly.jewellery.product.enums.MetalType;
import com.myhourly.jewellery.product.enums.Purity;
import com.myhourly.jewellery.product.repository.ProductRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The payment gateway webhook and scheduled reconcile job update an order's payment status with no
 * logged-in user. Runs against the real database and the real AuditService.
 */
@SpringBootTest
@ActiveProfiles("test")
class OrderSystemPaymentStatusIntegrationTest {

    private static final String ADMIN = "admin@test.local";

    @SuppressWarnings("rawtypes")
    @MockitoBean
    KafkaTemplate kafkaTemplate;

    @Autowired OrderService orderService;
    @Autowired OrderRepository orderRepository;
    @Autowired AuditLogRepository auditLogRepository;
    @Autowired InventoryService inventoryService;
    @Autowired ProductRepository productRepository;
    @Autowired MetalRateRepository metalRateRepository;
    @Autowired JdbcTemplate jdbc;

    private Long orderId;

    @BeforeEach
    void setUp() {
        loginAsAdmin();
        jdbc.update("""
                MERGE INTO customers (id, name, phone, email, address, active, created_at) KEY (id) VALUES
                    (401, 'Gateway Customer', '9000000401', 'gateway@order.test', 'Test address', TRUE, CURRENT_TIMESTAMP)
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
        product.updateDetails("Pendant", "Pendants", MetalType.GOLD, Purity.K22,
                new BigDecimal("5.000"), new BigDecimal("0.000"), MakingChargeType.PER_GRAM, new BigDecimal("400.00"));
        Long productId = productRepository.save(product).getId();
        inventoryService.createInventory(new CreateInventoryRequest(productId, 5, 1), ADMIN);
        OrderResponse order = orderService.createOrder(
                new CreateOrderRequest(401L, null, List.of(new OrderItemRequest(productId, 1))));
        orderId = orderService.updateStatus(order.id(), OrderStatus.CONFIRMED).id();
        // From here on, nobody is logged in: like the webhook and the scheduled job.
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void loginAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                ADMIN, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    private List<AuditLog> paymentAuditRows() {
        return auditLogRepository.findAll().stream()
                .filter(a -> a.getAction() == AuditAction.ORDER_PAYMENT_STATUS_CHANGED && orderId.equals(a.getTargetId()))
                .toList();
    }

    @Test
    void gatewayPaysPartlyThenFullyThenPartlyRefundsWithoutALoggedInUser() {
        orderService.updatePaymentStatusFromSystem(orderId, PaymentStatus.PARTIALLY_PAID, "payment-gateway");
        orderService.updatePaymentStatusFromSystem(orderId, PaymentStatus.PAID, "payment-gateway");
        orderService.updatePaymentStatusFromSystem(orderId, PaymentStatus.PARTIALLY_PAID, "payment-gateway");

        var order = orderRepository.findById(orderId).orElseThrow();
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PARTIALLY_PAID);
        assertThat(order.getUpdatedBy()).isEqualTo("system:payment-gateway");

        List<AuditLog> rows = paymentAuditRows();
        assertThat(rows).hasSize(3);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.getActorUserId()).isNull();
            assertThat(row.getActorEmail()).isEqualTo("system:payment-gateway");
            assertThat(row.getTargetType()).isEqualTo("ORDER");
        });
        assertThat(rows).extracting(AuditLog::getDetails).anyMatch(d -> d.endsWith("payment PAID -> PARTIALLY_PAID"));
    }

    @Test
    void theUserPathStillRecordsTheRealUser() {
        loginAsAdmin();
        orderService.updatePaymentStatus(orderId, PaymentStatus.PAID);

        assertThat(orderRepository.findById(orderId).orElseThrow().getUpdatedBy()).isEqualTo(ADMIN);
        assertThat(paymentAuditRows()).singleElement().satisfies(row -> {
            assertThat(row.getActorEmail()).isEqualTo(ADMIN);
            assertThat(row.getActorUserId()).isNotNull();
        });
    }

    @Test
    void aRejectedSystemUpdateChangesNothingAndWritesNoAudit() {
        assertThatThrownBy(() -> orderService.updatePaymentStatusFromSystem(orderId, PaymentStatus.REFUNDED, "payment-gateway"))
                .hasMessageContaining("cannot move from UNPAID to REFUNDED");

        assertThat(orderRepository.findById(orderId).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.UNPAID);
        assertThat(paymentAuditRows()).isEmpty();
    }
}
