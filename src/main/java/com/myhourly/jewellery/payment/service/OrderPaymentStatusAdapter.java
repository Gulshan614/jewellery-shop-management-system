package com.myhourly.jewellery.payment.service;

import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.enums.PaymentStatus;
import com.myhourly.jewellery.order.service.OrderService;
import com.myhourly.jewellery.payment.enums.OrderPaymentStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OrderPaymentStatusAdapter implements OrderPaymentStatusUpdater {
    private final OrderService orders;

    public OrderPaymentStatusAdapter(OrderService orders) {
        this.orders = orders;
    }

    @Override
    @Transactional
    public void updatePaymentStatus(Long orderId, OrderPaymentStatus status) {
        var order = orders.getById(orderId);
        var target = PaymentStatus.valueOf(status.name());
        if (target != PaymentStatus.REFUNDED &&
                (order.orderStatus() == OrderStatus.CANCELLED || order.orderStatus() == OrderStatus.REJECTED)) {
            throw new BusinessValidationException("Cannot accept payment on a " + order.orderStatus() + " order");
        }
        if (order.paymentStatus() == target) return;
        if (order.paymentStatus() == PaymentStatus.PAID && target == PaymentStatus.PARTIALLY_PAID) {
            throw new BusinessValidationException("Order rules do not yet allow partial refunds of paid orders");
        }
        orders.updatePaymentStatus(orderId, target);
    }
}
