package com.myhourly.jewellery.order.enums;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Order lifecycle. The allowed moves are:
 * <pre>
 * PENDING           -> CONFIRMED, REJECTED, CANCELLED
 * CONFIRMED         -> IN_PROGRESS, CANCELLED
 * IN_PROGRESS       -> READY_FOR_BILLING, CANCELLED
 * READY_FOR_BILLING -> COMPLETED, CANCELLED
 * COMPLETED         -> DELIVERED
 * DELIVERED, CANCELLED, REJECTED are final.
 * </pre>
 * Stock is deducted when an order is CONFIRMED and given back when a confirmed order is CANCELLED.
 */
public enum OrderStatus {
    PENDING,
    CONFIRMED,
    IN_PROGRESS,
    READY_FOR_BILLING,
    COMPLETED,
    DELIVERED,
    CANCELLED,
    REJECTED;

    private static final Map<OrderStatus, Set<OrderStatus>> NEXT = Map.of(
            PENDING, EnumSet.of(CONFIRMED, REJECTED, CANCELLED),
            CONFIRMED, EnumSet.of(IN_PROGRESS, CANCELLED),
            IN_PROGRESS, EnumSet.of(READY_FOR_BILLING, CANCELLED),
            READY_FOR_BILLING, EnumSet.of(COMPLETED, CANCELLED),
            COMPLETED, EnumSet.of(DELIVERED),
            DELIVERED, EnumSet.noneOf(OrderStatus.class),
            CANCELLED, EnumSet.noneOf(OrderStatus.class),
            REJECTED, EnumSet.noneOf(OrderStatus.class));

    public boolean canMoveTo(OrderStatus next) {
        return next != null && NEXT.get(this).contains(next);
    }

    /** True while the order's items are deducted from inventory (between CONFIRMED and DELIVERED). */
    public boolean holdsStock() {
        return this == CONFIRMED || this == IN_PROGRESS || this == READY_FOR_BILLING
                || this == COMPLETED || this == DELIVERED;
    }

    /** True once the order can no longer change. */
    public boolean isFinal() {
        return NEXT.get(this).isEmpty();
    }
}
