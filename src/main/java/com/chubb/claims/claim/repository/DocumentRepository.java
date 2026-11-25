package com.chubb.claims.claim.repository;

import com.chubb.claims.claim.entity.Document;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DocumentRepository extends JpaRepository<Document, UUID> {

    List<Document> findByClaimIdOrderByCreatedAtAsc(UUID claimId);
}
