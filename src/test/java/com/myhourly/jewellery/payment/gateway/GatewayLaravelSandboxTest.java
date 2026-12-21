package com.myhourly.jewellery.payment.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.myhourly.jewellery.billing.dto.*;
import com.myhourly.jewellery.billing.enums.*;
import com.myhourly.jewellery.billing.service.InvoiceService;
import com.myhourly.jewellery.order.entity.Order;
import com.myhourly.jewellery.order.repository.OrderRepository;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.http.MediaType.APPLICATION_JSON;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:jms-laravel-acceptance;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "payment.gateway.reconcile-delay-ms=3600000"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@EnabledIfSystemProperty(named="jms.gateway.acceptance", matches="true")
class GatewayLaravelSandboxTest {
    @Autowired GatewayPaymentService gateway;
    @Autowired InvoiceService invoices;
    @Autowired OrderRepository orders;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @DynamicPropertySource static void config(DynamicPropertyRegistry registry) throws Exception {
        var props=new Properties();
        try (var in=Files.newInputStream(Path.of(".local/payment-gateway/jms-gateway.properties"))) { props.load(in); }
        for (String name:props.stringPropertyNames()) registry.add(name,()->props.getProperty(name));
    }
    @Test void actualLaravelCreatesCheckoutAndSignedSuccessUpdatesAccounting() throws Exception { run("success","COMPLETED"); }
    @Test void actualLaravelFailedOutcomeDoesNotMarkInvoicePaid() throws Exception { run("failed","FAILED"); }
    @Test void actualLaravelExpiredOutcomePreservesPendingReservation() throws Exception { run("expired","PENDING"); }
    @Test void actualLaravelPendingOutcomeRemainsPending() throws Exception { run("pending","PENDING"); }
    private void run(String outcome,String expected) throws Exception {
        Order order=new Order();order.setOrderNumber("LARAVEL-"+UUID.randomUUID());order.setCustomerId(1L);
        order.setSubtotalAmount(new BigDecimal("100"));order.setTaxAmount(new BigDecimal("3"));order.setTotalAmount(new BigDecimal("103"));orders.save(order);
        var invoice=invoices.createInvoice(new InvoiceCreateRequest(1L,order.getId(),List.of(new BillItemRequest(1L,BigDecimal.ONE,new BigDecimal("100"),MakingChargeType.FIXED,BigDecimal.ZERO)),DiscountType.NONE,BigDecimal.ZERO));
        var session=gateway.start(UUID.randomUUID(),order.getId(),new BigDecimal("103"),"staff@example.test");
        assertTrue(session.gatewayOrderId().startsWith("TST"));
        assertTrue(session.paymentUrl().contains("/sandbox/pay/"));
        var checkout=java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI.create(session.paymentUrl())).timeout(Duration.ofSeconds(10)).GET().build(),java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(200,checkout.statusCode());assertTrue(checkout.body().contains("Sandbox"));
        // Use the upstream OrderService simulator and outbox signature implementation.
        // This local fixture does not relax the gateway's production SSRF protections.
        var process=new ProcessBuilder(System.getProperty("jms.gateway.php", "/opt/homebrew/opt/php@8.4/bin/php"),"-d","error_reporting=8191","-d","display_errors=0",
                "scripts/gateway-sandbox-fixture.php","simulate",session.requestId(),outcome)
                .redirectError(ProcessBuilder.Redirect.appendTo(Path.of("/private/tmp/jms-gateway-fixture-errors.log").toFile())).start();
        String output=new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(process.waitFor(30,java.util.concurrent.TimeUnit.SECONDS));assertEquals(0,process.exitValue());
        var event=json.readTree(output);
        mvc.perform(post("/api/payment-gateway/sandbox/webhook").contentType(APPLICATION_JSON)
                .content(event.get("body").asText()).header("X-Signature",event.get("signature").asText())).andExpect(status().isOk());
        assertEquals(expected,gateway.get(session.requestId()).paymentStatus());
        gateway.reconcile(session.requestId());
        assertEquals(expected,gateway.get(session.requestId()).paymentStatus());
        assertEquals(outcome.equals("success")?InvoiceStatus.PAID:InvoiceStatus.GENERATED,invoices.getById(invoice.id()).status());
        assertEquals(outcome.equals("success")?"PAID":"UNPAID",orders.findById(order.getId()).orElseThrow().getPaymentStatus().name());
    }
}
