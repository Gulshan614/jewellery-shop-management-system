package com.myhourly.jewellery.billing;

import com.myhourly.jewellery.billing.dto.InvoiceCreateRequest;
import com.myhourly.jewellery.billing.dto.InvoiceResponse;
import com.myhourly.jewellery.billing.enums.InvoiceStatus;
import com.myhourly.jewellery.billing.service.InvoiceService;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.inventory.dto.CreateInventoryRequest;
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
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real order, inventory and billing against the database: cancelling an order cancels its unpaid
 * invoice in the same transaction, and a PAID invoice blocks the order cancel.
 */
@SpringBootTest
@ActiveProfiles("test")
class BillingOrderCancellationIntegrationTest {

    private static final String ADMIN = "admin@test.local";

    @SuppressWarnings("rawtypes")
    @MockitoBean
    KafkaTemplate kafkaTemplate;

    @Autowired OrderService orderService;
    @Autowired InvoiceService invoiceService;
    @Autowired InventoryService inventoryService;
    @Autowired ProductRepository productRepository;
    @Autowired MetalRateRepository metalRateRepository;
    @Autowired JdbcTemplate jdbc;

    private Long productId;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                ADMIN, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        jdbc.update("""
                MERGE INTO customers (id, name, phone, email, address, active, created_at) KEY (id) VALUES
                    (301, 'Billing Customer', '9000000301', 'billing@order.test', 'Test address', TRUE, CURRENT_TIMESTAMP)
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
        product.updateDetails("Chain", "Chains", MetalType.GOLD, Purity.K22,
                new BigDecimal("10.000"), new BigDecimal("0.500"), MakingChargeType.PER_GRAM, new BigDecimal("500.00"));
        productId = productRepository.save(product).getId();
        inventoryService.createInventory(new CreateInventoryRequest(productId, 10, 1), ADMIN);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private OrderResponse confirmedOrder() {
        OrderResponse order = orderService.createOrder(
                new CreateOrderRequest(301L, null, List.of(new OrderItemRequest(productId, 2))));
        return orderService.updateStatus(order.id(), OrderStatus.CONFIRMED);
    }

    private int stock() {
        return inventoryService.getInventory(productId).getAvailableQuantity();
    }

    @Test
    void cancellingTheOrderCancelsItsGeneratedInvoice() {
        OrderResponse order = confirmedOrder();
        InvoiceResponse invoice = invoiceService.createInvoice(new InvoiceCreateRequest(order.id()));
        assertThat(stock()).isEqualTo(8);

        orderService.updateStatus(order.id(), OrderStatus.CANCELLED);

        assertThat(orderService.getById(order.id()).orderStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(invoiceService.getById(invoice.id()).status()).isEqualTo(InvoiceStatus.CANCELLED);
        assertThat(stock()).isEqualTo(10);
    }

    @Test
    void cancellingFromInProgressAlsoCancelsTheInvoice() {
        OrderResponse order = confirmedOrder();
        InvoiceResponse invoice = invoiceService.createInvoice(new InvoiceCreateRequest(order.id()));
        orderService.updateStatus(order.id(), OrderStatus.IN_PROGRESS);

        orderService.updateStatus(order.id(), OrderStatus.CANCELLED);

        assertThat(invoiceService.getById(invoice.id()).status()).isEqualTo(InvoiceStatus.CANCELLED);
    }

    @Test
    void aPaidInvoiceBlocksTheOrderCancelAndNothingChanges() {
        OrderResponse order = confirmedOrder();
        InvoiceResponse invoice = invoiceService.createInvoice(new InvoiceCreateRequest(order.id()));
        invoiceService.updateStatus(invoice.id(), InvoiceStatus.PAID);

        assertThatThrownBy(() -> orderService.updateStatus(order.id(), OrderStatus.CANCELLED))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining(invoice.invoiceNumber())
                .hasMessageContaining("PAID");

        assertThat(orderService.getById(order.id()).orderStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(invoiceService.getById(invoice.id()).status()).isEqualTo(InvoiceStatus.PAID);
        assertThat(stock()).isEqualTo(8);
    }

    @Test
    void anOrderWithoutAnInvoiceCancelsAsBefore() {
        OrderResponse order = confirmedOrder();

        orderService.updateStatus(order.id(), OrderStatus.CANCELLED);

        assertThat(orderService.getById(order.id()).orderStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(invoiceService.getByOrderId(order.id())).isEmpty();
        assertThat(stock()).isEqualTo(10);
    }

    @Test
    void anAlreadyCancelledInvoiceIsLeftAlone() {
        OrderResponse order = confirmedOrder();
        InvoiceResponse invoice = invoiceService.createInvoice(new InvoiceCreateRequest(order.id()));
        invoiceService.updateStatus(invoice.id(), InvoiceStatus.CANCELLED);

        orderService.updateStatus(order.id(), OrderStatus.CANCELLED);

        assertThat(orderService.getById(order.id()).orderStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(invoiceService.getById(invoice.id()).status()).isEqualTo(InvoiceStatus.CANCELLED);
    }
}
