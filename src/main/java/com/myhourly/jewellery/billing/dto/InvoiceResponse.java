package com.myhourly.jewellery.billing.dto;

import com.myhourly.jewellery.billing.enums.InvoiceStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record InvoiceResponse(
        Long id,
        String invoiceNumber,
        Long customerId,
        Long orderId,
        InvoiceStatus status,
        LocalDateTime createdAt,
        List<InvoiceItemResponse> items,
        BigDecimal subtotal,
        BigDecimal discount,
        BigDecimal taxableAmount,
        BigDecimal tax,
        BigDecimal grandTotal,
        String customerName,
        String customerPhone,
        String customerEmail,
        String customerAddress) {

    /** Older twelve-argument form without the customer snapshot, kept so existing callers still compile. */
    public InvoiceResponse(Long id, String invoiceNumber, Long customerId, Long orderId,
                           InvoiceStatus status, LocalDateTime createdAt,
                           List<InvoiceItemResponse> items, BigDecimal subtotal, BigDecimal discount,
                           BigDecimal taxableAmount, BigDecimal tax, BigDecimal grandTotal) {
        this(id, invoiceNumber, customerId, orderId, status, createdAt, items, subtotal, discount,
                taxableAmount, tax, grandTotal, null, null, null, null);
    }
}