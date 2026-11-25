package com.chubb.claims.claim.entity;

import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.enums.Priority;
import com.chubb.claims.common.Auditable;
import com.chubb.claims.common.domain.Market;
import com.chubb.claims.common.domain.ProductType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
@Entity
@Table(name = "claim")
@Getter
@Setter
@NoArgsConstructor
public class Claim extends Auditable {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "claim_number", nullable = false, unique = true, length = 30)
    private String claimNumber;

    @Column(name = "policy_id", nullable = false)
    private UUID policyId;

    @Column(name = "claimant_id", nullable = false)
    private UUID claimantId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 2)
    private Market market;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false, length = 10)
    private ProductType productType;

    @Column(name = "sum_insured", nullable = false, precision = 18, scale = 2)
    private BigDecimal sumInsured;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal excess;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ClaimStatus status;

    @Column(name = "incident_date", nullable = false)
    private LocalDate incidentDate;

    @Column(name = "reported_at", nullable = false)
    private Instant reportedAt;

    @Column(name = "loss_description", nullable = false)
    private String lossDescription;

    @Column(name = "loss_location", length = 200)
    private String lossLocation;

    @Column(name = "assigned_handler_id")
    private UUID assignedHandlerId;

    @Column(name = "team_id", nullable = false)
    private UUID teamId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Priority priority = Priority.STANDARD;

    @Column(name = "sla_due_at", nullable = false)
    private Instant slaDueAt;

    @Version
    @Column(nullable = false)
    private Long version;

    public Claim(String claimNumber, UUID policyId, UUID claimantId, Market market, ProductType productType,
                 BigDecimal sumInsured, BigDecimal excess, String currency, ClaimStatus status,
                 LocalDate incidentDate, Instant reportedAt, String lossDescription, String lossLocation,
                 UUID teamId, Instant slaDueAt) {
        this.claimNumber = claimNumber;
        this.policyId = policyId;
        this.claimantId = claimantId;
        this.market = market;
        this.productType = productType;
        this.sumInsured = sumInsured;
        this.excess = excess;
        this.currency = currency;
        this.status = status;
        this.incidentDate = incidentDate;
        this.reportedAt = reportedAt;
        this.lossDescription = lossDescription;
        this.lossLocation = lossLocation;
        this.teamId = teamId;
        this.slaDueAt = slaDueAt;
    }
}
