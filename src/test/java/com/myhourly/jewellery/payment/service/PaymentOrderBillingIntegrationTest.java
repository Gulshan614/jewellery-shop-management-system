package com.myhourly.jewellery.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.myhourly.jewellery.billing.dto.BillItemRequest;
import com.myhourly.jewellery.billing.dto.InvoiceCreateRequest;
import com.myhourly.jewellery.billing.dto.InvoiceResponse;
import com.myhourly.jewellery.billing.enums.DiscountType;
import com.myhourly.jewellery.billing.enums.InvoiceStatus;
import com.myhourly.jewellery.billing.enums.MakingChargeType;
import com.myhourly.jewellery.billing.service.InvoiceService;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.order.entity.Order;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.repository.OrderRepository;

import com.myhourly.jewellery.payment.dto.PaymentRequestDto;
import com.myhourly.jewellery.payment.enums.PaymentMethod;
import com.myhourly.jewellery.payment.enums.PaymentStatus;
import com.myhourly.jewellery.payment.repository.PaymentRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// No enclosing test transaction: these assertions re-read committed data and
// verify that real service transaction failures roll back both tables.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentOrderBillingIntegrationTest extends com.myhourly.jewellery.payment.support.OrderFixture {
    @org.springframework.beans.factory.annotation.Value("${INITIAL_ADMIN_EMAIL}") String adminEmail;
    @org.springframework.beans.factory.annotation.Value("${INITIAL_ADMIN_PASSWORD}") String adminPassword;
    @Autowired PaymentService payments;
    @Autowired PaymentRepository paymentRepository;
    @Autowired InvoiceService invoices;
    @Autowired OrderRepository orders;
    @Autowired ApplicationContext context;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void clearTestDatabase() {
        for (String table : List.of("payments", "invoice_items", "invoices", "order_items", "orders", "customers")) {
            jdbc.update("delete from " + table);
        }
    }

    @Test
    void onlyRealOrderAdapterIsRegistered() {
        var updaters = context.getBeansOfType(OrderPaymentStatusUpdater.class);
        assertEquals(1, updaters.size());
        assertInstanceOf(OrderPaymentStatusAdapter.class, updaters.values().iterator().next());
    }

    @Test
    void loginPaymentAndRefundFlowUpdatesInvoiceAndOrder() throws Exception {
        String login = mvc.perform(post("/api/auth/login").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsBytes(java.util.Map.of("email",adminEmail,"password",adminPassword))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String auth = "Bearer " + json.readTree(login).get("accessToken").asText();
        String customer = mvc.perform(post("/api/customers").header("Authorization", auth)
                        .contentType(APPLICATION_JSON).content("""
                                {"name":"Test Customer","phone":"9876543210",
                                 "email":"customer@example.test","address":"Test address"}
                                """))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long customerId = json.readTree(customer).get("id").asLong();
        String order = mvc.perform(post("/api/orders").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content("""
                {"customerId":%d,"items":[{"productId":%d,"quantity":1}]}
                """.formatted(customerId,stock("1000"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long orderId = json.readTree(order).get("id").asLong();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/orders/"+orderId+"/status")
                .header("Authorization",auth).contentType(APPLICATION_JSON).content("{\"status\":\"CONFIRMED\"}"))
                .andExpect(status().isOk());
        String invoice = mvc.perform(post("/api/billing/invoices").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content("{\"orderId\":"+orderId+"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long invoiceId = json.readTree(invoice).get("id").asLong();
        long first = createOverHttp(auth, orderId, "400");
        long second = createOverHttp(auth, orderId, "630");
        mvc.perform(get("/api/payments/pending").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(post("/api/payments/" + first + "/confirm").header("Authorization", auth))
                .andExpect(status().isOk());
        assertOrderStatus(orderId, "PARTIALLY_PAID");
        assertEquals(InvoiceStatus.GENERATED, invoices.getById(invoiceId).status());
        mvc.perform(post("/api/payments/" + second + "/confirm").header("Authorization", auth))
                .andExpect(status().isOk());
        assertOrderStatus(orderId, "PAID");
        assertEquals(InvoiceStatus.PAID, invoices.getById(invoiceId).status());
        mvc.perform(post("/api/payments/"+second+"/refund").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content("{\"amount\":130,\"reason\":\"Partial return\"}"))
                .andExpect(status().isOk());
        assertEquals(0, payments.getPaymentById(second).getRefundedAmount().compareTo(new BigDecimal("130")));
        assertOrderStatus(orderId, "PARTIALLY_PAID");
        assertEquals(InvoiceStatus.GENERATED, invoices.getById(invoiceId).status());
        long remaining = createOverHttp(auth, orderId, "130");
        mvc.perform(post("/api/payments/" + remaining + "/confirm").header("Authorization", auth))
                .andExpect(status().isOk());
        assertOrderStatus(orderId, "PAID");
        assertEquals(InvoiceStatus.PAID, invoices.getById(invoiceId).status());
        mvc.perform(get("/api/payments/pending").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void missingOrderRollsBackConfirmationAndInvoicePaidStatus() {
        InvoiceResponse invoice = invoiceFor(order().getId());
        long paymentId = create(invoice.orderId(), "1030", "staff@example.test");
        orders.deleteById(invoice.orderId());
        assertThrows(ResourceNotFoundException.class, () -> create(invoice.orderId(), "1", ADMIN));
        var error = assertThrows(BusinessValidationException.class, () -> payments.confirmPayment(paymentId));
        assertTrue(error.getMessage().contains("Order not found"));
        assertEquals(PaymentStatus.PENDING, payments.getPaymentById(paymentId).getStatus());
        assertNull(payments.getPaymentById(paymentId).getPaymentDate());
        assertEquals(InvoiceStatus.GENERATED, invoices.getById(invoice.id()).status());
    }

    @Test
    void missingOrderRollsBackRefundAndInvoiceUnpaidStatus() {
        Order order = order();
        InvoiceResponse invoice = invoiceFor(order.getId());
        long paymentId = create(order.getId(), "1030", "staff@example.test");
        payments.confirmPayment(paymentId);
        orders.deleteById(order.getId());
        assertThrows(BusinessValidationException.class,
                () -> payments.recordRefund(paymentId, new BigDecimal("1030"), "Return"));
        var payment = payments.getPaymentById(paymentId);
        assertEquals(PaymentStatus.COMPLETED, payment.getStatus());
        assertEquals(0, BigDecimal.ZERO.compareTo(payment.getRefundedAmount()));
        assertEquals(InvoiceStatus.PAID, invoices.getById(invoice.id()).status());
    }

    @Test
    void longAuthenticatedEmailCanBePersisted() {
        Order order = order();
        invoiceFor(order.getId());
        String email = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(16) + ".test";
        assertEquals(150, email.length());
        long id = create(order.getId(), "100", email);
        assertEquals(email, paymentRepository.findById(id).orElseThrow().getCreatedBy());
    }

    @Test
    void pendingPaymentsReserveBalanceAndBlockInvoiceCancellation() {
        Order order = order();
        InvoiceResponse invoice = invoiceFor(order.getId());
        long id = create(order.getId(), "1030", "staff@example.test");
        assertThrows(BusinessValidationException.class, () -> create(order.getId(), "1", "staff@example.test"));
        assertThrows(BusinessValidationException.class,
                () -> invoices.updateStatus(invoice.id(), InvoiceStatus.CANCELLED));
        payments.cancelPayment(id);
        assertEquals(InvoiceStatus.CANCELLED, invoices.updateStatus(invoice.id(), InvoiceStatus.CANCELLED).status());
    }

    private long createOverHttp(String auth, long orderId, String amount) throws Exception {
        String response = mvc.perform(post("/api/payments").header("Authorization", auth)
                        .contentType(APPLICATION_JSON).content("""
                                {"orderId":%d,"amount":%s,"paymentMethod":"UPI"}
                                """.formatted(orderId, amount)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asLong();
    }

    private int stockForOrder(long id) {
        return jdbc.queryForObject("""
                select i.available_quantity from inventory i
                join order_items oi on oi.product_id=i.product_id where oi.order_id=?
                """, Integer.class, id);
    }

    @Test
    void pendingReceiptBlocksOrderCancellationUntilCancelled() {
        long id = order().getId();
        var invoice = invoiceFor(id);
        long payment = create(id, "400", ADMIN);
        int reserved = stockForOrder(id);

        assertThrows(BusinessValidationException.class, () -> orderService.updateStatus(id, OrderStatus.CANCELLED));
        assertEquals(OrderStatus.CONFIRMED, orderService.getById(id).orderStatus());
        assertEquals(InvoiceStatus.GENERATED, invoices.getById(invoice.id()).status());
        assertEquals(PaymentStatus.PENDING, payments.getPaymentById(payment).getStatus());
        assertEquals(reserved, stockForOrder(id));

        payments.cancelPayment(payment);
        orderService.updateStatus(id, OrderStatus.CANCELLED);
        assertEquals(InvoiceStatus.CANCELLED, invoices.getById(invoice.id()).status());
        assertEquals(reserved + 1, stockForOrder(id));
        assertThrows(ResourceNotFoundException.class, () -> create(id, "400", ADMIN));
    }

    @Test
    void partiallyPaidOrderCancellationRollsBackStockAndInvoice() {
        long id = order().getId();
        var invoice = invoiceFor(id);
        long payment = create(id, "400", ADMIN);
        payments.confirmPayment(payment);
        int reserved = stockForOrder(id);
        assertThrows(BusinessValidationException.class, () -> orderService.updateStatus(id, OrderStatus.CANCELLED));
        assertEquals(OrderStatus.CONFIRMED, orderService.getById(id).orderStatus());
        assertOrderStatus(id, "PARTIALLY_PAID");
        assertEquals(InvoiceStatus.GENERATED, invoices.getById(invoice.id()).status());
        assertEquals(PaymentStatus.COMPLETED, payments.getPaymentById(payment).getStatus());
        assertEquals(reserved, stockForOrder(id));
    }

    private void assertOrderStatus(long id, String status) {
        assertEquals(status, orders.findById(id).orElseThrow().getPaymentStatus().name());
    }

    private long create(Long orderId, String amount, String recorder) {
        PaymentRequestDto request = new PaymentRequestDto();
        request.setOrderId(orderId);
        request.setAmount(new BigDecimal(amount));
        request.setPaymentMethod(PaymentMethod.UPI);
        return payments.createPayment(request, recorder).getId();
    }

    private InvoiceResponse invoiceFor(Long orderId) {
        return invoices.createInvoice(new InvoiceCreateRequest(orderId));
    }

    private Order order() { return confirmedOrder("1000"); }

    @Test
    void salesConfirmRepeatedPartialThenFull() throws Exception {
        Order order=order();
        var invoice=invoiceFor(order.getId());
        for(String amount:List.of("100","200","730")){
            long id=create(order.getId(),amount,ADMIN);
            mvc.perform(post("/api/payments/"+id+"/confirm")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(ADMIN).roles("SALES_STAFF")))
                .andExpect(status().isOk());
        }
        assertOrderStatus(order.getId(),"PAID");
        assertEquals(InvoiceStatus.PAID,invoices.getById(invoice.id()).status());
    }

    @Test
    void concurrentReservationsCannotExceedOneInvoice() throws Exception {
        long id = order().getId();
        var bill = invoiceFor(id);
        var gate = new java.util.concurrent.CyclicBarrier(6);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(6)) {
            var jobs = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 6; i++) {
                jobs.add(pool.submit(() -> {
                    gate.await(10, java.util.concurrent.TimeUnit.SECONDS);
                    try {
                        create(id, "600", ADMIN);
                        return true;
                    } catch (BusinessValidationException ex) {
                        assertTrue(ex.getMessage().contains("outstanding"));
                        return false;
                    }
                }));
            }
            int accepted = 0;
            for (var job : jobs) if (job.get(20, java.util.concurrent.TimeUnit.SECONDS)) accepted++;
            assertEquals(1, accepted);
            assertEquals(1, paymentRepository.findByInvoiceIdOrderByCreatedAtDesc(bill.id()).size());
        }
    }

    @Test
    void adminFullRefundReopensInvoice() throws Exception {
        Order order=order();
        var invoice=invoiceFor(order.getId());
        long id=create(order.getId(),"1030",ADMIN);
        payments.confirmPayment(id);
        mvc.perform(post("/api/payments/"+id+"/refund").contentType(APPLICATION_JSON)
                .content("{\"amount\":1030,\"reason\":\"Return\"}"))
                .andExpect(status().isOk());
        assertOrderStatus(order.getId(),"REFUNDED");
        assertThrows(BusinessValidationException.class, () -> create(order.getId(), "1", ADMIN));
        assertEquals(InvoiceStatus.GENERATED,invoices.getById(invoice.id()).status());
    }
}
