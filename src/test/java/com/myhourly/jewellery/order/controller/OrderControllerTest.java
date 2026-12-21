package com.myhourly.jewellery.order.controller;

import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.common.exception.GlobalExceptionHandler;
import com.myhourly.jewellery.common.exception.InsufficientStockException;
import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.common.response.PageResponse;
import com.myhourly.jewellery.order.dto.CreateOrderRequest;
import com.myhourly.jewellery.order.dto.OrderItemResponse;
import com.myhourly.jewellery.order.dto.OrderResponse;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.enums.PaymentStatus;
import com.myhourly.jewellery.order.exception.OrderRequestExceptionHandler;
import com.myhourly.jewellery.order.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OrderControllerTest {

    private OrderService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(OrderService.class);
        mockMvc = MockMvcBuilders
                .standaloneSetup(new OrderController(service))
                .setControllerAdvice(new OrderRequestExceptionHandler(), new GlobalExceptionHandler())
                .build();
    }

    @Test
    void createReturns201WithLocationAndServerCalculatedTotals() throws Exception {
        when(service.createOrder(any(CreateOrderRequest.class))).thenReturn(sampleOrder(OrderStatus.PENDING));

        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId":1,"discountAmount":1000,"items":[{"productId":10,"quantity":2}]}
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/orders/7"))
                .andExpect(jsonPath("$.orderNumber").value("ORD-20261218-ABCDEFGH"))
                .andExpect(jsonPath("$.orderStatus").value("PENDING"))
                .andExpect(jsonPath("$.totalAmount").value(154500.00))
                .andExpect(jsonPath("$.items[0].lineTotal").value(150000.00));

        ArgumentCaptor<CreateOrderRequest> sent = ArgumentCaptor.forClass(CreateOrderRequest.class);
        verify(service).createOrder(sent.capture());
        assertThat(sent.getValue().customerId()).isEqualTo(1L);
        assertThat(sent.getValue().discountAmount()).isEqualByComparingTo("1000");
        assertThat(sent.getValue().items()).hasSize(1);
    }

    @Test
    void createRejectsMissingCustomerAndEmptyItems() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.customerId").value("customerId is required"))
                .andExpect(jsonPath("$.fieldErrors.items").value("At least one item is required"));
        verifyNoInteractions(service);
    }

    @Test
    void createRejectsBadItemValuesAndNegativeDiscount() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId":1,"discountAmount":-5,"items":[{"productId":null,"quantity":0}]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.discountAmount").value("discountAmount must not be negative"))
                .andExpect(jsonPath("$.fieldErrors['items[0].productId']").value("productId is required"))
                .andExpect(jsonPath("$.fieldErrors['items[0].quantity']").value("quantity must be at least 1"));
        verifyNoInteractions(service);
    }

    @Test
    void clientSuppliedPricesAreNeverPassedToTheService() throws Exception {
        when(service.createOrder(any(CreateOrderRequest.class))).thenReturn(sampleOrder(OrderStatus.PENDING));

        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId":1,"items":[{"productId":10,"quantity":1,"ratePerGramSnapshot":1,"lineTotal":1}],
                                 "totalAmount":1,"createdBy":"someone-else"}
                                """))
                .andExpect(status().isCreated());

        // Unknown price fields are dropped: the request type has no place for them.
        ArgumentCaptor<CreateOrderRequest> sent = ArgumentCaptor.forClass(CreateOrderRequest.class);
        verify(service).createOrder(sent.capture());
        assertThat(sent.getValue()).isEqualTo(new CreateOrderRequest(1L, null,
                List.of(new com.myhourly.jewellery.order.dto.OrderItemRequest(10L, 1))));
        assertThat(CreateOrderRequest.class.getRecordComponents())
                .extracting(c -> c.getName())
                .containsExactly("customerId", "discountAmount", "items");
    }

    @Test
    void getByIdAndByNumber() throws Exception {
        when(service.getById(7L)).thenReturn(sampleOrder(OrderStatus.PENDING));
        when(service.getByOrderNumber("ORD-20261218-ABCDEFGH")).thenReturn(sampleOrder(OrderStatus.PENDING));

        mockMvc.perform(get("/api/orders/7")).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(7));
        mockMvc.perform(get("/api/orders/number/ORD-20261218-ABCDEFGH"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderNumber").value("ORD-20261218-ABCDEFGH"));
    }

    @Test
    void missingOrderIs404() throws Exception {
        when(service.getById(99L)).thenThrow(new ResourceNotFoundException("Order not found with id 99"));

        mockMvc.perform(get("/api/orders/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Order not found with id 99"));
    }

    @Test
    void searchPassesFiltersAndPaging() throws Exception {
        when(service.search(1L, OrderStatus.CONFIRMED, 2, 10)).thenReturn(
                new PageResponse<>(List.of(sampleOrder(OrderStatus.CONFIRMED)), 2, 10, 21, 3, false, true));

        mockMvc.perform(get("/api/orders").param("customerId", "1").param("status", "CONFIRMED")
                        .param("page", "2").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].orderStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.totalElements").value(21));
    }

    @Test
    void searchRejectsUnknownStatus() throws Exception {
        mockMvc.perform(get("/api/orders").param("status", "SHIPPED"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void statusChangeUsesJsonBody() throws Exception {
        when(service.updateStatus(7L, OrderStatus.CONFIRMED)).thenReturn(sampleOrder(OrderStatus.CONFIRMED));

        mockMvc.perform(patch("/api/orders/7/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CONFIRMED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("CONFIRMED"));
    }

    @Test
    void statusChangeValidatesBody() throws Exception {
        mockMvc.perform(patch("/api/orders/7/status").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.status").value("status is required"));
        mockMvc.perform(patch("/api/orders/7/status").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SHIPPED\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void invalidTransitionIs400() throws Exception {
        when(service.updateStatus(anyLong(), any())).thenThrow(
                new BusinessValidationException("Order ORD-1 cannot move from CANCELLED to COMPLETED"));

        mockMvc.perform(patch("/api/orders/7/status").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"COMPLETED\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Order ORD-1 cannot move from CANCELLED to COMPLETED"));
    }

    @Test
    void outOfStockIs409() throws Exception {
        when(service.updateStatus(anyLong(), any())).thenThrow(new InsufficientStockException("Insufficient stock"));

        mockMvc.perform(patch("/api/orders/7/status").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CONFIRMED\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void concurrentChangeIs409() throws Exception {
        when(service.updateStatus(anyLong(), any())).thenThrow(
                new ObjectOptimisticLockingFailureException("Order", 7L));

        mockMvc.perform(patch("/api/orders/7/status").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CONFIRMED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The order was changed by someone else; reload it and try again"));
    }

    @Test
    void paymentStatusChange() throws Exception {
        OrderResponse paid = sampleOrder(OrderStatus.CONFIRMED);
        when(service.updatePaymentStatus(7L, PaymentStatus.PAID)).thenReturn(paid);

        mockMvc.perform(patch("/api/orders/7/payment-status").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentStatus\":\"PAID\"}"))
                .andExpect(status().isOk());
        verify(service).updatePaymentStatus(7L, PaymentStatus.PAID);
    }

    static OrderResponse sampleOrder(OrderStatus status) {
        LocalDateTime at = LocalDateTime.of(2026, 12, 18, 10, 30);
        return new OrderResponse(7L, "ORD-20261218-ABCDEFGH", 1L, status, PaymentStatus.UNPAID,
                new BigDecimal("150000.00"), new BigDecimal("0.00"), new BigDecimal("3.00"),
                new BigDecimal("4500.00"), new BigDecimal("154500.00"),
                List.of(new OrderItemResponse(1L, 10L, "GOLD-000010", "Ring", 2, new BigDecimal("10.000"), 3L,
                        new BigDecimal("7000.00"), new BigDecimal("70000.00"), new BigDecimal("5000.00"),
                        new BigDecimal("150000.00"))),
                "staff@shop.com", at, "staff@shop.com", at);
    }
}
