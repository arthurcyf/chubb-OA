package com.chubb.claims.claim.service;

import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.entity.ClaimStatusHistory;
import com.chubb.claims.claim.entity.Handler;
import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.event.ClaimEvent;
import com.chubb.claims.claim.event.ClaimEventRecorder;
import com.chubb.claims.claim.repository.ClaimRepository;
import com.chubb.claims.claim.repository.ClaimStatusHistoryRepository;
import com.chubb.claims.claim.repository.HandlerRepository;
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
 * Self-assignment only ("an officer picks it up") - there is no endpoint for assigning a
 * claim to someone else. Whether the transition is legal at all comes from
 * ClaimStateMachine (one source of truth for the transition graph); assign still reports
 * an illegal attempt as 409 ALREADY_ASSIGNED rather than the state machine's own 422
 * INVALID_TRANSITION, because that's the status code the brief specifies for this endpoint.
 */
@Service
public class ClaimAssignmentService {

    private final ClaimRepository claimRepository;
    private final HandlerRepository handlerRepository;
    private final ClaimStatusHistoryRepository statusHistoryRepository;
    private final ClaimEventRecorder eventRecorder;
    private final Clock clock;

    public ClaimAssignmentService(ClaimRepository claimRepository, HandlerRepository handlerRepository,
                                   ClaimStatusHistoryRepository statusHistoryRepository, ClaimEventRecorder eventRecorder,
                                   Clock clock) {
        this.claimRepository = claimRepository;
        this.handlerRepository = handlerRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.eventRecorder = eventRecorder;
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

        if (!ClaimStateMachine.canTransition(claim.getStatus(), ClaimAction.ASSIGN)) {
            throw new ConflictException("ALREADY_ASSIGNED",
                    "Claim is not awaiting assignment (current status: " + claim.getStatus() + ").");
        }
        if (!claim.getVersion().equals(expectedVersion)) {
            throw new ConflictException("STALE_VERSION",
                    "Claim has been modified since you loaded it - reload and retry with the current version.");
        }

        Handler handler = handlerRepository.findByPartyId(actor.userId())
                .orElseThrow(() -> new IllegalStateException("No handler record for actor " + actor.userId()));

        ClaimStatus fromStatus = claim.getStatus();
        ClaimStatus toStatus = ClaimStateMachine.transition(fromStatus, ClaimAction.ASSIGN, TransitionGuardContext.none());

        claim.setStatus(toStatus);
        claim.setAssignedHandlerId(handler.getId());
        claim = claimRepository.save(claim);

        statusHistoryRepository.save(new ClaimStatusHistory(claim.getId(), fromStatus, toStatus,
                actor.userId(), null, clock.instant()));

        eventRecorder.record(claim, new ClaimEvent.ClaimAssigned(handler.getId()));

        return claim;
    }
}
