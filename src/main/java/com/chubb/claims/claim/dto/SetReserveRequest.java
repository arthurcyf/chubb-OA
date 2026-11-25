package com.chubb.claims.claim.dto;

import com.chubb.claims.claim.enums.ReserveType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public record SetReserveRequest(
        @NotNull ReserveType reserveType,
        @NotNull @DecimalMin(value = "0.00") BigDecimal amount,
        String reason
) {
}
