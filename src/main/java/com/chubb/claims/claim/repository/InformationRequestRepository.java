package com.chubb.claims.claim.repository;

import com.chubb.claims.claim.entity.InformationRequest;
import com.chubb.claims.claim.enums.InformationRequestStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InformationRequestRepository extends JpaRepository<InformationRequest, UUID> {

    List<InformationRequest> findByClaimIdOrderByCreatedAtAsc(UUID claimId);

    List<InformationRequest> findByClaimIdAndStatus(UUID claimId, InformationRequestStatus status);
}
