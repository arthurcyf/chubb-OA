package com.chubb.claims.claim.service;

import com.chubb.claims.claim.dto.ApproveClaimRequest;
import com.chubb.claims.claim.dto.RequestInfoRequest;
import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.entity.ClaimStatusHistory;
import com.chubb.claims.claim.entity.Handler;
import com.chubb.claims.claim.entity.InformationRequest;
import com.chubb.claims.claim.entity.ReserveEntry;
import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.enums.InformationRequestStatus;
import com.chubb.claims.claim.enums.ReserveType;
import com.chubb.claims.claim.repository.ClaimRepository;
import com.chubb.claims.claim.repository.ClaimStatusHistoryRepository;
import com.chubb.claims.claim.repository.HandlerRepository;
import com.chubb.claims.claim.repository.InformationRequestRepository;
import com.chubb.claims.claim.repository.ReserveEntryRepository;
import com.chubb.claims.claim.statemachine.ClaimAction;
import com.chubb.claims.claim.statemachine.ClaimStateMachine;
import com.chubb.claims.claim.statemachine.TransitionGuardContext;
import com.chubb.claims.common.auth.Actor;
import com.chubb.claims.common.auth.ActorContext;
import com.chubb.claims.common.auth.Role;
import com.chubb.claims.common.error.ConflictException;
import com.chubb.claims.common.error.ForbiddenException;
import com.chubb.claims.common.error.NotFoundException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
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
    private final ClaimAccessGuard claimAccessGuard;
    private final ClaimStatusHistoryRepository statusHistoryRepository;
    private final InformationRequestRepository informationRequestRepository;
    private final ReserveEntryRepository reserveEntryRepository;
    private final HandlerRepository handlerRepository;
    private final Clock clock;

    public ClaimTransitionService(ClaimRepository claimRepository, ClaimAccessGuard claimAccessGuard,
                                   ClaimStatusHistoryRepository statusHistoryRepository,
                                   InformationRequestRepository informationRequestRepository,
                                   ReserveEntryRepository reserveEntryRepository, HandlerRepository handlerRepository,
                                   Clock clock) {
        this.claimRepository = claimRepository;
        this.claimAccessGuard = claimAccessGuard;
        this.statusHistoryRepository = statusHistoryRepository;
        this.informationRequestRepository = informationRequestRepository;
        this.reserveEntryRepository = reserveEntryRepository;
        this.handlerRepository = handlerRepository;
        this.clock = clock;
    }

    @Transactional
    public Claim requestInfo(UUID claimId, RequestInfoRequest request) {
        Actor actor = ActorContext.current();
        Claim claim = loadClaim(claimId);
        claimAccessGuard.assertOfficerOwnsClaim(claim, actor);
        assertVersionMatches(claim, request.version());

        ClaimStatus fromStatus = claim.getStatus();
        ClaimStatus toStatus = ClaimStateMachine.transition(fromStatus, ClaimAction.REQUEST_INFO, TransitionGuardContext.none());

        claim.setStatus(toStatus);
        claim = claimRepository.save(claim);

        informationRequestRepository.save(new InformationRequest(claimId, actor.userId(), request.question(), request.dueAt()));
        statusHistoryRepository.save(new ClaimStatusHistory(claimId, fromStatus, toStatus, actor.userId(), null, clock.instant()));

        return claim;
    }

    /**
     * Marks the request ANSWERED and, if no other OPEN request remains on the claim,
     * auto-transitions AWAITING_INFO -> UNDER_ASSESSMENT with the responder as actor.
     * The full request list is fetched once up front and mutated/inspected in memory so
     * the "any other OPEN request" check reflects this very update, with no reliance on
     * query-after-write flush timing.
     */
    @Transactional
    public Claim respondToInformationRequest(UUID claimId, UUID requestId, String responseText) {
        Actor actor = ActorContext.current();
        if (actor.role() != Role.CLAIMANT) {
            throw new ForbiddenException("Only the claimant can respond to an information request.");
        }

        Claim claim = loadClaim(claimId);
        if (!claim.getClaimantId().equals(actor.userId())) {
            throw new NotFoundException("Claim not found: " + claimId);
        }
        if (claim.getStatus() != ClaimStatus.AWAITING_INFO) {
            throw new ConflictException("CLAIM_NOT_AWAITING_INFO", "This claim is not currently awaiting information.");
        }

        List<InformationRequest> requests = informationRequestRepository.findByClaimIdOrderByCreatedAtAsc(claimId);
        InformationRequest target = requests.stream()
                .filter(r -> r.getId().equals(requestId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Information request not found: " + requestId));

        if (target.getStatus() != InformationRequestStatus.OPEN) {
            throw new ConflictException("ALREADY_ANSWERED", "This information request has already been answered or cancelled.");
        }

        Instant now = clock.instant();
        target.setStatus(InformationRequestStatus.ANSWERED);
        target.setResponseText(responseText);
        target.setRespondedAt(now);
        informationRequestRepository.save(target);

        boolean anyOtherOpen = requests.stream()
                .anyMatch(r -> !r.getId().equals(requestId) && r.getStatus() == InformationRequestStatus.OPEN);

        if (!anyOtherOpen) {
            ClaimStatus fromStatus = claim.getStatus();
            ClaimStatus toStatus = ClaimStateMachine.transition(fromStatus, ClaimAction.PROVIDE_INFO, TransitionGuardContext.none());
            claim.setStatus(toStatus);
            claim = claimRepository.save(claim);
            statusHistoryRepository.save(new ClaimStatusHistory(claimId, fromStatus, toStatus, actor.userId(), null, now));
        }

        return claim;
    }

    @Transactional
    public Claim approve(UUID claimId, ApproveClaimRequest request) {
        Actor actor = ActorContext.current();
        Claim claim = loadClaim(claimId);
        claimAccessGuard.assertOfficerOwnsClaim(claim, actor);
        assertVersionMatches(claim, request.version());

        BigDecimal reserveAmount = reserveEntryRepository.findCurrentReservesByClaimId(claimId).stream()
                .filter(r -> r.getReserveType() == ReserveType.INDEMNITY)
                .map(ReserveEntry::getAmount)
                .findFirst()
                .orElse(null);
        BigDecimal reserveCap = claim.getSumInsured().subtract(claim.getExcess());

        Handler actingHandler = handlerRepository.findByPartyId(actor.userId())
                .orElseThrow(() -> new IllegalStateException("No handler record for actor " + actor.userId()));
        boolean actingAsManager = actor.role() == Role.MANAGER;

        TransitionGuardContext context = TransitionGuardContext.forApprove(reserveAmount, reserveCap,
                actingHandler.getAuthorityLimit(), actingAsManager);

        ClaimStatus fromStatus = claim.getStatus();
        ClaimStatus toStatus = ClaimStateMachine.transition(fromStatus, ClaimAction.APPROVE, context);

        claim.setStatus(toStatus);
        claim = claimRepository.save(claim);
        statusHistoryRepository.save(new ClaimStatusHistory(claimId, fromStatus, toStatus, actor.userId(), null, clock.instant()));

        return claim;
    }

    private Claim loadClaim(UUID claimId) {
        return claimRepository.findById(claimId)
                .orElseThrow(() -> new NotFoundException("Claim not found: " + claimId));
    }

    private void assertVersionMatches(Claim claim, Long expectedVersion) {
        if (!claim.getVersion().equals(expectedVersion)) {
            throw new ConflictException("STALE_VERSION",
                    "Claim has been modified since you loaded it - reload and retry with the current version.");
        }
    }
}
