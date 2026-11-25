package com.chubb.claims.claim.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record WithdrawClaimRequest(
        @Size(max = 500) String reason,
        @NotNull Long version
) {
}
