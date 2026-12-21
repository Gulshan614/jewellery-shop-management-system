package com.myhourly.jewellery.order.service;

import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.product.enums.MakingChargeType;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Money rules for an order. They follow the billing module's BillingCalculatorService so an order
 * and its invoice show the same numbers:
 * <ol>
 *   <li>metal value per piece = netWeight x ratePerGram (from the gold-rate module)</li>
 *   <li>making charge per piece: PER_GRAM = netWeight x value, PERCENTAGE = metalValue x value / 100, FIXED = value</li>
 *   <li>line total = (metal value + making charge) x quantity</li>
 *   <li>subtotal = sum of line totals; discount is a flat amount on the subtotal, never above it</li>
 *   <li>tax = (subtotal - discount) x tax rate / 100, charged once on the whole order (GST, default 3%)</li>
 *   <li>total = (subtotal - discount) + tax</li>
 * </ol>
 * Every amount is rounded to 2 decimals with HALF_UP.
 */
public final class OrderPricing {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private OrderPricing() {
    }

    public static BigDecimal makingCharge(MakingChargeType type, BigDecimal value,
                                          BigDecimal netWeight, BigDecimal metalValue) {
        if (type == null || value == null || value.signum() < 0) {
            throw new BusinessValidationException("Product making charge is not configured correctly");
        }
        return switch (type) {
            case PER_GRAM -> money(netWeight.multiply(value));
            case PERCENTAGE -> money(metalValue.multiply(value).divide(HUNDRED, 2, RoundingMode.HALF_UP));
            case FIXED -> money(value);
        };
    }

    public static BigDecimal lineTotal(BigDecimal metalValue, BigDecimal makingCharge, int quantity) {
        return money(metalValue.add(makingCharge).multiply(BigDecimal.valueOf(quantity)));
    }

    public static BigDecimal tax(BigDecimal taxable, BigDecimal taxRatePercent) {
        return money(taxable.multiply(taxRatePercent).divide(HUNDRED, 2, RoundingMode.HALF_UP));
    }

    public static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
