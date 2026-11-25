package com.chubb.claims.claim.service;

import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.entity.ClaimStatusHistory;
import com.chubb.claims.claim.entity.Handler;
import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.repository.ClaimRepository;
import com.chubb.claims.claim.repository.ClaimStatusHistoryRepository;
import com.chubb.claims.claim.repository.HandlerRepository;
import com.chubb.claims.common.auth.Actor;
import com.chubb.claims.common.auth.ActorContext;
import com.chubb.claims.common.auth.Role;
import com.chubb.claims.common.error.ConflictException;
import com.chubb.claims.common.error.ForbiddenException;
import com.chubb.claims.common.error.NotFoundException;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Self-assignment only ("an officer picks it up") - there is no endpoint for assigning a
 * claim to someone else. This duplicates the single SUBMITTED->UNDER_ASSESSMENT rule that
 * ClaimStateMachine will also encode once it lands in Phase 2; it'll be refactored to call
 * the state machine then so there's one source of truth for every transition.
 */
@Service
public class ClaimAssignmentService {

    private final ClaimRepository claimRepository;
    private final HandlerRepository handlerRepository;
    private final ClaimStatusHistoryRepository statusHistoryRepository;
    private final Clock clock;

    public ClaimAssignmentService(ClaimRepository claimRepository, HandlerRepository handlerRepository,
                                   ClaimStatusHistoryRepository statusHistoryRepository, Clock clock) {
        this.claimRepository = claimRepository;
        this.handlerRepository = handlerRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.clock = clock;
    }

    @Transactional
    public Claim assign(UUID claimId, Long expectedVersion) {
        Actor actor = ActorContext.current();
        if (actor.role() == Role.CLAIMANT) {
            throw new ForbiddenException("Only claims officers can assign claims.");
        }

        Claim claim = claimRepository.findById(claimId)
                .orElseThrow(() -> new NotFoundException("Claim not found: " + claimId));

        if (claim.getStatus() != ClaimStatus.SUBMITTED) {
            throw new ConflictException("ALREADY_ASSIGNED",
                    "Claim is not awaiting assignment (current status: " + claim.getStatus() + ").");
        }
        if (!claim.getVersion().equals(expectedVersion)) {
            throw new ConflictException("STALE_VERSION",
                    "Claim has been modified since you loaded it - reload and retry with the current version.");
        }

        Handler handler = handlerRepository.findByPartyId(actor.userId())
                .orElseThrow(() -> new IllegalStateException("No handler record for actor " + actor.userId()));

        claim.setStatus(ClaimStatus.UNDER_ASSESSMENT);
        claim.setAssignedHandlerId(handler.getId());
        claim = claimRepository.save(claim);

        statusHistoryRepository.save(new ClaimStatusHistory(claim.getId(), ClaimStatus.SUBMITTED,
                ClaimStatus.UNDER_ASSESSMENT, actor.userId(), null, clock.instant()));

        return claim;
    }
}
