package com.chubb.claims.outbox;

import com.chubb.claims.common.domain.Market;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Generic and domain-agnostic: knows nothing about claims beyond the envelope's claimId /
 * market fields. MANDATORY propagation makes "must run inside the caller's transaction"
 * enforced rather than conventional - appending an event outside the business
 * transaction would defeat the whole point of the outbox.
 */
@Component
public class OutboxWriter {

    static final int SCHEMA_VERSION = 1;

    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final String topic;

    public OutboxWriter(OutboxRepository outboxRepository, ObjectMapper objectMapper, Clock clock,
                        @Value("${claims.outbox.topic}") String topic) {
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.topic = topic;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent append(String aggregateType, UUID aggregateId, String eventType, Market market, Object payload) {
        UUID eventId = UUID.randomUUID();
        Instant occurredAt = clock.instant();
        EventEnvelope<Object> envelope = new EventEnvelope<>(eventId, eventType, SCHEMA_VERSION, occurredAt,
                aggregateId, market, payload);
        Map<String, String> headers = Map.of("eventType", eventType, "market", market.name());

        OutboxEvent event = new OutboxEvent(eventId, aggregateType, aggregateId, eventType, SCHEMA_VERSION, topic,
                toJson(envelope), toJson(headers), occurredAt);
        return outboxRepository.save(event);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize outbox event", e);
        }
    }
}
