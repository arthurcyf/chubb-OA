package com.chubb.claims.claim.service;

import java.math.BigDecimal;

/** Pure predicate, no repositories/exceptions, so it's trivial to unit test in isolation. */
public final class ReserveRules {

    private ReserveRules() {
    }

    public static boolean isWithinCap(BigDecimal amount, BigDecimal sumInsured, BigDecimal excess) {
        return amount.compareTo(sumInsured.subtract(excess)) <= 0;
    }
}
