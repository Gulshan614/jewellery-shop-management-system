package com.myhourly.jewellery.payment.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.myhourly.jewellery.billing.dto.*;
import com.myhourly.jewellery.billing.enums.*;
import com.myhourly.jewellery.billing.service.InvoiceService;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.order.entity.Order;
import com.myhourly.jewellery.order.repository.OrderRepository;
import com.myhourly.jewellery.payment.service.PaymentService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

// No network or provider credentials. The real startup guard is tested separately.
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:live-contract;MODE=MySQL",
        "payment.gateway.mode=live","payment.gateway.enabled=true","payment.gateway.account-id=91",
        "payment.gateway.base-url=https://merchant.example","payment.gateway.reconcile-delay-ms=3600000",
        "payment.gateway.webhook-secret=fixture-only"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@org.junit.jupiter.api.Tag("live-gateway")
@org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="jms.gateway.live.contract", matches="true")
class GatewayLiveContractTest extends com.myhourly.jewellery.payment.support.OrderFixture {
    @MockitoBean GatewayProperties.GatewayGuard guard;
    @MockitoBean GatewayClient client;
    @Autowired GatewayPaymentService gateway;
    @Autowired PaymentService payments;
    @Autowired InvoiceService invoices;
    @Autowired OrderRepository orders;
    @Autowired GatewayEventRepository events;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    final UUID id=UUID.randomUUID();
    final String ref="ORD"+id.toString().replace("-","").substring(0,16).toUpperCase(Locale.ROOT);
    ObjectNode data;
    Long orderId,invoiceId,paymentId;
    final String root="/api/payment-gateway/live";

    @BeforeEach void create() throws Exception {
        orderId=confirmedOrder("100").getId();
        invoiceId=invoices.createInvoice(new InvoiceCreateRequest(orderId)).id();
        data=json.createObjectNode().put("environment","live").put("test",false).putNull("upi_intent")
                .put("payment_url","https://merchant.example/pay/"+ref).put("order_id",ref)
                .put("amount","103.00").put("currency","INR").put("client_order_id",id.toString()).put("status","pending");
        when(client.create(any())).thenReturn(data);
        var response=mvc.perform(post(root+"/sessions").with(user("sales").roles("SALES_STAFF"))
                .contentType("application/json").content(json.writeValueAsBytes(Map.of("requestId",id,"orderId",orderId,"amount",103))))
                .andExpect(status().isOk()).andReturn().getResponse();
        paymentId=json.readTree(response.getContentAsString()).get("paymentId").asLong();
        assertFalse(payments.getPaymentById(paymentId).isTest());
        assertEquals(id.toString(),payments.getPaymentById(paymentId).getExternalReference());
        when(client.lookup(ref)).thenReturn(data);
    }

    ObjectNode paid(String verifier) {
        return data.deepCopy().put("status","paid").put("verified_by",verifier).put("paid_at",Instant.now().toString());
    }

    @Test void callbackRequiresAuthenticatedLookupAndCanRetry() throws Exception {
        var eventId=UUID.randomUUID().toString();
        byte[] body=json.writeValueAsBytes(Map.of("event","order.paid","event_id",eventId,"event_sequence",1,"data",paid("provider")));
        mvc.perform(post(root+"/webhook").contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        long now=Instant.now().getEpochSecond();
        var mac=javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec("fixture-only".getBytes(),"HmacSHA256"));
        mac.update((now+".").getBytes());
        var signature="t="+now+",v1="+HexFormat.of().formatHex(mac.doFinal(body));
        for(int i=0;i<2;i++) mvc.perform(post(root+"/webhook").header("X-Signature",signature)
                .contentType("application/json").content(body)).andExpect(status().isOk());
        when(client.lookup(id.toString())).thenReturn(data,paid("provider"));
        gateway.process(eventId);
        assertFalse(events.findById(eventId).orElseThrow().processed);
        assertEquals("PENDING",gateway.get(id.toString()).paymentStatus());
        java.util.concurrent.CompletableFuture.runAsync(() -> gateway.process(eventId)).get(15,java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("system:payment-gateway", orders.findById(orderId).orElseThrow().getUpdatedBy());
        assertTrue(events.findById(eventId).orElseThrow().processed);
        assertEquals("COMPLETED",gateway.get(id.toString()).paymentStatus());
        assertEquals(InvoiceStatus.PAID,invoices.getById(invoiceId).status());
        assertEquals("PAID",orders.findById(orderId).orElseThrow().getPaymentStatus().name());
        assertThrows(BusinessValidationException.class,()->payments.recordRefund(paymentId,BigDecimal.ONE,"Return"));
    }

    @Test void manualOverridesCannotSettle() {
        for(String verifier:List.of("sandbox","admin_override","utr_review")) {
            when(client.lookup(ref)).thenReturn(paid(verifier));
            assertEquals("review",gateway.reconcile(id.toString()).gatewayStatus());
            assertEquals("PENDING",gateway.get(id.toString()).paymentStatus());
        }
    }

    @Test void rejectWrongEnvironmentAmountOrCheckout() {
        for(var invalid:List.of(paid("provider").put("test",true),paid("provider").put("amount","104"),
                paid("provider").put("upi_intent","upi://pay"),paid("provider").put("payment_url","https://other.example/pay/"+ref))) {
            when(client.lookup(ref)).thenReturn(invalid);
            assertThrows(BusinessValidationException.class,()->gateway.reconcile(id.toString()));
        }
        assertEquals("PENDING",gateway.get(id.toString()).paymentStatus());
    }
}
