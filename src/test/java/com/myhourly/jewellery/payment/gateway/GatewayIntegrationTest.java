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
class GatewayIntegrationTest extends com.myhourly.jewellery.payment.support.OrderFixture {
    static HttpServer server;
    static final ObjectMapper json = new ObjectMapper();
    static final Map<String,Map<String,Object>> snapshots=new ConcurrentHashMap<>();
    static final Set<String> lookups = ConcurrentHashMap.newKeySet();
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
                    lookups.add(ref);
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
        Order order=confirmedOrder("100");
        var invoice=invoices.createInvoice(new InvoiceCreateRequest(order.getId()));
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
    @Autowired GatewayRetryConfig retryConfig;

    @Test void anonymousWebhookSettlesWithSystemAudit() throws Exception {
        var f=fixture();
        String id=UUID.randomUUID().toString();
        var event=event(f,"paid",1,id);
        byte[] body=raw(event);
        mvc.perform(post("/api/payment-gateway/sandbox/webhook")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous())
                .contentType(APPLICATION_JSON).content(body)
                .header("X-Signature",signature(body,Instant.now().getEpochSecond())))
                .andExpect(status().isOk());
        assertTrue(events.findById(id).orElseThrow().processed);
        assertSystemSettlement(f);
    }

    @Test void scheduledLookupSettlesWithoutUser() throws Exception {
        var f=fixture();
        var a=attempts.findById(f.session.requestId()).orElseThrow();
        a.nextPoll=Instant.now().minusSeconds(30);
        attempts.saveAndFlush(a);
        paidSnapshot(f);
        lookups.remove(a.gatewayOrderId);
        java.util.concurrent.CompletableFuture.runAsync(retryConfig::retry).get(15,java.util.concurrent.TimeUnit.SECONDS);
        assertTrue(lookups.contains(a.gatewayOrderId));
        assertSystemSettlement(f);
    }

    private void paidSnapshot(Fixture f) {
        var data=snapshots.get(f.session.requestId());
        data.put("status","paid");
        data.put("verified_by","sandbox");
        data.put("paid_at",Instant.now().toString());
    }

    private void assertSystemSettlement(Fixture f) {
        assertEquals("system:payment-gateway", orders.findById(f.order.getId()).orElseThrow().getUpdatedBy());
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from audit_logs where target_id=? and action='ORDER_PAYMENT_STATUS_CHANGED'
                and actor_email='system:payment-gateway' and actor_user_id is null
                """, Integer.class, f.order.getId()));
        assertEquals("COMPLETED",gateway.get(f.session.requestId()).paymentStatus());
        assertEquals(InvoiceStatus.PAID,invoices.getById(f.invoice.id()).status());
        assertEquals("PAID",orders.findById(f.order.getId()).orElseThrow().getPaymentStatus().name());
    }

    @Test void interactiveReconciliationUsesRealActor() throws Exception {
        var f=fixture();
        paidSnapshot(f);
        mvc.perform(post("/api/payment-gateway/sandbox/sessions/"+f.session.requestId()+"/reconcile")
                .with(user(ADMIN).roles("ADMIN"))).andExpect(status().isOk());
        assertEquals(ADMIN,orders.findById(f.order.getId()).orElseThrow().getUpdatedBy());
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
        Order o=confirmedOrder("100");
        invoices.createInvoice(new InvoiceCreateRequest(o.getId()));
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
    @Test void cancelledOrderRollsBackAndEventCanRetryAfterFixtureRepair() throws Exception {
        var f=fixture();
        jdbc.update("update orders set order_status='CANCELLED' where id=?",f.order.getId());
        var event=event(f,"paid",1,UUID.randomUUID().toString());deliver(event);
        var saved=events.findById((String)event.get("event_id")).orElseThrow();
        assertFalse(saved.processed);assertEquals(1,saved.attempts);
        assertEquals("PENDING",gateway.get(f.session.requestId()).paymentStatus());
        assertEquals(InvoiceStatus.GENERATED,invoices.getById(f.invoice.id()).status());
        // Restore only this test fixture after the rejected payment.
        jdbc.update("update orders set order_status='CONFIRMED' where id=?",f.order.getId());
        deliver(event);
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
        mvc.perform(get("/api/payment-gateway/sandbox/sessions/"+f.session.requestId()).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/payment-gateway/sandbox/sessions/"+f.session.requestId()).with(user("viewer").roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/payment-gateway/sandbox/sessions/"+f.session.requestId()).with(user(ADMIN).roles("SALES_STAFF"))).andExpect(status().isOk());
    }
    private static final String DESK="/api/payment-gateway/sandbox/desk/";

    @Test @org.springframework.security.test.context.support.WithAnonymousUser void deskRequiresStaff() throws Exception {
        var payload=raw(Map.of("query","Demo"));
        mvc.perform(post(DESK+"search").contentType(APPLICATION_JSON).content(payload))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(DESK+"search").with(user("guest").roles("USER")).contentType(APPLICATION_JSON)
                .content(payload)).andExpect(status().isForbidden());
    }

    @Test void changedInvoiceCannotReceiveOldCheckout() {
        var f=fixtureAmount("40");
        assertThrows(BusinessValidationException.class,()->gateway.start(UUID.randomUUID(),f.order.getId(),
                BigDecimal.TEN,"staff@example.test",f.invoice.id()+9999));
        assertEquals(1,paymentRepository.findByInvoiceIdOrderByCreatedAtDesc(f.invoice.id()).size());
    }

    @Test void returningCustomerCanFindAndSettleOldBill() throws Exception {
        var staff=user(ADMIN).roles("SALES_STAFF");
        String email="desk"+UUID.randomUUID().toString().substring(0,8)+"@example.test";
        String phone="9"+String.format("%09d",new Random().nextInt(1000000000));
        var customer=mvc.perform(post("/api/customers").with(staff).contentType(APPLICATION_JSON)
                .content(raw(Map.of("name","Vishal Demo","phone",phone,"email",email,"address","Test desk"))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long customerId=json.readTree(customer.getContentAsString()).get("id").asLong();
        var item=Map.of("quantity",1,"productId",stock("100"));
        var order=mvc.perform(post("/api/orders").with(staff).contentType(APPLICATION_JSON)
                .content(raw(Map.of("customerId",customerId,"items",List.of(item)))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long orderId=json.readTree(order.getContentAsString()).get("id").asLong();
        mvc.perform(post(DESK+"orders/"+orderId+"/bill").with(staff)).andExpect(status().isOk());
        var invoice=invoices.getActiveByOrderId(orderId);
        var saved=orders.findById(orderId).orElseThrow();
        assertEquals("CONFIRMED",saved.getOrderStatus().name());
        var s=gateway.start(UUID.randomUUID(),orderId,new BigDecimal("40"),"staff",invoice.id());
        var history=mvc.perform(get(DESK+"history/"+invoice.id()).with(staff))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertEquals(s.requestId(),json.readTree(history.getContentAsString()).get(0).path("requestId").asText());
        deliver(event(new Fixture(saved,invoice,s),"paid",1,UUID.randomUUID().toString()));
        jdbc.update("update invoices set created_at=? where id=?",java.time.LocalDateTime.now().minusDays(3),invoice.id());
        for(String term:List.of("vISHal",email,"+91 "+phone,invoice.invoiceNumber(),saved.getOrderNumber())){
            var result=mvc.perform(post(DESK+"search").with(staff).contentType(APPLICATION_JSON)
                    .content(raw(Map.of("query",term,"dueOnly",true)))).andExpect(status().isOk()).andReturn().getResponse();
            var matches=json.readTree(result.getContentAsString()).path("bills");
            var row=java.util.stream.StreamSupport.stream(matches.spliterator(),false)
                    .filter(b->b.path("invoiceId").asLong()==invoice.id()).findFirst().orElseThrow();
            assertEquals(customerId,row.path("customerId").asLong());
            assertEquals(invoice.id().longValue(),row.path("invoiceId").asLong());
            assertEquals(40,row.path("received").asInt());
            assertEquals(63,row.path("due").asInt());
        }
        var next=gateway.start(UUID.randomUUID(),orderId,new BigDecimal("63"),"staff",invoice.id());
        deliver(event(new Fixture(saved,invoice,next),"paid",1,UUID.randomUUID().toString()));
        var search=mvc.perform(post(DESK+"search").with(staff).contentType(APPLICATION_JSON)
                .content(raw(Map.of("query",email,"dueOnly",true)))).andExpect(status().isOk()).andReturn().getResponse();
        assertTrue(json.readTree(search.getContentAsString()).path("bills").isEmpty());
        assertEquals(InvoiceStatus.PAID,invoices.getById(invoice.id()).status());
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
        String result=mvc.perform(get(path).with(user(ADMIN).roles("ADMIN"))).andExpect(status().isOk())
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
