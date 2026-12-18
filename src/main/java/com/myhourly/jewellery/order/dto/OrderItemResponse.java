package com.myhourly.jewellery.order.dto;

import java.math.BigDecimal;

public record OrderItemResponse(
        Long id,
        Long productId,
        String productSku,
        String productName,
        int quantity,
        BigDecimal netWeight,
        Long metalRateId,
        BigDecimal ratePerGram,
        BigDecimal metalValue,
        BigDecimal makingCharge,
        BigDecimal lineTotal
) {
}
