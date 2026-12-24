package com.myhourly.jewellery.order.controller;

import com.myhourly.jewellery.common.response.PageResponse;
import com.myhourly.jewellery.order.dto.CreateOrderRequest;
import com.myhourly.jewellery.order.dto.OrderResponse;
import com.myhourly.jewellery.order.dto.UpdateOrderStatusRequest;
import com.myhourly.jewellery.order.dto.UpdatePaymentStatusRequest;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.service.OrderService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * Orders. ADMIN and SALES_STAFF can create, read and move orders through their lifecycle;
 * only ADMIN can record payment changes.
 */
@RestController
@RequestMapping("/api/orders")
@PreAuthorize("hasAnyRole('ADMIN', 'SALES_STAFF')")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> create(@Valid @RequestBody CreateOrderRequest request) {
        OrderResponse created = orderService.createOrder(request);
        return ResponseEntity.created(URI.create("/api/orders/" + created.id())).body(created);
    }

    @GetMapping("/{id}")
    public OrderResponse getById(@PathVariable Long id) {
        return orderService.getById(id);
    }

    @GetMapping("/number/{orderNumber}")
    public OrderResponse getByOrderNumber(@PathVariable String orderNumber) {
        return orderService.getByOrderNumber(orderNumber);
    }

    @GetMapping
    public PageResponse<OrderResponse> search(
            @RequestParam(required = false) Long customerId,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return orderService.search(customerId, status, page, size);
    }

    @PatchMapping("/{id}/status")
    public OrderResponse updateStatus(@PathVariable Long id,
                                      @Valid @RequestBody UpdateOrderStatusRequest request) {
        return orderService.updateStatus(id, request.status());
    }

    @PatchMapping("/{id}/payment-status")
    @PreAuthorize("hasRole('ADMIN')")
    public OrderResponse updatePaymentStatus(@PathVariable Long id,
                                             @Valid @RequestBody UpdatePaymentStatusRequest request) {
        return orderService.updatePaymentStatus(id, request.paymentStatus());
    }
}
