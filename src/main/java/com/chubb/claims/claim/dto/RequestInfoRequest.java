package com.chubb.claims.claim.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

public record RequestInfoRequest(
        @NotBlank String question,
        Instant dueAt,
        @NotNull Long version
) {
}
