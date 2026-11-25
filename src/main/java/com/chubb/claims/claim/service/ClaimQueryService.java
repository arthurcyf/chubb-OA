package com.chubb.claims.claim.service;

import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.entity.ClaimNote;
import com.chubb.claims.claim.entity.InformationRequest;
import com.chubb.claims.claim.entity.ReserveEntry;
import com.chubb.claims.claim.repository.ClaimNoteRepository;
import com.chubb.claims.claim.repository.ClaimRepository;
import com.chubb.claims.claim.repository.InformationRequestRepository;
import com.chubb.claims.claim.repository.ReserveEntryRepository;
import com.chubb.claims.common.auth.Actor;
import com.chubb.claims.common.auth.ActorContext;
import com.chubb.claims.common.auth.Role;
import com.chubb.claims.common.error.ForbiddenException;
import com.chubb.claims.common.error.NotFoundException;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ClaimQueryService {

    private final ClaimRepository claimRepository;
    private final ReserveEntryRepository reserveEntryRepository;
    private final ClaimNoteRepository claimNoteRepository;
    private final InformationRequestRepository informationRequestRepository;

    public ClaimQueryService(ClaimRepository claimRepository, ReserveEntryRepository reserveEntryRepository,
                              ClaimNoteRepository claimNoteRepository,
                              InformationRequestRepository informationRequestRepository) {
        this.claimRepository = claimRepository;
        this.reserveEntryRepository = reserveEntryRepository;
        this.claimNoteRepository = claimNoteRepository;
        this.informationRequestRepository = informationRequestRepository;
    }

    public List<Claim> getMyClaims() {
        Actor actor = ActorContext.current();
        if (actor.role() != Role.CLAIMANT) {
            throw new ForbiddenException("Only claimants can list their own claims.");
        }
        return claimRepository.findByClaimantIdOrderByCreatedAtDesc(actor.userId());
    }

    public ClaimWithDetails getClaimDetail(UUID claimId) {
        Actor actor = ActorContext.current();
        Claim claim = claimRepository.findById(claimId)
                .orElseThrow(() -> new NotFoundException("Claim not found: " + claimId));

        if (actor.role() == Role.CLAIMANT && !claim.getClaimantId().equals(actor.userId())) {
            // Reported as not-found, not forbidden, so a claimant can't probe for the
            // existence of someone else's claim by id.
            throw new NotFoundException("Claim not found: " + claimId);
        }

        List<ReserveEntry> reserves = reserveEntryRepository.findCurrentReservesByClaimId(claimId);
        List<ClaimNote> notes = claimNoteRepository.findByClaimIdOrderByCreatedAtAsc(claimId);
        return new ClaimWithDetails(claim, reserves, notes, actor.role());
    }

    public List<InformationRequest> getInformationRequests(UUID claimId) {
        Actor actor = ActorContext.current();
        Claim claim = claimRepository.findById(claimId)
                .orElseThrow(() -> new NotFoundException("Claim not found: " + claimId));

        if (actor.role() == Role.CLAIMANT && !claim.getClaimantId().equals(actor.userId())) {
            throw new NotFoundException("Claim not found: " + claimId);
        }

        return informationRequestRepository.findByClaimIdOrderByCreatedAtAsc(claimId);
    }

    public record ClaimWithDetails(Claim claim, List<ReserveEntry> reserves, List<ClaimNote> notes, Role viewerRole) {
    }
}
