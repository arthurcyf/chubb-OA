package com.chubb.claims.claim.repository;

import com.chubb.claims.claim.entity.ClaimNote;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClaimNoteRepository extends JpaRepository<ClaimNote, UUID> {

    List<ClaimNote> findByClaimIdOrderByCreatedAtAsc(UUID claimId);
}
