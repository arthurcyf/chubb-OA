package com.chubb.claims.claim.repository;

import com.chubb.claims.claim.entity.ClaimStatusHistory;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClaimStatusHistoryRepository extends JpaRepository<ClaimStatusHistory, UUID> {

    List<ClaimStatusHistory> findByClaimIdOrderByOccurredAtAsc(UUID claimId);
}
