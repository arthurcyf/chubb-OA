package com.chubb.claims.claim.dto;

import jakarta.validation.constraints.NotNull;

public record AssignClaimRequest(
        @NotNull Long version
) {
}
