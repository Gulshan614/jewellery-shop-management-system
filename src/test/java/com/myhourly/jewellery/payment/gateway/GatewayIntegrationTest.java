package com.myhourly.jewellery.payment.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.myhourly.jewellery.billing.dto.*;
import com.myhourly.jewellery.billing.enums.*;
import com.myhourly.jewellery.billing.service.InvoiceService;
import com.myhourly.jewellery.order.entity.Order;
import com.myhourly.jewellery.order.repository.OrderRepository;
import com.myhourly.jewellery.payment.service.PaymentService;
import com.myhourly.jewellery.payment.repository.PaymentRepository;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.http.MediaType.APPLICATION_JSON;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:jms-gateway-fixture;MODE=MySQL;DB_CLOSE_DELAY=-1","payment.gateway.enabled=true","payment.gateway.api-key=test_key_fixture",
        "payment.gateway.api-secret=test_sec_fixture","payment.gateway.webhook-secret=test_whsec_fixture_secret_at_least_32_chars",
        "payment.gateway.reconcile-delay-ms=3600000"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class GatewayIntegrationTest {
    static HttpServer server;
    static final ObjectMapper json = new ObjectMapper();
    static final Map<String,Map<String,Object>> snapshots=new ConcurrentHashMap<>();
    static int posts;
    static boolean dropCreateResponse;
    static int forceCode;
    @Autowired GatewayPaymentService gateway;
    @Autowired GatewayAttemptRepository attempts;
    @Autowired GatewayEventRepository events;
    @Autowired PaymentService payments;
    @Autowired PaymentRepository paymentRepository;
    @Autowired InvoiceService invoices;
    @Autowired OrderRepository orders;
    @Autowired MockMvc mvc;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @DynamicPropertySource
    static void gatewayUrl(DynamicPropertyRegistry registry) throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/v1/orders", exchange -> {
            try {
                if (!"test_key_fixture".equals(exchange.getRequestHeaders().getFirst("X-Api-Key"))
                        || !"test_sec_fixture".equals(exchange.getRequestHeaders().getFirst("X-Api-Secret"))) throw new AssertionError("Missing API authentication");
                if (forceCode!=0) { exchange.sendResponseHeaders(forceCode,-1); return; }
                String path=exchange.getRequestURI().getPath();
                Map<String,Object> data;
                if (exchange.getRequestMethod().equals("POST")) {
                    var body=json.readTree(exchange.getRequestBody());
                    assertEquals(Set.of("amount","client_order_id"),new HashSet<String>() {{ body.fieldNames().forEachRemaining(this::add); }});
                    String id=body.path("client_order_id").asText();
                    if (snapshots.containsKey(id)) { exchange.sendResponseHeaders(422,-1); return; }
                    posts++;
                    data=new HashMap<>(); data.put("order_id","TST"+String.format("%016d",posts));
                    data.put("client_order_id",id); data.put("amount",body.path("amount").asText());
                    data.put("currency","INR"); data.put("environment","sandbox"); data.put("test",true);
                    data.put("status","pending"); data.put("verified_by",null);
                    data.put("payment_url",base()+"/sandbox/pay/"+data.get("order_id"));
                    data.put("expires_at",Instant.now().plusSeconds(900).toString());
                    snapshots.put(id,data);
                    if (dropCreateResponse) { exchange.sendResponseHeaders(503,-1); return; }
                } else {
                    String ref=path.substring("/api/v1/orders/".length());
                    data=snapshots.get(ref);
                    if (data==null) data=snapshots.values().stream().filter(x -> x.get("order_id").equals(ref)).findFirst().orElse(null);
                    if (data==null) { exchange.sendResponseHeaders(404,-1); return; }
                }
                byte[] bytes=json.writeValueAsBytes(Map.of("success",true,"data",data));
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(exchange.getRequestMethod().equals("POST")?201:200,bytes.length);
                exchange.getResponseBody().write(bytes);
            } finally { exchange.close(); }
        });
        server.start(); registry.add("payment.gateway.base-url",GatewayIntegrationTest::base);
    }
    static String base() { return "http://127.0.0.1:"+server.getAddress().getPort(); }
    @AfterAll static void stop() { server.stop(0); }
    @BeforeEach void reset() { forceCode=0; dropCreateResponse=false; }

    record Fixture(Order order, InvoiceResponse invoice, GatewayPaymentService.Session session) {}
    Fixture fixture() { return fixtureAmount("103"); }
    Fixture fixtureAmount(String amount) {
        Order order=new Order(); order.setOrderNumber("GW-"+UUID.randomUUID()); order.setCustomerId(1L);
        order.setSubtotalAmount(new BigDecimal("100")); order.setTaxAmount(new BigDecimal("3")); order.setTotalAmount(new BigDecimal("103"));
        order=orders.save(order);
        var invoice=invoices.createInvoice(new InvoiceCreateRequest(1L,order.getId(),List.of(
                new BillItemRequest(1L,BigDecimal.ONE,new BigDecimal("100"),MakingChargeType.FIXED,BigDecimal.ZERO)),DiscountType.NONE,BigDecimal.ZERO));
        var session=gateway.start(UUID.randomUUID(),order.getId(),new BigDecimal(amount),"staff@example.test");
        return new Fixture(order,invoice,session);
    }
    Map<String,Object> event(Fixture f,String state,long sequence,String eventId) {
        var data=new HashMap<>(snapshots.get(f.session.requestId())); data.put("status",state);
        if (state.equals("paid")) { data.put("verified_by","sandbox"); data.put("paid_at",Instant.now().toString()); }
        return Map.of("event_id",eventId,"event_sequence",sequence,"occurred_at",Instant.now().toString(),"event","order."+state,"data",data);
    }
    byte[] raw(Map<String,Object> event) throws Exception { return json.writeValueAsBytes(event); }
    String signature(byte[] body,long timestamp) throws Exception {
        var mac=javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec("test_whsec_fixture_secret_at_least_32_chars".getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        mac.update((timestamp+".").getBytes(StandardCharsets.UTF_8));
        return "t="+timestamp+",v1="+HexFormat.of().formatHex(mac.doFinal(body));
    }
    void deliver(Map<String,Object> event) throws Exception {
        byte[] body=raw(event);
        mvc.perform(post("/api/payment-gateway/sandbox/webhook").contentType(APPLICATION_JSON).content(body)
                .header("X-Signature",signature(body,Instant.now().getEpochSecond()))).andExpect(status().isOk());
    }
    @Test void successUpdatesInvoiceAndOrderAndDuplicateDoesNotRepeat() throws Exception {
        var f=fixture(); var event=event(f,"paid",1,UUID.randomUUID().toString());
        deliver(event); deliver(event);
        assertEquals("COMPLETED",gateway.get(f.session.requestId()).paymentStatus());
        assertEquals(InvoiceStatus.PAID,invoices.getById(f.invoice.id()).status());
        assertEquals("PAID",orders.findById(f.order.getId()).orElseThrow().getPaymentStatus().name());
        assertTrue(events.findById((String)event.get("event_id")).orElseThrow().processed);
    }
    @Test void manualEndpointsCannotBypassGateway() {
        var f=fixture();
        assertThrows(BusinessValidationException.class,()->payments.confirmPayment(f.session.paymentId()));
        assertThrows(BusinessValidationException.class,()->payments.failPayment(f.session.paymentId()));
        assertThrows(BusinessValidationException.class,()->payments.cancelPayment(f.session.paymentId()));
        assertThrows(BusinessValidationException.class,()->payments.recordRefund(f.session.paymentId(),BigDecimal.ONE,"Return"));
        assertEquals("PENDING",gateway.get(f.session.requestId()).paymentStatus());
    }
    @Test void idempotentSessionRetryUsesOnePaymentAndOneGatewayOrder() {
        var f=fixture(); int before=posts;
        var retry=gateway.start(UUID.fromString(f.session.requestId()),f.order.getId(),new BigDecimal("103.00"),"staff@example.test");
        assertEquals(f.session.paymentId(),retry.paymentId()); assertEquals(before,posts);
        assertThrows(BusinessValidationException.class,()->gateway.start(UUID.fromString(f.session.requestId()),f.order.getId(),BigDecimal.TEN,"staff@example.test"));
    }
    @Test void timeoutAfterRemoteWriteRecoversWithoutSecondCharge() {
        var f=fixture(); var id=UUID.randomUUID();
        // New invoice for a distinct order because the first amount is reserved.
        Order o=new Order();o.setOrderNumber("RETRY-"+id);o.setCustomerId(1L);o.setSubtotalAmount(BigDecimal.TEN);o.setTaxAmount(BigDecimal.ZERO);o.setTotalAmount(BigDecimal.TEN);orders.save(o);
        invoices.createInvoice(new InvoiceCreateRequest(1L,o.getId(),List.of(new BillItemRequest(1L,BigDecimal.ONE,new BigDecimal("100"),MakingChargeType.FIXED,BigDecimal.ZERO)),DiscountType.NONE,BigDecimal.ZERO));
        int before=posts;dropCreateResponse=true;
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->gateway.start(id,o.getId(),BigDecimal.TEN,"staff@example.test"));
        assertEquals("PENDING",gateway.get(id.toString()).paymentStatus());
        dropCreateResponse=false;gateway.reconcile(id.toString());
        assertEquals(before+1,posts);assertNotNull(gateway.get(id.toString()).gatewayOrderId());
    }
    @Test void expiryAndOutOfOrderEventsDoNotLoseLaterPaidEvent() throws Exception {
        var f=fixture(); deliver(event(f,"expired",1,UUID.randomUUID().toString()));
        assertEquals("PENDING",gateway.get(f.session.requestId()).paymentStatus());
        deliver(event(f,"paid",2,UUID.randomUUID().toString()));
        deliver(event(f,"expired",1,UUID.randomUUID().toString()));
        assertEquals("COMPLETED",gateway.get(f.session.requestId()).paymentStatus());
    }
    @Test void orderSyncFailurePersistsEventAndRetriesAfterOrderReturns() throws Exception {
        var f=fixture();orders.deleteById(f.order.getId());
        var event=event(f,"paid",1,UUID.randomUUID().toString());deliver(event);
        var saved=events.findById((String)event.get("event_id")).orElseThrow();
        assertFalse(saved.processed);assertEquals(1,saved.attempts);
        assertEquals("PENDING",gateway.get(f.session.requestId()).paymentStatus());
        assertEquals(InvoiceStatus.GENERATED,invoices.getById(f.invoice.id()).status());
        // Repair test fixture through SQL so the exact Order ID is restored.
        jdbc.update("insert into orders (id,order_number,customer_id,order_status,payment_status,subtotal_amount,tax_amount,total_amount,created_at) values (?, ?, 1,'PENDING','UNPAID',100,3,103,CURRENT_TIMESTAMP)", f.order.getId(), "REPAIRED-"+UUID.randomUUID());
        gateway.process(saved.id);
        assertTrue(events.findById(saved.id).orElseThrow().processed);
        assertEquals("COMPLETED",gateway.get(f.session.requestId()).paymentStatus());
    }
    @Test void invalidAndStaleSignaturesAreRejected() throws Exception {
        var f=fixture();byte[] body=raw(event(f,"paid",1,UUID.randomUUID().toString()));
        mvc.perform(post("/api/payment-gateway/sandbox/webhook").contentType(APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/payment-gateway/sandbox/webhook").contentType(APPLICATION_JSON).content(body)
                .header("X-Signature",signature(body,Instant.now().minusSeconds(301).getEpochSecond()))).andExpect(status().isUnauthorized());
        String signed=signature(body,Instant.now().getEpochSecond());
        mvc.perform(post("/api/payment-gateway/sandbox/webhook").contentType(APPLICATION_JSON).content("{}")
                .header("X-Signature",signed)).andExpect(status().isUnauthorized());
    }
    @Test void liveAndAmountMismatchesAreRejected() throws Exception {
        var f=fixture();
        for (String field:List.of("amount","currency","environment","test","order_id","client_order_id","payment_url")) {
            var e=new HashMap<>(event(f,"paid",1,UUID.randomUUID().toString()));
            var data=new HashMap<>((Map<String,Object>)e.get("data"));
            data.put(field, switch(field) { case "amount"->"104";case "currency"->"USD";case "environment"->"live";case "test"->false;case "payment_url"->"https://evil.example/sandbox/pay/TST0000000000000001";default->"wrong"; });e.put("data",data);
            byte[] body=raw(e);
            mvc.perform(post("/api/payment-gateway/sandbox/webhook").contentType(APPLICATION_JSON).content(body)
                    .header("X-Signature",signature(body,Instant.now().getEpochSecond()))).andExpect(status().is4xxClientError());
        }
        assertEquals("PENDING",gateway.get(f.session.requestId()).paymentStatus());
    }
    @Test void failedEventReleasesReservationAndCannotConfirmManually() throws Exception {
        var f=fixture();deliver(event(f,"failed",1,UUID.randomUUID().toString()));
        assertEquals("FAILED",gateway.get(f.session.requestId()).paymentStatus());
        assertThrows(BusinessValidationException.class,()->payments.confirmPayment(f.session.paymentId()));
        assertEquals(InvoiceStatus.GENERATED,invoices.getById(f.invoice.id()).status());
    }
    @Test void gatewaySessionRequiresLoginAndRole() throws Exception {
        var f=fixture();
        mvc.perform(get("/api/payment-gateway/sandbox/sessions/"+f.session.requestId())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/payment-gateway/sandbox/sessions/"+f.session.requestId()).with(user("viewer").roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/payment-gateway/sandbox/sessions/"+f.session.requestId()).with(user("staff").roles("SALES_STAFF"))).andExpect(status().isOk());
    }
    @Test void splitGatewayPaymentsUpdatePartialThenPaid() throws Exception {
        var first=fixtureAmount("40");
        deliver(event(first,"paid",1,UUID.randomUUID().toString()));
        assertEquals("PARTIALLY_PAID",orders.findById(first.order.getId()).orElseThrow().getPaymentStatus().name());
        assertEquals(InvoiceStatus.GENERATED,invoices.getById(first.invoice.id()).status());
        var second=gateway.start(UUID.randomUUID(),first.order.getId(),new BigDecimal("63"),"staff@example.test");
        deliver(event(new Fixture(first.order,first.invoice,second),"paid",1,UUID.randomUUID().toString()));
        assertEquals(InvoiceStatus.PAID,invoices.getById(first.invoice.id()).status());
        assertEquals("PAID",orders.findById(first.order.getId()).orElseThrow().getPaymentStatus().name());
    }
    @Test void completedSandboxPaymentsCannotBeRefundedAsBankPayments() throws Exception {
        var f=fixture();deliver(event(f,"paid",1,UUID.randomUUID().toString()));
        assertThrows(BusinessValidationException.class,()->payments.recordRefund(f.session.paymentId(),BigDecimal.ONE,"Return"));
        assertTrue(payments.getPaymentById(f.session.paymentId()).isTest());
        assertEquals("COMPLETED",gateway.get(f.session.requestId()).paymentStatus());
    }
    @Test void eventIdCannotBeReusedWithChangedContent() throws Exception {
        var f=fixture();String id=UUID.randomUUID().toString();deliver(event(f,"pending",1,id));
        byte[] body=raw(event(f,"paid",2,id));
        mvc.perform(post("/api/payment-gateway/sandbox/webhook").contentType(APPLICATION_JSON).content(body)
                .header("X-Signature",signature(body,Instant.now().getEpochSecond()))).andExpect(status().isBadRequest());
        assertEquals("PENDING",gateway.get(f.session.requestId()).paymentStatus());
    }
    @Test void missingKnownGatewaySessionDoesNotCreateReplacement() {
        var f=fixture();int before=posts;snapshots.remove(f.session.requestId());
        assertThrows(BusinessValidationException.class,()->gateway.reconcile(f.session.requestId()));
        assertEquals(before,posts);
    }
    @Test void signedNullPayloadIsRejectedCleanly() throws Exception {
        byte[] body="null".getBytes(StandardCharsets.UTF_8);
        mvc.perform(post("/api/payment-gateway/sandbox/webhook").contentType(APPLICATION_JSON).content(body)
                .header("X-Signature",signature(body,Instant.now().getEpochSecond()))).andExpect(status().isBadRequest());
    }
    @Test void amountBoundsAreGatewaySpecific() {
        assertThrows(BusinessValidationException.class,()->gateway.start(UUID.randomUUID(),1L,new BigDecimal("0.99"),"staff"));
        assertThrows(BusinessValidationException.class,()->gateway.start(UUID.randomUUID(),1L,new BigDecimal("100000.01"),"staff"));
    }
    @Test void upstreamUnavailableKeepsExistingAttemptPending() {
        var f=fixture();forceCode=429;
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->gateway.reconcile(f.session.requestId()));
        assertEquals("PENDING",gateway.get(f.session.requestId()).paymentStatus());
    }

    @Test void onlyAdminsCanListUnresolvedPayments() throws Exception {
        var f=fixture();
        String path="/api/payment-gateway/sandbox/sessions/unresolved";
        mvc.perform(get(path).with(user("cashier").roles("SALES_STAFF"))).andExpect(status().isForbidden());
        String result=mvc.perform(get(path).with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(result.contains(f.session.requestId()));
        assertFalse(result.contains("paymentUrl"));
        deliver(event(f,"paid",1,UUID.randomUUID().toString()));
        assertTrue(gateway.unresolved(0).stream().noneMatch(x -> x.requestId().equals(f.session.requestId())));
    }
    @Test void oversizedWebhookIsRejectedBeforeParsing() throws Exception {
        mvc.perform(post("/api/payment-gateway/sandbox/webhook").contentType(APPLICATION_JSON)
                .content(new byte[32769])).andExpect(status().is(413));
    }
}
