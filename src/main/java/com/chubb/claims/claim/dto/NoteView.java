package com.chubb.claims.claim.dto;

import java.time.Instant;
import java.util.UUID;

public record NoteView(
        UUID authorId,
        String body,
        boolean internal,
        Instant createdAt
) {
}
