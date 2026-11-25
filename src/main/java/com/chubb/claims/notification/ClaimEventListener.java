package com.chubb.claims.notification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Stand-in for a real notification channel (email/SMS/push are out of scope). Consumes
 * from Kafka rather than being called in-process, so it exercises the same path a separate
 * notification service would. Only reads eventType/claimId out of the envelope - a log
 * line doesn't need the typed payload. Idempotent by nature (logging twice is harmless),
 * which is what the relay's at-least-once delivery requires of every consumer.
 */
@Component
public class ClaimEventListener {

    private static final Logger log = LoggerFactory.getLogger(ClaimEventListener.class);

    private final ObjectMapper objectMapper;

    public ClaimEventListener(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "${claims.outbox.topic}", groupId = "claims-notification")
    public void onEvent(String rawEnvelope) {
        try {
            JsonNode envelope = objectMapper.readTree(rawEnvelope);
            log.info("notify claimant of claim {}: {} (eventId {})", envelope.path("claimId").asText(),
                    envelope.path("eventType").asText(), envelope.path("eventId").asText());
        } catch (Exception e) {
            // A malformed message must not block the partition - log and move on.
            log.warn("Skipping unparseable claim event: {}", e.getMessage());
        }
    }
}
