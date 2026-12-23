package com.myhourly.jewellery.payment.service;

import com.myhourly.jewellery.payment.enums.OrderPaymentStatus;

/** Separate staff actions from verified gateway callbacks. */
public interface OrderPaymentStatusUpdater {
    boolean closedForCollection(Long orderId);
    void updatePaymentStatus(Long orderId, OrderPaymentStatus status);
    void updateFromGateway(Long orderId, OrderPaymentStatus status);
}
