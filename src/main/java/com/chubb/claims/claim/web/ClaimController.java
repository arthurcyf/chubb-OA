package com.chubb.claims.claim.web;

import com.chubb.claims.claim.dto.ClaimSubmissionResponse;
import com.chubb.claims.claim.dto.SubmitClaimRequest;
import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.service.ClaimSubmissionService;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/claims")
public class ClaimController {

    private final ClaimSubmissionService claimSubmissionService;

    public ClaimController(ClaimSubmissionService claimSubmissionService) {
        this.claimSubmissionService = claimSubmissionService;
    }

    @PostMapping
    public ResponseEntity<ClaimSubmissionResponse> submit(@Valid @RequestBody SubmitClaimRequest request) {
        Claim claim = claimSubmissionService.submit(request);
        ClaimSubmissionResponse body = new ClaimSubmissionResponse(claim.getId(), claim.getClaimNumber(), claim.getStatus());
        return ResponseEntity.created(URI.create("/api/claims/" + claim.getId())).body(body);
    }
}
