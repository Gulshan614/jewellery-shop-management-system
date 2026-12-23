package com.myhourly.jewellery.order.enums;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class OrderStatusRulesTest {

    @ParameterizedTest
    @CsvSource({
            "PENDING, CONFIRMED", "PENDING, REJECTED", "PENDING, CANCELLED",
            "CONFIRMED, IN_PROGRESS", "CONFIRMED, CANCELLED",
            "IN_PROGRESS, READY_FOR_BILLING", "IN_PROGRESS, CANCELLED",
            "READY_FOR_BILLING, COMPLETED", "READY_FOR_BILLING, CANCELLED",
            "COMPLETED, DELIVERED"
    })
    void allowedOrderMoves(OrderStatus from, OrderStatus to) {
        assertThat(from.canMoveTo(to)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
            "PENDING, COMPLETED", "PENDING, PENDING", "CONFIRMED, PENDING", "CONFIRMED, DELIVERED",
            "COMPLETED, CANCELLED", "DELIVERED, PENDING", "CANCELLED, CONFIRMED", "CANCELLED, COMPLETED",
            "REJECTED, CONFIRMED"
    })
    void forbiddenOrderMoves(OrderStatus from, OrderStatus to) {
        assertThat(from.canMoveTo(to)).isFalse();
    }

    @Test
    void nullTargetIsNeverAllowed() {
        assertThat(OrderStatus.PENDING.canMoveTo(null)).isFalse();
        assertThat(PaymentStatus.UNPAID.canMoveTo(null)).isFalse();
    }

    @Test
    void onlyConfirmedAndLaterHoldStock() {
        assertThat(OrderStatus.PENDING.holdsStock()).isFalse();
        assertThat(OrderStatus.CONFIRMED.holdsStock()).isTrue();
        assertThat(OrderStatus.READY_FOR_BILLING.holdsStock()).isTrue();
        assertThat(OrderStatus.CANCELLED.holdsStock()).isFalse();
        assertThat(OrderStatus.REJECTED.holdsStock()).isFalse();
    }

    @Test
    void finalStatuses() {
        assertThat(OrderStatus.DELIVERED.isFinal()).isTrue();
        assertThat(OrderStatus.CANCELLED.isFinal()).isTrue();
        assertThat(OrderStatus.REJECTED.isFinal()).isTrue();
        assertThat(OrderStatus.COMPLETED.isFinal()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"UNPAID, PARTIALLY_PAID", "UNPAID, PAID", "PARTIALLY_PAID, PAID", "PARTIALLY_PAID, REFUNDED", "PAID, PARTIALLY_PAID", "PAID, REFUNDED"})
    void allowedPaymentMoves(PaymentStatus from, PaymentStatus to) {
        assertThat(from.canMoveTo(to)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"UNPAID, REFUNDED", "PAID, UNPAID", "PARTIALLY_PAID, UNPAID", "REFUNDED, PAID", "UNPAID, UNPAID"})
    void forbiddenPaymentMoves(PaymentStatus from, PaymentStatus to) {
        assertThat(from.canMoveTo(to)).isFalse();
    }
}
