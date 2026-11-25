package com.chubb.claims.claim.web;

import com.chubb.claims.claim.dto.AssignClaimRequest;
import com.chubb.claims.claim.dto.ClaimDetailResponse;
import com.chubb.claims.claim.dto.ClaimSubmissionResponse;
import com.chubb.claims.claim.dto.ClaimSummaryResponse;
import com.chubb.claims.claim.dto.SubmitClaimRequest;
import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.service.ClaimAssignmentService;
import com.chubb.claims.claim.service.ClaimQueryService;
import com.chubb.claims.claim.service.ClaimQueryService.ClaimWithDetails;
import com.chubb.claims.claim.service.ClaimSubmissionService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/claims")
public class ClaimController {

    private final ClaimSubmissionService claimSubmissionService;
    private final ClaimQueryService claimQueryService;
    private final ClaimAssignmentService claimAssignmentService;

    public ClaimController(ClaimSubmissionService claimSubmissionService, ClaimQueryService claimQueryService,
                            ClaimAssignmentService claimAssignmentService) {
        this.claimSubmissionService = claimSubmissionService;
        this.claimQueryService = claimQueryService;
        this.claimAssignmentService = claimAssignmentService;
    }

    @PostMapping
    public ResponseEntity<ClaimSubmissionResponse> submit(@Valid @RequestBody SubmitClaimRequest request) {
        Claim claim = claimSubmissionService.submit(request);
        ClaimSubmissionResponse body = new ClaimSubmissionResponse(claim.getId(), claim.getClaimNumber(), claim.getStatus());
        return ResponseEntity.created(URI.create("/api/claims/" + claim.getId())).body(body);
    }

    @GetMapping
    public List<ClaimSummaryResponse> listMine(@RequestParam(defaultValue = "true") boolean mine) {
        // mine=true is the only supported mode - there is no endpoint for listing
        // another claimant's claims, so the result is always scoped to the caller.
        return claimQueryService.getMyClaims().stream().map(ClaimViewMapper::toSummary).toList();
    }

    @GetMapping("/{id}")
    public ClaimDetailResponse getById(@PathVariable UUID id) {
        ClaimWithDetails details = claimQueryService.getClaimDetail(id);
        return ClaimViewMapper.toDetail(details.claim(), details.reserves(), details.notes(), details.viewerRole());
    }

    @PostMapping("/{id}/assign")
    public ClaimDetailResponse assign(@PathVariable UUID id, @Valid @RequestBody AssignClaimRequest request) {
        claimAssignmentService.assign(id, request.version());
        ClaimWithDetails details = claimQueryService.getClaimDetail(id);
        return ClaimViewMapper.toDetail(details.claim(), details.reserves(), details.notes(), details.viewerRole());
    }
}
