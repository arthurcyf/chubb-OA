package com.chubb.claims.claim.repository;

import com.chubb.claims.claim.entity.ReserveEntry;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReserveEntryRepository extends JpaRepository<ReserveEntry, UUID> {

    List<ReserveEntry> findByClaimIdOrderBySetAtAsc(UUID claimId);
}
