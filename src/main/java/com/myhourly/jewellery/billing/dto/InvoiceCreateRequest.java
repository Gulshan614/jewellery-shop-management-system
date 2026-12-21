package com.myhourly.jewellery.billing.dto;

import jakarta.validation.constraints.NotNull;

public record InvoiceCreateRequest(
        @NotNull(message = "orderId is required") Long orderId) {
}