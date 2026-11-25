package com.chubb.claims.claim.web;

import com.chubb.claims.claim.dto.ClaimDetailResponse;
import com.chubb.claims.claim.dto.ClaimSummaryResponse;
import com.chubb.claims.claim.dto.InformationRequestView;
import com.chubb.claims.claim.dto.NoteView;
import com.chubb.claims.claim.dto.ReserveView;
import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.entity.ClaimNote;
import com.chubb.claims.claim.entity.InformationRequest;
import com.chubb.claims.claim.entity.ReserveEntry;
import com.chubb.claims.common.auth.Role;
import java.util.List;

/**
 * Pure mapping, no repository/Spring dependencies - easy to unit test that a CLAIMANT
 * viewer never sees reserve amounts or internal=true notes, regardless of what's passed in.
 */
public final class ClaimViewMapper {

    private ClaimViewMapper() {
    }

    public static ClaimSummaryResponse toSummary(Claim claim) {
        return new ClaimSummaryResponse(claim.getId(), claim.getClaimNumber(), claim.getStatus(),
                claim.getMarket(), claim.getProductType(), claim.getIncidentDate(), claim.getReportedAt(),
                claim.getSlaDueAt());
    }

    public static ClaimDetailResponse toDetail(Claim claim, List<ReserveEntry> currentReserves,
                                                List<ClaimNote> notes, Role viewerRole) {
        boolean isClaimant = viewerRole == Role.CLAIMANT;

        List<ReserveView> reserveViews = isClaimant ? null : currentReserves.stream()
                .map(r -> new ReserveView(r.getReserveType(), r.getAmount(), r.getCurrency(), r.getSetAt()))
                .toList();

        List<NoteView> noteViews = notes.stream()
                .filter(n -> !isClaimant || !n.isInternal())
                .map(n -> new NoteView(n.getAuthorId(), n.getBody(), n.isInternal(), n.getCreatedAt()))
                .toList();

        return new ClaimDetailResponse(claim.getId(), claim.getClaimNumber(), claim.getPolicyId(),
                claim.getMarket(), claim.getProductType(), claim.getSumInsured(), claim.getExcess(),
                claim.getCurrency(), claim.getStatus(), claim.getIncidentDate(), claim.getReportedAt(),
                claim.getLossDescription(), claim.getLossLocation(), claim.getAssignedHandlerId(),
                claim.getTeamId(), claim.getPriority(), claim.getSlaDueAt(), claim.getVersion(),
                reserveViews, noteViews);
    }

    public static InformationRequestView toInformationRequestView(InformationRequest request) {
        return new InformationRequestView(request.getId(), request.getQuestion(), request.getDueAt(),
                request.getStatus(), request.getResponseText(), request.getRespondedAt(), request.getCreatedAt());
    }
}
