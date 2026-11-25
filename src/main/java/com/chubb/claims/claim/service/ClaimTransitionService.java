package com.chubb.claims.claim.service;

import com.chubb.claims.claim.dto.RequestInfoRequest;
import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.entity.ClaimStatusHistory;
import com.chubb.claims.claim.entity.Handler;
import com.chubb.claims.claim.entity.InformationRequest;
import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.repository.ClaimRepository;
import com.chubb.claims.claim.repository.ClaimStatusHistoryRepository;
import com.chubb.claims.claim.repository.HandlerRepository;
import com.chubb.claims.claim.repository.InformationRequestRepository;
import com.chubb.claims.claim.statemachine.ClaimAction;
import com.chubb.claims.claim.statemachine.ClaimStateMachine;
import com.chubb.claims.claim.statemachine.TransitionGuardContext;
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
 * Hosts every transition that mutates an existing (already-assigned) claim: request-info,
 * respond-to-information-request, approve, reject, settle, withdraw. Grouped together
 * because they share the same claim-lookup / version-check / officer-ownership /
 * status-history-write shape - splitting each into its own service would just scatter
 * that shared shape across five files.
 */
@Service
public class ClaimTransitionService {

    private final ClaimRepository claimRepository;
    private final HandlerRepository handlerRepository;
    private final ClaimStatusHistoryRepository statusHistoryRepository;
    private final InformationRequestRepository informationRequestRepository;
    private final Clock clock;

    public ClaimTransitionService(ClaimRepository claimRepository, HandlerRepository handlerRepository,
                                   ClaimStatusHistoryRepository statusHistoryRepository,
                                   InformationRequestRepository informationRequestRepository, Clock clock) {
        this.claimRepository = claimRepository;
        this.handlerRepository = handlerRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.informationRequestRepository = informationRequestRepository;
        this.clock = clock;
    }

    @Transactional
    public Claim requestInfo(UUID claimId, RequestInfoRequest request) {
        Actor actor = ActorContext.current();
        Claim claim = loadClaim(claimId);
        assertOfficerOwnsClaim(claim, actor);
        assertVersionMatches(claim, request.version());

        ClaimStatus fromStatus = claim.getStatus();
        ClaimStatus toStatus = ClaimStateMachine.transition(fromStatus, ClaimAction.REQUEST_INFO, TransitionGuardContext.none());

        claim.setStatus(toStatus);
        claim = claimRepository.save(claim);

        informationRequestRepository.save(new InformationRequest(claimId, actor.userId(), request.question(), request.dueAt()));
        statusHistoryRepository.save(new ClaimStatusHistory(claimId, fromStatus, toStatus, actor.userId(), null, clock.instant()));

        return claim;
    }

    private Claim loadClaim(UUID claimId) {
        return claimRepository.findById(claimId)
                .orElseThrow(() -> new NotFoundException("Claim not found: " + claimId));
    }

    /** CLAIMANT can never act here; a HANDLER must be the claim's own assigned handler; MANAGER can act on any claim. */
    private void assertOfficerOwnsClaim(Claim claim, Actor actor) {
        if (actor.role() == Role.CLAIMANT) {
            throw new ForbiddenException("Only claims officers can act on this claim.");
        }
        if (actor.role() == Role.HANDLER) {
            Handler handler = handlerRepository.findByPartyId(actor.userId())
                    .orElseThrow(() -> new IllegalStateException("No handler record for actor " + actor.userId()));
            if (!handler.getId().equals(claim.getAssignedHandlerId())) {
                throw new ForbiddenException("This claim is not assigned to you.");
            }
        }
    }

    private void assertVersionMatches(Claim claim, Long expectedVersion) {
        if (!claim.getVersion().equals(expectedVersion)) {
            throw new ConflictException("STALE_VERSION",
                    "Claim has been modified since you loaded it - reload and retry with the current version.");
        }
    }
}
