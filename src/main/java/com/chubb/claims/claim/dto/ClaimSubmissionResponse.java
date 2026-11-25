package com.chubb.claims.claim.dto;

import com.chubb.claims.claim.enums.ClaimStatus;
import java.util.UUID;

public record ClaimSubmissionResponse(
        UUID id,
        String claimNumber,
        ClaimStatus status
) {
}
