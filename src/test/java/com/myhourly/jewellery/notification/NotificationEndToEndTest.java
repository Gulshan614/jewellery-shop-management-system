package com.myhourly.jewellery.notification;

import com.myhourly.jewellery.inventory.dto.CreateInventoryRequest;
import com.myhourly.jewellery.inventory.service.InventoryService;
import com.myhourly.jewellery.metalrate.entity.MetalRate;
import com.myhourly.jewellery.metalrate.repository.MetalRateRepository;
import com.myhourly.jewellery.notification.entity.Notification;
import com.myhourly.jewellery.notification.repository.NotificationRepository;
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
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whole notification flow on a real (embedded) Kafka broker: the Order and Inventory modules publish
 * their real events, and the notification consumers turn them into notifications.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.kafka.listener.auto-startup=true",
        "spring.kafka.admin.auto-create=true",
        "notification.low-stock.recipient=stock-alerts@shop.test"
})
@EmbeddedKafka(partitions = 1, topics = {"order-events", "inventory-events"},
        bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@ActiveProfiles("test")
@DirtiesContext
class NotificationEndToEndTest {

    private static final String ADMIN = "admin@test.local";
    private static final String ADMIN_PASS = "test-admin-pass";
    private static final String CUSTOMER_EMAIL = "notify-customer@order.test";

    @Autowired OrderService orderService;
    @Autowired InventoryService inventoryService;
    @Autowired ProductRepository productRepository;
    @Autowired MetalRateRepository metalRateRepository;
    @Autowired NotificationRepository notificationRepository;
    @Autowired KafkaTemplate<String, String> kafkaTemplate;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;

    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private Long productId;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                ADMIN, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        jdbc.update("""
                MERGE INTO customers (id, name, phone, email, address, active, created_at) KEY (id) VALUES
                    (401, 'Notify Customer', '9000000401', 'notify-customer@order.test', 'Test address', TRUE, CURRENT_TIMESTAMP)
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
        product.updateDetails("Ring", "Rings", MetalType.GOLD, Purity.K22,
                new BigDecimal("5.000"), new BigDecimal("0.000"), MakingChargeType.PER_GRAM, new BigDecimal("300.00"));
        productId = productRepository.save(product).getId();
        inventoryService.createInventory(new CreateInventoryRequest(productId, 10, 3), ADMIN);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private OrderResponse confirmedOrder(int quantity) {
        OrderResponse order = orderService.createOrder(
                new CreateOrderRequest(401L, null, List.of(new OrderItemRequest(productId, quantity))));
        return orderService.updateStatus(order.id(), OrderStatus.CONFIRMED);
    }

    private static <T> T waitFor(Supplier<T> check) throws InterruptedException {
        long end = System.currentTimeMillis() + 30_000;
        T value = check.get();
        while (value == null && System.currentTimeMillis() < end) {
            Thread.sleep(200);
            value = check.get();
        }
        return value;
    }

    private Notification notificationFor(String type, String text) {
        return notificationRepository.findByTypeOrderByCreatedAtDesc(type).stream()
                .filter(n -> n.getMessage().contains(text)).findFirst().orElse(null);
    }

    private long count(String type, String text) {
        return notificationRepository.findByTypeOrderByCreatedAtDesc(type).stream()
                .filter(n -> n.getMessage().contains(text)).count();
    }

    @Test
    void confirmingAndCancellingAnOrderNotifiesTheCustomerOnce() throws Exception {
        OrderResponse order = confirmedOrder(1);

        Notification confirmed = waitFor(() -> notificationFor("ORDER_CONFIRMED", order.orderNumber()));
        assertThat(confirmed).as("ORDER_CONFIRMED notification").isNotNull();
        assertThat(confirmed.getRecipient()).isEqualTo(CUSTOMER_EMAIL);
        assertThat(confirmed.getMessage()).contains("Notify Customer").contains(order.orderNumber() + " is confirmed");
        assertThat(confirmed.getStatus()).isEqualTo("CREATED");

        orderService.updateStatus(order.id(), OrderStatus.CANCELLED);
        Notification cancelled = waitFor(() -> notificationFor("ORDER_CANCELLED", order.orderNumber()));
        assertThat(cancelled).as("ORDER_CANCELLED notification").isNotNull();
        assertThat(cancelled.getRecipient()).isEqualTo(CUSTOMER_EMAIL);

        assertThat(count("ORDER_CONFIRMED", order.orderNumber())).isEqualTo(1);
    }

    @Test
    void aRedeliveredEventCreatesNoSecondNotification() throws Exception {
        OrderResponse order = confirmedOrder(1);
        Notification first = waitFor(() -> notificationFor("ORDER_CONFIRMED", order.orderNumber()));
        assertThat(first).isNotNull();

        String again = "{\"event_id\":\"" + first.getEventId() + "\",\"event_type\":\"OrderConfirmed\","
                + "\"order_id\":\"" + order.orderNumber() + "\",\"occurred_at\":\"2026-12-24T05:00:00Z\","
                + "\"items\":[]}";
        kafkaTemplate.send("order-events", order.orderNumber(), again).get();
        // A later, different event proves the duplicate was already consumed.
        OrderResponse marker = confirmedOrder(1);
        assertThat(waitFor(() -> notificationFor("ORDER_CONFIRMED", marker.orderNumber()))).isNotNull();

        assertThat(count("ORDER_CONFIRMED", order.orderNumber())).isEqualTo(1);
    }

    @Test
    void aBrokenMessageDoesNotStopLaterNotifications() throws Exception {
        kafkaTemplate.send("order-events", "junk", "this is not json").get();

        OrderResponse order = confirmedOrder(1);

        assertThat(waitFor(() -> notificationFor("ORDER_CONFIRMED", order.orderNumber()))).isNotNull();
    }

    @Test
    void stockFallingBelowTheReorderLevelAlertsTheStockRecipient() throws Exception {
        confirmedOrder(8); // 10 -> 2, reorder level 3

        Notification alert = waitFor(() -> notificationFor("LOW_STOCK", "Product ID " + productId + "."));
        assertThat(alert).as("LOW_STOCK notification").isNotNull();
        assertThat(alert.getRecipient()).isEqualTo("stock-alerts@shop.test");
        assertThat(alert.getMessage()).contains("Available quantity: 2").contains("reorder level: 3");
    }

    // ---------- HTTP access rules ----------

    private HttpResponse<String> call(String method, String path, String body, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String login(String email, String password) throws Exception {
        HttpResponse<String> response = call("POST", "/api/auth/login",
                "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}", null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("accessToken").asText();
    }

    @Test
    void onlyAdminsCanUseTheNotificationApiAndTheTestEndpointsAreGone() throws Exception {
        String admin = login(ADMIN, ADMIN_PASS);
        String staffEmail = "staff-" + UUID.randomUUID().toString().substring(0, 8) + "@notify.test";
        HttpResponse<String> created = call("POST", "/api/admin/sales_staff",
                "{\"name\":\"Notify Staff\",\"email\":\"" + staffEmail + "\",\"password\":\"Staff-Pass-12345\"}", admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String staff = login(staffEmail, "Staff-Pass-12345");

        assertThat(call("GET", "/api/notifications", null, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/api/notifications", null, staff).statusCode()).isEqualTo(403);
        assertThat(call("POST", "/api/notifications",
                "{\"recipient\":\"x@y.test\",\"type\":\"PROMO\",\"message\":\"hi\"}", staff).statusCode()).isEqualTo(403);

        HttpResponse<String> list = call("GET", "/api/notifications", null, admin);
        assertThat(list.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(list.body());
        assertThat(body.isArray()).isTrue();

        HttpResponse<String> manual = call("POST", "/api/notifications",
                "{\"recipient\":\"customer@y.test\",\"type\":\"PROMO\",\"message\":\"New collection\"}", admin);
        assertThat(manual.statusCode()).isEqualTo(201);

        // The old endpoints that let anyone publish fake Kafka events no longer exist.
        String fake = "{\"eventId\":\"x\",\"orderId\":1,\"customerEmail\":\"a@b.c\",\"status\":\"CONFIRMED\"}";
        assertThat(call("POST", "/api/notifications/test/order-event", fake, admin).statusCode()).isIn(404, 405);
        assertThat(call("POST", "/api/notifications/test/low-stock-event", "{}", admin).statusCode()).isIn(404, 405);
    }
}
