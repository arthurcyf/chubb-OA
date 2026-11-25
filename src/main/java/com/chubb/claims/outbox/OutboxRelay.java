package com.chubb.claims.outbox;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polls unpublished outbox rows and publishes each to Kafka, waiting for the broker ack
 * before stamping published_at. At-least-once: a crash between the ack and the commit
 * re-sends on the next tick, so consumers must tolerate duplicates (envelope eventId is
 * stable across re-sends, so they can dedupe on it).
 *
 * The transaction is opened explicitly via TransactionTemplate rather than @Transactional
 * on the @Scheduled method, so there's no doubt about whether the scheduler invokes the
 * method through the transactional proxy - the FOR UPDATE SKIP LOCKED row locks must be
 * held for the whole batch.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final long SEND_TIMEOUT_SECONDS = 10;

    private final OutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final int batchSize;

    public OutboxRelay(OutboxRepository outboxRepository, KafkaTemplate<String, String> kafkaTemplate,
                       TransactionTemplate transactionTemplate, ObjectMapper objectMapper, Clock clock,
                       @Value("${claims.outbox.relay.batch-size}") int batchSize) {
        this.outboxRepository = outboxRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${claims.outbox.relay.poll-interval-ms}")
    public void publishPending() {
        transactionTemplate.executeWithoutResult(status -> {
            List<OutboxEvent> batch = outboxRepository.lockNextBatch(batchSize);
            for (OutboxEvent event : batch) {
                publish(event);
                outboxRepository.save(event);
            }
        });
    }

    private void publish(OutboxEvent event) {
        try {
            ProducerRecord<String, String> record = new ProducerRecord<>(event.getTopic(),
                    event.getAggregateId().toString(), event.getPayload());
            addHeaders(record, event.getHeaders());
            kafkaTemplate.send(record).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            event.setPublishedAt(clock.instant());
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            event.setAttempts(event.getAttempts() + 1);
            event.setLastError(e.getMessage());
            log.warn("Failed to publish outbox event {} ({}), attempt {}: {}", event.getId(), event.getEventType(),
                    event.getAttempts(), e.getMessage());
        }
    }

    private void addHeaders(ProducerRecord<String, String> record, String headersJson) throws Exception {
        if (headersJson == null) {
            return;
        }
        Map<String, String> headers = objectMapper.readValue(headersJson, new TypeReference<>() {
        });
        headers.forEach((key, value) -> record.headers().add(key, value.getBytes(StandardCharsets.UTF_8)));
    }
}
