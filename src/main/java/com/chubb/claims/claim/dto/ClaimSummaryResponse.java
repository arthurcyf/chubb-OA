package com.chubb.claims.claim.dto;

import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.common.domain.Market;
import com.chubb.claims.common.domain.ProductType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record ClaimSummaryResponse(
        UUID id,
        String claimNumber,
        ClaimStatus status,
        Market market,
        ProductType productType,
        LocalDate incidentDate,
        Instant reportedAt,
        Instant slaDueAt
) {
}
