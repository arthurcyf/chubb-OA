package com.chubb.claims.claim.web;

import com.chubb.claims.claim.dto.ClaimSummaryResponse;
import com.chubb.claims.claim.dto.PageResponse;
import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.service.WorkQueueService;
import com.chubb.claims.common.domain.Market;
import com.chubb.claims.common.domain.ProductType;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class WorkQueueController {

    private final WorkQueueService workQueueService;

    public WorkQueueController(WorkQueueService workQueueService) {
        this.workQueueService = workQueueService;
    }

    @GetMapping("/api/work-queue")
    public PageResponse<ClaimSummaryResponse> workQueue(
            @RequestParam(required = false) ClaimStatus status,
            @RequestParam(required = false) Market market,
            @RequestParam(required = false) ProductType productType,
            @RequestParam(required = false) String assigned,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Page<Claim> result = workQueueService.search(status, market, productType, assigned, page, size);
        return PageResponse.of(result.map(ClaimViewMapper::toSummary));
    }
}
