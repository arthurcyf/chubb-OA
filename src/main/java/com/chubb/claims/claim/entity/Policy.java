package com.chubb.claims.claim.entity;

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
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
@Entity
@Table(name = "policy")
@Getter
@Setter
@NoArgsConstructor
public class Policy extends Auditable {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "policy_number", nullable = false, unique = true, length = 50)
    private String policyNumber;

    @Column(name = "holder_party_id", nullable = false)
    private UUID holderPartyId;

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

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    public Policy(String policyNumber, UUID holderPartyId, Market market, ProductType productType,
                   BigDecimal sumInsured, BigDecimal excess, String currency,
                   LocalDate startDate, LocalDate endDate) {
        this.policyNumber = policyNumber;
        this.holderPartyId = holderPartyId;
        this.market = market;
        this.productType = productType;
        this.sumInsured = sumInsured;
        this.excess = excess;
        this.currency = currency;
        this.startDate = startDate;
        this.endDate = endDate;
    }
}
