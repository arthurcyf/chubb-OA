package com.chubb.claims.claim.service;

import com.chubb.claims.claim.dto.ClaimSubmissionResponse;
import com.chubb.claims.claim.dto.SubmitClaimRequest;
import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.event.ClaimEvent;
import com.chubb.claims.claim.event.ClaimEventRecorder;
import com.chubb.claims.claim.entity.ClaimStatusHistory;
import com.chubb.claims.claim.entity.Policy;
import com.chubb.claims.claim.entity.Team;
import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.repository.ClaimRepository;
import com.chubb.claims.claim.repository.ClaimStatusHistoryRepository;
import com.chubb.claims.claim.repository.PolicyRepository;
import com.chubb.claims.claim.repository.TeamRepository;
import com.chubb.claims.common.BusinessDays;
import com.chubb.claims.common.auth.Actor;
import com.chubb.claims.common.auth.ActorContext;
import com.chubb.claims.common.auth.Role;
import com.chubb.claims.common.error.BusinessRuleViolationException;
import com.chubb.claims.common.error.ForbiddenException;
import com.chubb.claims.common.error.NotFoundException;
import com.chubb.claims.common.idempotency.IdempotencyStore;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClaimSubmissionService {

    private static final int SLA_BUSINESS_DAYS = 10;
    private static final String SUBMIT_OPERATION = "POST /api/claims";

    private final PolicyRepository policyRepository;
    private final ClaimRepository claimRepository;
    private final TeamRepository teamRepository;
    private final ClaimStatusHistoryRepository statusHistoryRepository;
    private final ClaimNumberGenerator claimNumberGenerator;
    private final ClaimEventRecorder eventRecorder;
    private final IdempotencyStore idempotencyStore;
    private final Clock clock;

    public ClaimSubmissionService(PolicyRepository policyRepository, ClaimRepository claimRepository,
                                   TeamRepository teamRepository, ClaimStatusHistoryRepository statusHistoryRepository,
                                   ClaimNumberGenerator claimNumberGenerator, ClaimEventRecorder eventRecorder,
                                   IdempotencyStore idempotencyStore, Clock clock) {
        this.policyRepository = policyRepository;
        this.claimRepository = claimRepository;
        this.teamRepository = teamRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.claimNumberGenerator = claimNumberGenerator;
        this.eventRecorder = eventRecorder;
        this.idempotencyStore = idempotencyStore;
        this.clock = clock;
    }

    /** The response to return, and whether it was replayed from an earlier request with the same key. */
    public record SubmissionResult(ClaimSubmissionResponse response, boolean replayed) {
    }

    /**
     * Submits a claim. With an idempotency key, a retry of a request that already succeeded
     * returns the original response instead of creating a second claim. The key row, the
     * claim, its history row and its outbox event all commit in this one transaction.
     *
     * @param idempotencyKey the client's Idempotency-Key header, or null if it sent none
     */
    @Transactional
    public SubmissionResult submit(SubmitClaimRequest request, String idempotencyKey) {
        Actor actor = ActorContext.current();
        if (actor.role() != Role.CLAIMANT) {
            throw new ForbiddenException("Only claimants can submit claims.");
        }

        if (idempotencyKey == null) {
            return new SubmissionResult(createClaim(actor, request), false);
        }

        IdempotencyStore.validateKey(idempotencyKey);
        String requestHash = idempotencyStore.hash(SUBMIT_OPERATION, request);
        if (!idempotencyStore.tryReserve(actor.userId(), idempotencyKey, requestHash)) {
            ClaimSubmissionResponse original = idempotencyStore.replay(actor.userId(), idempotencyKey, requestHash,
                    ClaimSubmissionResponse.class);
            return new SubmissionResult(original, true);
        }

        ClaimSubmissionResponse response = createClaim(actor, request);
        idempotencyStore.complete(actor.userId(), idempotencyKey, HttpStatus.CREATED.value(), response);
        return new SubmissionResult(response, false);
    }

    private ClaimSubmissionResponse createClaim(Actor actor, SubmitClaimRequest request) {
        Policy policy = policyRepository.findByPolicyNumber(request.policyNumber())
                .orElseThrow(() -> new NotFoundException("Policy not found: " + request.policyNumber()));

        if (!policy.getHolderPartyId().equals(actor.userId())) {
            throw new BusinessRuleViolationException("NOT_POLICYHOLDER",
                    "The submitting claimant is not the policyholder on this policy.");
        }

        LocalDate today = LocalDate.now(clock);
        if (!SubmissionRules.isPolicyActive(policy, today)) {
            throw new BusinessRuleViolationException("POLICY_NOT_ACTIVE",
                    "Policy " + policy.getPolicyNumber() + " is not active today.");
        }
        if (!SubmissionRules.isIncidentWithinPolicyPeriod(request.incidentDate(), policy)) {
            throw new BusinessRuleViolationException("INCIDENT_OUTSIDE_POLICY_PERIOD",
                    "Incident date falls outside the policy period.");
        }

        Instant reportedAt = clock.instant();
        if (!SubmissionRules.isReportedOnOrAfterIncident(request.incidentDate(), reportedAt)) {
            throw new BusinessRuleViolationException("INCIDENT_IN_FUTURE",
                    "Incident date cannot be in the future.");
        }

        Team team = teamRepository.findByMarket(policy.getMarket())
                .orElseThrow(() -> new IllegalStateException("No team configured for market " + policy.getMarket()));

        String claimNumber = claimNumberGenerator.generate(policy.getMarket(), policy.getProductType());
        Instant slaDueAt = BusinessDays.plusBusinessDays(reportedAt, SLA_BUSINESS_DAYS);

        Claim claim = new Claim(claimNumber, policy.getId(), actor.userId(), policy.getMarket(), policy.getProductType(),
                policy.getSumInsured(), policy.getExcess(), policy.getCurrency(), ClaimStatus.SUBMITTED,
                request.incidentDate(), reportedAt, request.lossDescription(), request.lossLocation(),
                team.getId(), slaDueAt);
        claim = claimRepository.save(claim);

        statusHistoryRepository.save(new ClaimStatusHistory(claim.getId(), null, ClaimStatus.SUBMITTED,
                actor.userId(), null, reportedAt));

        eventRecorder.record(claim, new ClaimEvent.ClaimSubmitted(claim.getClaimNumber(), policy.getPolicyNumber(),
                claim.getProductType().name(), ClaimEvent.money(claim.getSumInsured()), claim.getCurrency()));

        return new ClaimSubmissionResponse(claim.getId(), claim.getClaimNumber(), claim.getStatus());
    }
}
