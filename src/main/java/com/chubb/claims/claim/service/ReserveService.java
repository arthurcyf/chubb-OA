package com.chubb.claims.claim.service;

import com.chubb.claims.claim.dto.SetReserveRequest;
import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.entity.ReserveEntry;
import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.enums.ReserveType;
import com.chubb.claims.claim.event.ClaimEvent;
import com.chubb.claims.claim.event.ClaimEventRecorder;
import com.chubb.claims.claim.repository.ClaimRepository;
import com.chubb.claims.claim.repository.ReserveEntryRepository;
import com.chubb.claims.common.auth.Actor;
import com.chubb.claims.common.auth.ActorContext;
import com.chubb.claims.common.error.BusinessRuleViolationException;
import com.chubb.claims.common.error.ConflictException;
import com.chubb.claims.common.error.NotFoundException;
import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reserves are append-only (see reserve_entry) - setting one never updates the claim row
 * itself, so there's no claim version to check here, only that the claim is still in a
 * state where reserving makes sense at all.
 */
@Service
public class ReserveService {

    private static final Set<ClaimStatus> RESERVABLE_STATUSES = Set.of(ClaimStatus.UNDER_ASSESSMENT, ClaimStatus.AWAITING_INFO);

    private final ClaimRepository claimRepository;
    private final ReserveEntryRepository reserveEntryRepository;
    private final ClaimAccessGuard claimAccessGuard;
    private final ClaimEventRecorder eventRecorder;
    private final Clock clock;

    public ReserveService(ClaimRepository claimRepository, ReserveEntryRepository reserveEntryRepository,
                           ClaimAccessGuard claimAccessGuard, ClaimEventRecorder eventRecorder, Clock clock) {
        this.claimRepository = claimRepository;
        this.reserveEntryRepository = reserveEntryRepository;
        this.claimAccessGuard = claimAccessGuard;
        this.eventRecorder = eventRecorder;
        this.clock = clock;
    }

    @Transactional
    public ReserveEntry setReserve(UUID claimId, SetReserveRequest request) {
        Actor actor = ActorContext.current();
        Claim claim = claimRepository.findById(claimId)
                .orElseThrow(() -> new NotFoundException("Claim not found: " + claimId));
        claimAccessGuard.assertOfficerOwnsClaim(claim, actor);

        if (!RESERVABLE_STATUSES.contains(claim.getStatus())) {
            throw new ConflictException("CLAIM_NOT_ACTIVE",
                    "Reserves can only be set while a claim is under assessment or awaiting information.");
        }

        // The cap is the maximum payable indemnity (sum insured less excess); it has no
        // bearing on EXPENSE reserves, which fund adjuster/operational costs instead.
        if (request.reserveType() == ReserveType.INDEMNITY
                && !ReserveRules.isWithinCap(request.amount(), claim.getSumInsured(), claim.getExcess())) {
            throw new BusinessRuleViolationException("RESERVE_EXCEEDS_CAP",
                    "Reserve amount exceeds sum insured less excess.");
        }

        ReserveEntry entry = reserveEntryRepository.save(new ReserveEntry(claimId, request.reserveType(),
                request.amount(), claim.getCurrency(), actor.userId(), request.reason(), clock.instant()));

        eventRecorder.record(claim, new ClaimEvent.ReserveChanged(entry.getReserveType().name(),
                ClaimEvent.money(entry.getAmount()), entry.getCurrency()));

        return entry;
    }
}
