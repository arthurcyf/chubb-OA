package com.chubb.claims.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One row per domain event, written in the same transaction as the state change it
 * describes. payload holds the complete envelope (not just business fields) so the relay
 * publishes it to Kafka byte-for-byte unchanged. The id is assigned by OutboxWriter, not
 * generated, because it doubles as the envelope's eventId.
 */
@Entity
@Table(name = "outbox")
@Getter
@Setter
@NoArgsConstructor
public class OutboxEvent {

    @Id
    private UUID id;

    @Column(name = "aggregate_type", nullable = false, length = 50)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    @Column(name = "event_type", nullable = false, length = 50)
    private String eventType;

    @Column(name = "schema_version", nullable = false)
    private int schemaVersion;

    @Column(nullable = false, length = 100)
    private String topic;

    // Same lesson as the CHAR(3) currency columns: Hibernate's schema validator needs the
    // JDBC type hint to accept Postgres jsonb, columnDefinition alone isn't enough.
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private String payload;

    @JdbcTypeCode(SqlTypes.JSON)
    private String headers;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "last_error")
    private String lastError;

    public OutboxEvent(UUID id, String aggregateType, UUID aggregateId, String eventType, int schemaVersion,
                       String topic, String payload, String headers, Instant occurredAt) {
        this.id = id;
        this.aggregateType = aggregateType;
        this.aggregateId = aggregateId;
        this.eventType = eventType;
        this.schemaVersion = schemaVersion;
        this.topic = topic;
        this.payload = payload;
        this.headers = headers;
        this.occurredAt = occurredAt;
        this.createdAt = occurredAt;
    }
}
