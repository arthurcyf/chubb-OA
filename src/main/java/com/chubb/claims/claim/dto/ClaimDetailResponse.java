package com.chubb.claims.claim.dto;

import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.enums.Priority;
import com.chubb.claims.common.domain.Market;
import com.chubb.claims.common.domain.ProductType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Shared between claimant and officer views. reserves is null for a claimant (not an
 * empty list) so the field's absence from the JSON is unambiguous - "you can't see this"
 * rather than "there happen to be none yet". notes only ever contains non-internal notes
 * for a claimant.
 */
public record ClaimDetailResponse(
        UUID id,
        String claimNumber,
        UUID policyId,
        Market market,
        ProductType productType,
        BigDecimal sumInsured,
        BigDecimal excess,
        String currency,
        ClaimStatus status,
        LocalDate incidentDate,
        Instant reportedAt,
        String lossDescription,
        String lossLocation,
        UUID assignedHandlerId,
        UUID teamId,
        Priority priority,
        Instant slaDueAt,
        Long version,
        List<ReserveView> reserves,
        List<NoteView> notes
) {
}
