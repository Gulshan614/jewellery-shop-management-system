package com.myhourly.jewellery.order.controller;

import com.myhourly.jewellery.order.dto.CreateOrderRequest;
import com.myhourly.jewellery.order.dto.OrderItemRequest;
import com.myhourly.jewellery.order.dto.UpdateOrderStatusRequest;
import com.myhourly.jewellery.order.dto.UpdatePaymentStatusRequest;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.enums.PaymentStatus;
import com.myhourly.jewellery.order.service.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Checks the @PreAuthorize rules on OrderController with real method security. */
@SpringJUnitConfig(OrderAccessControlTest.Config.class)
class OrderAccessControlTest {

    @Configuration
    @EnableMethodSecurity
    static class Config {
        @Bean
        OrderService orderService() {
            OrderService service = mock(OrderService.class);
            when(service.createOrder(any())).thenReturn(OrderControllerTest.sampleOrder(OrderStatus.PENDING));
            return service;
        }

        @Bean
        OrderController orderController(OrderService orderService) {
            return new OrderController(orderService);
        }
    }

    private static final CreateOrderRequest CREATE =
            new CreateOrderRequest(1L, null, List.of(new OrderItemRequest(10L, 1)));

    @Autowired
    OrderController controller;

    @Test
    @WithMockUser(roles = "SALES_STAFF")
    void salesStaffCanCreateReadAndMoveOrders() {
        assertThatCode(() -> controller.create(CREATE)).doesNotThrowAnyException();
        assertThatCode(() -> controller.getById(1L)).doesNotThrowAnyException();
        assertThatCode(() -> controller.getByOrderNumber("ORD-1")).doesNotThrowAnyException();
        assertThatCode(() -> controller.search(null, null, 0, 20)).doesNotThrowAnyException();
        assertThatCode(() -> controller.updateStatus(1L, new UpdateOrderStatusRequest(OrderStatus.CONFIRMED)))
                .doesNotThrowAnyException();
    }

    @Test
    @WithMockUser(roles = "SALES_STAFF")
    void salesStaffCannotChangePayments() {
        assertThatThrownBy(() -> controller.updatePaymentStatus(1L, new UpdatePaymentStatusRequest(PaymentStatus.PAID)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanChangePayments() {
        assertThatCode(() -> controller.updatePaymentStatus(1L, new UpdatePaymentStatusRequest(PaymentStatus.PAID)))
                .doesNotThrowAnyException();
        assertThatCode(() -> controller.create(CREATE)).doesNotThrowAnyException();
    }

    @Test
    @WithMockUser(roles = "CUSTOMER")
    void otherRolesAreDenied() {
        assertThatThrownBy(() -> controller.create(CREATE)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.getById(1L)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void anonymousCallsAreDenied() {
        assertThatThrownBy(() -> controller.getById(1L))
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }
}
