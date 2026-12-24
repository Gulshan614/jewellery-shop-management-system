package com.myhourly.jewellery.order.dto;

import com.myhourly.jewellery.order.enums.PaymentStatus;
import jakarta.validation.constraints.NotNull;

public record UpdatePaymentStatusRequest(
        @NotNull(message = "paymentStatus is required")
        PaymentStatus paymentStatus
) {
}
