package com.chubb.claims.claim.repository;

import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.common.domain.Market;
import com.chubb.claims.common.domain.ProductType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClaimRepository extends JpaRepository<Claim, UUID> {

    Optional<Claim> findByClaimNumber(String claimNumber);

    List<Claim> findByClaimantIdOrderByCreatedAtDesc(UUID claimantId);

    /**
     * Null filter params mean "don't filter on this field" - a single query with
     * optional predicates, rather than a Specification, keeps this simple to read without
     * adding a dynamic-query abstraction for four filters.
     */
    @Query("""
            SELECT c FROM Claim c
            WHERE (:status IS NULL OR c.status = :status)
              AND (:market IS NULL OR c.market = :market)
              AND (:productType IS NULL OR c.productType = :productType)
              AND (:unassignedOnly = FALSE OR c.assignedHandlerId IS NULL)
              AND (:handlerId IS NULL OR c.assignedHandlerId = :handlerId)
            """)
    Page<Claim> findWorkQueue(@Param("status") ClaimStatus status,
                               @Param("market") Market market,
                               @Param("productType") ProductType productType,
                               @Param("unassignedOnly") boolean unassignedOnly,
                               @Param("handlerId") UUID handlerId,
                               Pageable pageable);
}
