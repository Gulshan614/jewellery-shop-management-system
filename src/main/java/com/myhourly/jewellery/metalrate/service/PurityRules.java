package com.myhourly.jewellery.metalrate.service;

import com.myhourly.jewellery.product.enums.MetalType;
import com.myhourly.jewellery.product.enums.Purity;

/**
 * Which metal each purity belongs to. The enums are the Product module's, so a product's
 * metal type and purity can be passed to this module as they are. The switch is exhaustive:
 * adding a purity to the Product enum fails compilation here until its metal is set.
 */
public final class PurityRules {

    private PurityRules() {
    }

    public static MetalType metalOf(Purity purity) {
        return switch (purity) {
            case K18, K22, K24 -> MetalType.GOLD;
            case SILVER_925 -> MetalType.SILVER;
            case PLATINUM_950 -> MetalType.PLATINUM;
        };
    }

    public static boolean belongsTo(Purity purity, MetalType metalType) {
        return metalOf(purity) == metalType;
    }
}
