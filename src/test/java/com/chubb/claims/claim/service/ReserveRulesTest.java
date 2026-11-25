package com.chubb.claims.claim.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ReserveRulesTest {

    @Test
    void amountBelowCapIsWithinCap() {
        assertThat(ReserveRules.isWithinCap(new BigDecimal("10000"), new BigDecimal("50000"), new BigDecimal("500")))
                .isTrue();
    }

    @Test
    void amountEqualToCapIsWithinCap() {
        assertThat(ReserveRules.isWithinCap(new BigDecimal("49500"), new BigDecimal("50000"), new BigDecimal("500")))
                .isTrue();
    }

    @Test
    void amountAboveCapIsRejected() {
        assertThat(ReserveRules.isWithinCap(new BigDecimal("49500.01"), new BigDecimal("50000"), new BigDecimal("500")))
                .isFalse();
    }
}
