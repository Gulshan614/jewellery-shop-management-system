package com.myhourly.jewellery.order.enums;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Payment state of an order. The allowed moves are:
 * <pre>
 * UNPAID         -> PARTIALLY_PAID, PAID
 * PARTIALLY_PAID -> PAID, REFUNDED
 * PAID           -> PARTIALLY_PAID, REFUNDED
 * REFUNDED is final.
 * </pre>
 */
public enum PaymentStatus {
    UNPAID,
    PARTIALLY_PAID,
    PAID,
    REFUNDED;

    private static final Map<PaymentStatus, Set<PaymentStatus>> NEXT = Map.of(
            UNPAID, EnumSet.of(PARTIALLY_PAID, PAID),
            PARTIALLY_PAID, EnumSet.of(PAID, REFUNDED),
            PAID, EnumSet.of(PARTIALLY_PAID, REFUNDED),
            REFUNDED, EnumSet.noneOf(PaymentStatus.class));

    public boolean canMoveTo(PaymentStatus next) {
        return next != null && NEXT.get(this).contains(next);
    }
}
