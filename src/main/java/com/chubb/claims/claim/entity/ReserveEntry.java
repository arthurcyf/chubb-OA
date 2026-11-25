package com.chubb.claims.claim.entity;

import com.chubb.claims.claim.enums.ReserveType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
@Entity
@Table(name = "reserve_entry")
@Getter
@NoArgsConstructor
public class ReserveEntry {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "claim_id", nullable = false)
    private UUID claimId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reserve_type", nullable = false, length = 10)
    private ReserveType reserveType;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "set_by", nullable = false)
    private UUID setBy;

    @Column(length = 500)
    private String reason;

    @Column(name = "set_at", nullable = false)
    private Instant setAt;

    public ReserveEntry(UUID claimId, ReserveType reserveType, BigDecimal amount, String currency,
                         UUID setBy, String reason, Instant setAt) {
        this.claimId = claimId;
        this.reserveType = reserveType;
        this.amount = amount;
        this.currency = currency;
        this.setBy = setBy;
        this.reason = reason;
        this.setAt = setAt;
    }
}
