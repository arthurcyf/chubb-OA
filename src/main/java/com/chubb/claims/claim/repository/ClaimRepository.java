package com.chubb.claims.claim.repository;

import com.chubb.claims.claim.entity.Claim;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClaimRepository extends JpaRepository<Claim, UUID> {

    Optional<Claim> findByClaimNumber(String claimNumber);

    List<Claim> findByClaimantIdOrderByCreatedAtDesc(UUID claimantId);
}
