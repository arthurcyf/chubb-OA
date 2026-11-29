package com.chubb.claims.claim.web;

import com.chubb.claims.claim.dto.ApproveClaimRequest;
import com.chubb.claims.claim.dto.AssignClaimRequest;
import com.chubb.claims.claim.dto.ClaimDetailResponse;
import com.chubb.claims.claim.dto.ClaimSubmissionResponse;
import com.chubb.claims.claim.dto.ClaimSummaryResponse;
import com.chubb.claims.claim.dto.InformationRequestView;
import com.chubb.claims.claim.dto.RejectClaimRequest;
import com.chubb.claims.claim.dto.RequestInfoRequest;
import com.chubb.claims.claim.dto.RespondToInformationRequestRequest;
import com.chubb.claims.claim.dto.SetReserveRequest;
import com.chubb.claims.claim.dto.SettleClaimRequest;
import com.chubb.claims.claim.dto.SubmitClaimRequest;
import com.chubb.claims.claim.dto.WithdrawClaimRequest;
import com.chubb.claims.claim.service.ClaimAssignmentService;
import com.chubb.claims.claim.service.ClaimQueryService;
import com.chubb.claims.claim.service.ClaimQueryService.ClaimWithDetails;
import com.chubb.claims.claim.service.ClaimSubmissionService;
import com.chubb.claims.claim.service.ClaimSubmissionService.SubmissionResult;
import com.chubb.claims.claim.service.ClaimTransitionService;
import com.chubb.claims.claim.service.ReserveService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/claims")
public class ClaimController {

    private final ClaimSubmissionService claimSubmissionService;
    private final ClaimQueryService claimQueryService;
    private final ClaimAssignmentService claimAssignmentService;
    private final ClaimTransitionService claimTransitionService;
    private final ReserveService reserveService;

    public ClaimController(ClaimSubmissionService claimSubmissionService, ClaimQueryService claimQueryService,
                            ClaimAssignmentService claimAssignmentService, ClaimTransitionService claimTransitionService,
                            ReserveService reserveService) {
        this.claimSubmissionService = claimSubmissionService;
        this.claimQueryService = claimQueryService;
        this.claimAssignmentService = claimAssignmentService;
        this.claimTransitionService = claimTransitionService;
        this.reserveService = reserveService;
    }

    /**
     * An optional Idempotency-Key header makes retries safe: resending the same request with
     * the same key returns the original 201 (marked Idempotent-Replayed: true) instead of
     * creating a duplicate claim.
     */
    @PostMapping
    public ResponseEntity<ClaimSubmissionResponse> submit(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody SubmitClaimRequest request) {
        SubmissionResult result = claimSubmissionService.submit(request, idempotencyKey);
        ClaimSubmissionResponse body = result.response();
        ResponseEntity.BodyBuilder created = ResponseEntity.created(URI.create("/api/claims/" + body.id()));
        if (result.replayed()) {
            created.header("Idempotent-Replayed", "true");
        }
        return created.body(body);
    }

    @GetMapping
    public List<ClaimSummaryResponse> listMine(@RequestParam(defaultValue = "true") boolean mine) {
        // mine=true is the only supported mode - there is no endpoint for listing
        // another claimant's claims, so the result is always scoped to the caller.
        return claimQueryService.getMyClaims().stream().map(ClaimViewMapper::toSummary).toList();
    }

    @GetMapping("/{id}")
    public ClaimDetailResponse getById(@PathVariable UUID id) {
        return detailResponse(id);
    }

    @PostMapping("/{id}/assign")
    public ClaimDetailResponse assign(@PathVariable UUID id, @Valid @RequestBody AssignClaimRequest request) {
        claimAssignmentService.assign(id, request.version());
        return detailResponse(id);
    }

    @PostMapping("/{id}/request-info")
    public ClaimDetailResponse requestInfo(@PathVariable UUID id, @Valid @RequestBody RequestInfoRequest request) {
        claimTransitionService.requestInfo(id, request);
        return detailResponse(id);
    }

    @GetMapping("/{id}/information-requests")
    public List<InformationRequestView> getInformationRequests(@PathVariable UUID id) {
        return claimQueryService.getInformationRequests(id).stream()
                .map(ClaimViewMapper::toInformationRequestView)
                .toList();
    }

    @PostMapping("/{id}/information-requests/{reqId}/response")
    public ClaimDetailResponse respondToInformationRequest(@PathVariable UUID id, @PathVariable UUID reqId,
                                                             @Valid @RequestBody RespondToInformationRequestRequest request) {
        claimTransitionService.respondToInformationRequest(id, reqId, request.responseText());
        return detailResponse(id);
    }

    @PutMapping("/{id}/reserves")
    public ClaimDetailResponse setReserve(@PathVariable UUID id, @Valid @RequestBody SetReserveRequest request) {
        reserveService.setReserve(id, request);
        return detailResponse(id);
    }

    @PostMapping("/{id}/approve")
    public ClaimDetailResponse approve(@PathVariable UUID id, @Valid @RequestBody ApproveClaimRequest request) {
        claimTransitionService.approve(id, request);
        return detailResponse(id);
    }

    @PostMapping("/{id}/reject")
    public ClaimDetailResponse reject(@PathVariable UUID id, @Valid @RequestBody RejectClaimRequest request) {
        claimTransitionService.reject(id, request);
        return detailResponse(id);
    }

    @PostMapping("/{id}/settle")
    public ClaimDetailResponse settle(@PathVariable UUID id, @Valid @RequestBody SettleClaimRequest request) {
        claimTransitionService.settle(id, request);
        return detailResponse(id);
    }

    @PostMapping("/{id}/withdraw")
    public ClaimDetailResponse withdraw(@PathVariable UUID id, @Valid @RequestBody WithdrawClaimRequest request) {
        claimTransitionService.withdraw(id, request);
        return detailResponse(id);
    }

    private ClaimDetailResponse detailResponse(UUID id) {
        ClaimWithDetails details = claimQueryService.getClaimDetail(id);
        return ClaimViewMapper.toDetail(details.claim(), details.reserves(), details.notes(), details.viewerRole());
    }
}
