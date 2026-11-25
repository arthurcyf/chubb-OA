package com.chubb.claims.claim.dto;

import com.chubb.claims.claim.enums.ReserveType;
import java.math.BigDecimal;
import java.time.Instant;

public record ReserveView(
        ReserveType reserveType,
        BigDecimal amount,
        String currency,
        Instant setAt
) {
}
