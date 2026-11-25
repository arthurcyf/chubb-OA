package com.chubb.claims.claim.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

public record SubmitClaimRequest(
        @NotBlank String policyNumber,
        @NotNull LocalDate incidentDate,
        @NotBlank String lossDescription,
        String lossLocation
) {
}
