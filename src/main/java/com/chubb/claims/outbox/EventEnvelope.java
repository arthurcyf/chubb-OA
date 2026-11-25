package com.chubb.claims.outbox;

import com.chubb.claims.common.domain.Market;
import java.time.Instant;
import java.util.UUID;

/**
 * The exact JSON shape published to Kafka. eventId is the outbox row's own id, so the
 * row and the published message always carry the same identity (consumers can dedupe on it).
 */
public record EventEnvelope<T>(
        UUID eventId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        UUID claimId,
        Market market,
        T payload
) {
}
