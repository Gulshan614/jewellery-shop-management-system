package com.myhourly.jewellery.order.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/**
 * What the client may send to place an order. Prices, rates, making charges and tax are NOT
 * accepted from the client; the server calculates them from product and gold-rate data.
 */
public record CreateOrderRequest(
        @NotNull(message = "customerId is required")
        @Positive(message = "customerId must be positive")
        Long customerId,

        @DecimalMin(value = "0.00", message = "discountAmount must not be negative")
        @Digits(integer = 12, fraction = 2, message = "discountAmount allows up to 12 digits and 2 decimal places")
        BigDecimal discountAmount,

        @NotEmpty(message = "At least one item is required")
        @Size(max = 50, message = "An order can have at most 50 items")
        List<@NotNull(message = "item must not be null") @Valid OrderItemRequest> items
) {
}
