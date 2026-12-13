package com.myhourly.jewellery.metalrate.service;

import com.myhourly.jewellery.product.enums.MetalType;
import com.myhourly.jewellery.product.enums.Purity;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PurityRulesTest {

    @Test
    void goldPuritiesBelongToGoldOnly() {
        assertThat(PurityRules.belongsTo(Purity.K18, MetalType.GOLD)).isTrue();
        assertThat(PurityRules.belongsTo(Purity.K22, MetalType.GOLD)).isTrue();
        assertThat(PurityRules.belongsTo(Purity.K24, MetalType.GOLD)).isTrue();
        assertThat(PurityRules.belongsTo(Purity.K22, MetalType.SILVER)).isFalse();
    }

    @Test
    void silverAndPlatinumPuritiesMapToTheirMetals() {
        assertThat(PurityRules.metalOf(Purity.SILVER_925)).isEqualTo(MetalType.SILVER);
        assertThat(PurityRules.metalOf(Purity.PLATINUM_950)).isEqualTo(MetalType.PLATINUM);
        assertThat(PurityRules.belongsTo(Purity.SILVER_925, MetalType.GOLD)).isFalse();
    }

    @Test
    void everyProductPurityHasAMetal() {
        for (Purity purity : Purity.values()) {
            assertThat(PurityRules.metalOf(purity)).isNotNull();
        }
    }
}
