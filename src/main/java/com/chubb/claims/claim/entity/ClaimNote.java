package com.chubb.claims.claim.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "claim_note")
@Getter
@NoArgsConstructor
public class ClaimNote {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "claim_id", nullable = false)
    private UUID claimId;

    @Column(name = "author_id", nullable = false)
    private UUID authorId;

    @Column(nullable = false)
    private String body;

    @Column(nullable = false)
    private boolean internal = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public ClaimNote(UUID claimId, UUID authorId, String body, boolean internal, Instant createdAt) {
        this.claimId = claimId;
        this.authorId = authorId;
        this.body = body;
        this.internal = internal;
        this.createdAt = createdAt;
    }
}
