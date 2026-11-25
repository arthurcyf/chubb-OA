package com.chubb.claims.reporting.dto;

import java.util.Map;
import java.util.UUID;

/**
 * openByStatus is keyed by the status name as a plain String, not the claim module's
 * ClaimStatus enum, so reporting has no compile-time dependency on claim internals.
 */
public record WorkloadReportRow(
        UUID handlerId,
        String handlerName,
        Map<String, Long> openByStatus,
        long slaBreaches
) {
}
