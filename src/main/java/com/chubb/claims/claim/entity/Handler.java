package com.chubb.claims.claim.entity;

import com.chubb.claims.claim.enums.HandlerRole;
import com.chubb.claims.common.Auditable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
@Entity
@Table(name = "handler")
@Getter
@Setter
@NoArgsConstructor
public class Handler extends Auditable {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "party_id", nullable = false)
    private UUID partyId;

    @Column(name = "team_id", nullable = false)
    private UUID teamId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private HandlerRole role;

    @Column(name = "authority_limit", nullable = false, precision = 18, scale = 2)
    private BigDecimal authorityLimit;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency;

    public Handler(UUID partyId, UUID teamId, HandlerRole role, BigDecimal authorityLimit, String currency) {
        this.partyId = partyId;
        this.teamId = teamId;
        this.role = role;
        this.authorityLimit = authorityLimit;
        this.currency = currency;
    }
}
