package com.chubb.claims.claim.service;

import com.chubb.claims.claim.dto.ApproveClaimRequest;
import com.chubb.claims.claim.dto.RejectClaimRequest;
import com.chubb.claims.claim.dto.RequestInfoRequest;
import com.chubb.claims.claim.dto.SettleClaimRequest;
import com.chubb.claims.claim.dto.WithdrawClaimRequest;
import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.entity.ClaimStatusHistory;
import com.chubb.claims.claim.entity.Handler;
import com.chubb.claims.claim.entity.InformationRequest;
import com.chubb.claims.claim.entity.Payment;
import com.chubb.claims.claim.entity.ReserveEntry;
import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.enums.InformationRequestStatus;
import com.chubb.claims.claim.enums.ReserveType;
import com.chubb.claims.claim.event.ClaimEvent;
import com.chubb.claims.claim.event.ClaimEventRecorder;
import com.chubb.claims.claim.repository.ClaimRepository;
import com.chubb.claims.claim.repository.ClaimStatusHistoryRepository;
import com.chubb.claims.claim.repository.HandlerRepository;
import com.chubb.claims.claim.repository.InformationRequestRepository;
import com.chubb.claims.claim.repository.PaymentRepository;
import com.chubb.claims.claim.repository.ReserveEntryRepository;
import com.chubb.claims.claim.statemachine.ClaimAction;
import com.chubb.claims.claim.statemachine.ClaimStateMachine;
import com.chubb.claims.claim.statemachine.TransitionGuardContext;
import com.chubb.claims.common.auth.Actor;
import com.chubb.claims.common.auth.ActorContext;
import com.chubb.claims.common.auth.Role;
import com.chubb.claims.common.error.BusinessRuleViolationException;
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
 * status-history-write / outbox-event shape - splitting each into its own service would
 * just scatter that shared shape across six files.
 */
@Service
public class ClaimTransitionService {

    private final ClaimRepository claimRepository;
    private final ClaimAccessGuard claimAccessGuard;
    private final ClaimStatusHistoryRepository statusHistoryRepository;
    private final InformationRequestRepository informationRequestRepository;
    private final ReserveEntryRepository reserveEntryRepository;
    private final HandlerRepository handlerRepository;
    private final PaymentRepository paymentRepository;
    private final ClaimEventRecorder eventRecorder;
    private final Clock clock;

    public ClaimTransitionService(ClaimRepository claimRepository, ClaimAccessGuard claimAccessGuard,
                                   ClaimStatusHistoryRepository statusHistoryRepository,
                                   InformationRequestRepository informationRequestRepository,
                                   ReserveEntryRepository reserveEntryRepository, HandlerRepository handlerRepository,
                                   PaymentRepository paymentRepository, ClaimEventRecorder eventRecorder,
                                   Clock clock) {
        this.claimRepository = claimRepository;
        this.claimAccessGuard = claimAccessGuard;
        this.statusHistoryRepository = statusHistoryRepository;
        this.informationRequestRepository = informationRequestRepository;
        this.reserveEntryRepository = reserveEntryRepository;
        this.handlerRepository = handlerRepository;
        this.paymentRepository = paymentRepository;
        this.eventRecorder = eventRecorder;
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

        InformationRequest infoRequest = informationRequestRepository.save(
                new InformationRequest(claimId, actor.userId(), request.question(), request.dueAt()));
        statusHistoryRepository.save(new ClaimStatusHistory(claimId, fromStatus, toStatus, actor.userId(), null, clock.instant()));

        eventRecorder.record(claim, new ClaimEvent.InformationRequested(infoRequest.getId(), infoRequest.getQuestion(),
                infoRequest.getDueAt()));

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

        // Emitted whether or not the claim transitioned: the information was provided either way.
        eventRecorder.record(claim, new ClaimEvent.InformationProvided(requestId));

        return claim;
    }

    @Transactional
    public Claim approve(UUID claimId, ApproveClaimRequest request) {
        Actor actor = ActorContext.current();
        Claim claim = loadClaim(claimId);
        claimAccessGuard.assertOfficerOwnsClaim(claim, actor);
        assertVersionMatches(claim, request.version());

        BigDecimal reserveAmount = currentIndemnityReserve(claimId);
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

        eventRecorder.record(claim, new ClaimEvent.ClaimApproved(ClaimEvent.money(reserveAmount), claim.getCurrency()));

        return claim;
    }

    /**
     * The reason code is stored on the status-history row as "CODE: note" (same shape as the
     * seeded rejected claim), so the audit trail carries the reason without a new column.
     * reasonCode is deliberately not @NotBlank on the DTO: the state machine's REJECT guard
     * is the single place that rule lives, and it reports 422 REASON_REQUIRED.
     */
    @Transactional
    public Claim reject(UUID claimId, RejectClaimRequest request) {
        Actor actor = ActorContext.current();
        Claim claim = loadClaim(claimId);
        claimAccessGuard.assertOfficerOwnsClaim(claim, actor);
        assertVersionMatches(claim, request.version());

        ClaimStatus fromStatus = claim.getStatus();
        ClaimStatus toStatus = ClaimStateMachine.transition(fromStatus, ClaimAction.REJECT,
                TransitionGuardContext.forReject(request.reasonCode()));

        String reasonCode = request.reasonCode().trim();
        String historyReason = request.note() == null || request.note().isBlank()
                ? reasonCode
                : reasonCode + ": " + request.note().trim();

        claim.setStatus(toStatus);
        claim = claimRepository.save(claim);
        statusHistoryRepository.save(new ClaimStatusHistory(claimId, fromStatus, toStatus, actor.userId(),
                historyReason, clock.instant()));

        eventRecorder.record(claim, new ClaimEvent.ClaimRejected(reasonCode));

        return claim;
    }

    /**
     * Full-and-final settlement only: the paid amount must equal the current indemnity
     * reserve exactly. Records the payment and appends a zero INDEMNITY reserve entry, so the
     * claim's outstanding liability visibly drops to zero in the append-only reserve history.
     */
    @Transactional
    public Claim settle(UUID claimId, SettleClaimRequest request) {
        Actor actor = ActorContext.current();
        Claim claim = loadClaim(claimId);
        claimAccessGuard.assertOfficerOwnsClaim(claim, actor);
        assertVersionMatches(claim, request.version());

        ClaimStatus fromStatus = claim.getStatus();
        ClaimStatus toStatus = ClaimStateMachine.transition(fromStatus, ClaimAction.SETTLE, TransitionGuardContext.none());

        BigDecimal reserveAmount = currentIndemnityReserve(claimId);
        if (reserveAmount == null || request.amount().compareTo(reserveAmount) != 0) {
            throw new BusinessRuleViolationException("SETTLEMENT_AMOUNT_MISMATCH",
                    "Settlement is full-and-final: the amount must equal the current indemnity reserve ("
                            + (reserveAmount == null ? "none set" : reserveAmount.toPlainString()) + ").");
        }

        Instant now = clock.instant();
        claim.setStatus(toStatus);
        claim = claimRepository.save(claim);
        paymentRepository.save(new Payment(claimId, request.amount(), claim.getCurrency(), request.reference(), now));
        reserveEntryRepository.save(new ReserveEntry(claimId, ReserveType.INDEMNITY, BigDecimal.ZERO.setScale(2),
                claim.getCurrency(), actor.userId(), "Full and final settlement paid.", now));
        statusHistoryRepository.save(new ClaimStatusHistory(claimId, fromStatus, toStatus, actor.userId(), null, now));

        eventRecorder.record(claim, new ClaimEvent.ClaimSettled(ClaimEvent.money(request.amount()), claim.getCurrency(),
                ClaimEvent.money(BigDecimal.ZERO)));

        return claim;
    }

    /**
     * Claimant-only (enforced by the state machine's WITHDRAW guard, which reports 403 for
     * officers). Another claimant's claim reads as 404, same non-enumeration rule as the
     * detail endpoint. Any still-OPEN information requests are cancelled, since nobody will
     * answer them on a withdrawn claim.
     */
    @Transactional
    public Claim withdraw(UUID claimId, WithdrawClaimRequest request) {
        Actor actor = ActorContext.current();
        Claim claim = loadClaim(claimId);
        boolean actorIsClaimant = actor.role() == Role.CLAIMANT;
        if (actorIsClaimant && !claim.getClaimantId().equals(actor.userId())) {
            throw new NotFoundException("Claim not found: " + claimId);
        }
        assertVersionMatches(claim, request.version());

        ClaimStatus fromStatus = claim.getStatus();
        ClaimStatus toStatus = ClaimStateMachine.transition(fromStatus, ClaimAction.WITHDRAW,
                TransitionGuardContext.forWithdraw(actorIsClaimant));

        Instant now = clock.instant();
        claim.setStatus(toStatus);
        claim = claimRepository.save(claim);

        informationRequestRepository.findByClaimIdOrderByCreatedAtAsc(claimId).stream()
                .filter(r -> r.getStatus() == InformationRequestStatus.OPEN)
                .forEach(r -> {
                    r.setStatus(InformationRequestStatus.CANCELLED);
                    informationRequestRepository.save(r);
                });

        statusHistoryRepository.save(new ClaimStatusHistory(claimId, fromStatus, toStatus, actor.userId(),
                request.reason(), now));

        eventRecorder.record(claim, new ClaimEvent.ClaimWithdrawn(fromStatus.name()));

        return claim;
    }

    private BigDecimal currentIndemnityReserve(UUID claimId) {
        return reserveEntryRepository.findCurrentReservesByClaimId(claimId).stream()
                .filter(r -> r.getReserveType() == ReserveType.INDEMNITY)
                .map(ReserveEntry::getAmount)
                .findFirst()
                .orElse(null);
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
