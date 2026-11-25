package com.chubb.claims.claim.dto;

import com.chubb.claims.claim.enums.InformationRequestStatus;
import java.time.Instant;
import java.util.UUID;

public record InformationRequestView(
        UUID id,
        String question,
        Instant dueAt,
        InformationRequestStatus status,
        String responseText,
        Instant respondedAt,
        Instant createdAt
) {
}
