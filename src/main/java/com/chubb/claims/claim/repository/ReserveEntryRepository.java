package com.chubb.claims.claim.repository;

import com.chubb.claims.claim.entity.ReserveEntry;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReserveEntryRepository extends JpaRepository<ReserveEntry, UUID> {

    List<ReserveEntry> findByClaimIdOrderBySetAtAsc(UUID claimId);

    /** The "current" reserve is the latest entry per reserve_type - this is append-only. */
    @Query(value = "SELECT DISTINCT ON (reserve_type) * FROM reserve_entry "
            + "WHERE claim_id = :claimId ORDER BY reserve_type, set_at DESC", nativeQuery = true)
    List<ReserveEntry> findCurrentReservesByClaimId(@Param("claimId") UUID claimId);
}
