package com.myhourly.jewellery.order.service;

import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.product.enums.MakingChargeType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderPricingTest {

    private static final BigDecimal NET_WEIGHT = new BigDecimal("10.500");
    private static final BigDecimal METAL_VALUE = new BigDecimal("73500.00");

    @Test
    void perGramMakingChargeIsWeightTimesValue() {
        assertThat(OrderPricing.makingCharge(MakingChargeType.PER_GRAM, new BigDecimal("450"), NET_WEIGHT, METAL_VALUE))
                .isEqualByComparingTo("4725.00");
    }

    @Test
    void percentageMakingChargeIsShareOfMetalValue() {
        assertThat(OrderPricing.makingCharge(MakingChargeType.PERCENTAGE, new BigDecimal("12.5"), NET_WEIGHT, METAL_VALUE))
                .isEqualByComparingTo("9187.50");
    }

    @Test
    void fixedMakingChargeIsTheValue() {
        assertThat(OrderPricing.makingCharge(MakingChargeType.FIXED, new BigDecimal("1200"), NET_WEIGHT, METAL_VALUE))
                .isEqualByComparingTo("1200.00");
    }

    @Test
    void missingOrNegativeMakingChargeIsRejected() {
        assertThatThrownBy(() -> OrderPricing.makingCharge(null, BigDecimal.ONE, NET_WEIGHT, METAL_VALUE))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> OrderPricing.makingCharge(MakingChargeType.FIXED, new BigDecimal("-1"), NET_WEIGHT, METAL_VALUE))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void lineTotalMultipliesPiecePriceByQuantity() {
        assertThat(OrderPricing.lineTotal(new BigDecimal("70000.00"), new BigDecimal("5000.00"), 3))
                .isEqualByComparingTo("225000.00");
    }

    @Test
    void taxIsRoundedHalfUpToPaise() {
        // 3% of 1000.50 = 30.015 -> 30.02
        assertThat(OrderPricing.tax(new BigDecimal("1000.50"), new BigDecimal("3.00"))).isEqualByComparingTo("30.02");
    }
}
