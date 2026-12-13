package com.myhourly.jewellery.metalrate.dto;

import com.myhourly.jewellery.product.enums.MetalType;
import com.myhourly.jewellery.product.enums.Purity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record MetalValueResponse(
        MetalType metalType,
        Purity purity,
        BigDecimal netWeight,
        Long rateId,
        BigDecimal ratePerGram,
        String currency,
        LocalDateTime rateEffectiveFrom,
        BigDecimal metalValue
) {
}
