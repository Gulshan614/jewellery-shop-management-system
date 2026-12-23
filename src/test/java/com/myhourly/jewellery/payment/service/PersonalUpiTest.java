package com.myhourly.jewellery.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.myhourly.jewellery.billing.dto.*;
import com.myhourly.jewellery.billing.enums.*;
import com.myhourly.jewellery.billing.service.InvoiceService;
import com.myhourly.jewellery.order.entity.Order;
import com.myhourly.jewellery.order.repository.OrderRepository;
import com.myhourly.jewellery.payment.repository.PaymentRepository;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

@SpringBootTest(properties={"payment.personal-upi.enabled=true","spring.datasource.url=jdbc:h2:mem:personal;MODE=MySQL"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class PersonalUpiTest extends com.myhourly.jewellery.payment.support.OrderFixture {
    @org.springframework.test.context.DynamicPropertySource
    static void receiverFile(org.springframework.test.context.DynamicPropertyRegistry registry) throws Exception {
        var path=java.nio.file.Files.createTempDirectory("jms-receiver").resolve("receiver.txt");
        registry.add("payment.personal-upi.receiver-file",path::toString);
    }

    @org.junit.jupiter.api.BeforeEach
    void setReceiver() throws Exception {
        var admin=user(ADMIN).roles("ADMIN");
        if(json.readTree(mvc.perform(get(ROOT+"receiver").with(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("upi").isTextual()) return;
        mvc.perform(post(ROOT+"receiver").with(admin).contentType("application/json")
                .content("{\"upi\":\"fixture@bank\"}")).andExpect(status().isOk());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired OrderRepository orders;
    @Autowired InvoiceService invoices;
    @Autowired PaymentRepository payments;
    static final String ROOT="/api/personal-upi/";
    record Session(String token,Long id,Long invoice,Long order) {}

    Session start(String subtotal) throws Exception {
        var admin=user(ADMIN).roles("ADMIN");
        String phone = "9"+String.format("%09d",new java.util.Random().nextInt(1000000000));
        var customer=mvc.perform(post("/api/customers").with(admin).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("name","UPI customer","phone",phone,
                        "email",phone+"@example.test","address","Sandbox"))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long customerId=json.readTree(customer.getContentAsString()).get("id").asLong();
        var response=mvc.perform(post("/api/orders").with(admin).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("customerId",customerId,
                        "items",List.of(Map.of("productId",stock(subtotal),"quantity",1))))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long orderId=json.readTree(response.getContentAsString()).get("id").asLong();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/orders/"+orderId+"/status")
                .with(admin).contentType("application/json").content("{\"status\":\"CONFIRMED\"}"))
                .andExpect(status().isOk());
        Order order=orders.findById(orderId).orElseThrow();
        var invoice=invoices.createInvoice(new InvoiceCreateRequest(order.getId()));
        String token=UUID.randomUUID().toString();
        var body=json.writeValueAsString(Map.of("orderId",order.getId(),"requestId",token));
        long id=0;
        for(int i=0;i<2;i++) {
            var result=mvc.perform(post(ROOT+"start").with(user(ADMIN).roles("ADMIN")).contentType("application/json")
                    .content(body)).andExpect(status().isOk()).andReturn().getResponse();
            long current=json.readTree(result.getContentAsString()).get("paymentId").asLong();
            if(i>0) assertEquals(id,current);
            id=current;
        }
        return new Session(token,id,invoice.id(),order.getId());
    }
    void verify(Session s,String reference,int code) throws Exception {
        verify(s,reference,"1.00",code);
    }
    void verify(Session s,String reference,String amount,int code) throws Exception {
        mvc.perform(post(ROOT+"verify").with(user(ADMIN).roles("ADMIN")).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("token",s.token,"creditChecked",true,"amount",amount,"reference",reference))))
                .andExpect(status().is(code));
    }
    void state(Session s,String expected) throws Exception {
        mvc.perform(post(ROOT+"status").contentType("application/json").content(json.writeValueAsBytes(Map.of("token",s.token))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(expected))
                .andExpect(jsonPath("$.amount").value(1.0)).andExpect(jsonPath("$.externalReference").doesNotExist())
                .andExpect(jsonPath("$.verifiedBy").doesNotExist());
    }
    @Test void receiptUpdatesAllThreeAndCannotBeReused() throws Exception {
        var s=start("0.97");state(s,"PENDING");
        verify(s,"123456789012",200);
        state(s,"COMPLETED");
        var p=payments.findById(s.id).orElseThrow();
        assertEquals(ADMIN,p.getVerifiedBy());assertNotNull(p.getVerifiedAt());
        assertEquals(InvoiceStatus.PAID,invoices.getById(s.invoice).status());
        assertEquals("PAID",orders.findById(s.order).orElseThrow().getPaymentStatus().name());
        verify(s,"123456789012",400);
        var second=start("0.97");verify(second,"123456789012",400);state(second,"PENDING");
    }
    @Test void noBypassOrUncheckedCredit() throws Exception {
        var s=start("0.97");
        String body=json.writeValueAsString(Map.of("token",s.token,"creditChecked",true,"amount","1.00","reference","123456789099"));
        mvc.perform(post(ROOT+"verify").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous()).contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post(ROOT+"verify").with(user("sales").roles("SALES_STAFF")).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post(ROOT+"verify").with(user(ADMIN).roles("ADMIN")).contentType("application/json").content(body.replace("true","false")))
                .andExpect(status().isBadRequest());
        for(String action:List.of("confirm","fail","cancel"))
            mvc.perform(post("/api/payments/"+s.id+"/"+action).with(user(ADMIN).roles("ADMIN"))).andExpect(status().isBadRequest());
        verify(s,"bad",400);state(s,"PENDING");
        mvc.perform(post(ROOT+"cancel").with(user(ADMIN).roles("ADMIN")).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("token",s.token,"noCreditChecked",true)))).andExpect(status().isOk());
        state(s,"CANCELLED");
    }
    @Test void rollbackKeepsCheckoutPendingAndRemovesReceipt() throws Exception {
        var s=start("0.97");orders.deleteById(s.order);
        verify(s,"333333333333",400);state(s,"PENDING");
        assertNull(payments.findById(s.id).orElseThrow().getVerifiedBy());
        assertEquals(InvoiceStatus.GENERATED,invoices.getById(s.invoice).status());
    }
    @Test void fullBalanceAndReopenUseOneCheckout() throws Exception {
        var s=start("100.00");
        var admin=user(ADMIN).roles("ADMIN");
        mvc.perform(post(ROOT+"start").with(admin).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("orderId",s.order,"requestId",UUID.randomUUID().toString()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").value(s.token));
        mvc.perform(post(ROOT+"status").contentType("application/json").content(json.writeValueAsBytes(Map.of("token",s.token))))
                .andExpect(jsonPath("$.amount").value(103.0)).andExpect(jsonPath("$.receiver").value("fixture@bank"));
        verify(s,"444444444444","103.00",200);
        assertEquals("PAID",orders.findById(s.order).orElseThrow().getPaymentStatus().name());
        assertEquals(InvoiceStatus.PAID,invoices.getById(s.invoice).status());
    }

    @Test void cannotRedirectPayments() throws Exception {
        for (String role : List.of("SALES_STAFF","ADMIN"))
            mvc.perform(post(ROOT+"receiver").with(user("user").roles(role)).contentType("application/json")
                    .content("{\"upi\":\"other@bank\"}")).andExpect(status().is(role.equals("ADMIN")?400:403));
    }

    @Test void twoCreditsSettleOnlyAfterSecondReceipt() throws Exception {
        var s=start("9708.74"); // 10,000 including tax
        verify(s,"666666666666","10000.01",400);
        verify(s,"666666666666","0",400);
        verify(s,"666666666666","5000.00",200);
        assertEquals("PARTIALLY_PAID",orders.findById(s.order).orElseThrow().getPaymentStatus().name());
        assertEquals(InvoiceStatus.GENERATED,invoices.getById(s.invoice).status());
        var admin=user(ADMIN).roles("ADMIN");
        mvc.perform(get(ROOT+"balance/"+s.invoice).with(admin)).andExpect(jsonPath("$.due").value(5000.0))
                .andExpect(jsonPath("$.received").value(5000.0));
        mvc.perform(get("/api/billing/invoices/"+s.invoice+"/print").with(admin))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Balance due</span><span>5000.00")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Partially paid")));
        var token=UUID.randomUUID().toString();
        mvc.perform(post(ROOT+"start").with(admin).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("orderId",s.order,"requestId",token))))
                .andExpect(status().isOk());
        var next=new Session(token,null,s.invoice,s.order);
        verify(next,"666666666666","5000",400);
        verify(next,"777777777777","5000",200);
        assertEquals(InvoiceStatus.PAID,invoices.getById(s.invoice).status());
        assertEquals("PAID",orders.findById(s.order).orElseThrow().getPaymentStatus().name());
    }
}
