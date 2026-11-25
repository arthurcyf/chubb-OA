package com.chubb.claims.claim.service;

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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClaimSubmissionService {

    private static final int SLA_BUSINESS_DAYS = 10;

    private final PolicyRepository policyRepository;
    private final ClaimRepository claimRepository;
    private final TeamRepository teamRepository;
    private final ClaimStatusHistoryRepository statusHistoryRepository;
    private final ClaimNumberGenerator claimNumberGenerator;
    private final ClaimEventRecorder eventRecorder;
    private final Clock clock;

    public ClaimSubmissionService(PolicyRepository policyRepository, ClaimRepository claimRepository,
                                   TeamRepository teamRepository, ClaimStatusHistoryRepository statusHistoryRepository,
                                   ClaimNumberGenerator claimNumberGenerator, ClaimEventRecorder eventRecorder,
                                   Clock clock) {
        this.policyRepository = policyRepository;
        this.claimRepository = claimRepository;
        this.teamRepository = teamRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.claimNumberGenerator = claimNumberGenerator;
        this.eventRecorder = eventRecorder;
        this.clock = clock;
    }

    @Transactional
    public Claim submit(SubmitClaimRequest request) {
        Actor actor = ActorContext.current();
        if (actor.role() != Role.CLAIMANT) {
            throw new ForbiddenException("Only claimants can submit claims.");
        }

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

        return claim;
    }
}
