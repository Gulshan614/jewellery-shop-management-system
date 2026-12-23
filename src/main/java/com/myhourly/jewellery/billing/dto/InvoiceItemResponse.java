package com.myhourly.jewellery.billing.dto;

import java.math.BigDecimal;

public record InvoiceItemResponse(
        Long productId,
        Integer quantity,
        BigDecimal netWeight,
        BigDecimal ratePerGram,
        BigDecimal metalValue,
        BigDecimal makingCharge,
        BigDecimal lineTotal) {

    /** Older six-argument form, kept so existing callers still compile. Quantity defaults to 1. */
    public InvoiceItemResponse(Long productId, BigDecimal netWeight, BigDecimal ratePerGram,
                               BigDecimal metalValue, BigDecimal makingCharge, BigDecimal lineTotal) {
        this(productId, 1, netWeight, ratePerGram, metalValue, makingCharge, lineTotal);
    }
}