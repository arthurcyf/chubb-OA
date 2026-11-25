package com.chubb.claims.claim.dto;

import jakarta.validation.constraints.NotBlank;

public record RespondToInformationRequestRequest(
        @NotBlank String responseText
) {
}
