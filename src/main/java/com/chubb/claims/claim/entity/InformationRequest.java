package com.chubb.claims.claim.entity;

import com.chubb.claims.claim.enums.InformationRequestStatus;
import com.chubb.claims.common.Auditable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "information_request")
@Getter
@Setter
@NoArgsConstructor
public class InformationRequest extends Auditable {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "claim_id", nullable = false)
    private UUID claimId;

    @Column(name = "requested_by", nullable = false)
    private UUID requestedBy;

    @Column(nullable = false)
    private String question;

    @Column(name = "due_at")
    private Instant dueAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private InformationRequestStatus status = InformationRequestStatus.OPEN;

    @Column(name = "response_text")
    private String responseText;

    @Column(name = "responded_at")
    private Instant respondedAt;

    public InformationRequest(UUID claimId, UUID requestedBy, String question, Instant dueAt) {
        this.claimId = claimId;
        this.requestedBy = requestedBy;
        this.question = question;
        this.dueAt = dueAt;
    }
}
