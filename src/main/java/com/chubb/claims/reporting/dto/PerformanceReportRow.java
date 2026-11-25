package com.chubb.claims.reporting.dto;

import java.time.LocalDate;

/**
 * approvedCount counts claims closed as SETTLED (approved, then paid); rejectedCount counts
 * REJECTED. approveRejectRatio = approvedCount / max(1, rejectedCount). from/to echo the
 * effective (inclusive) date window, which matters when the caller omitted them.
 */
public record PerformanceReportRow(
        LocalDate from,
        LocalDate to,
        long closedCount,
        double avgCycleDays,
        long approvedCount,
        long rejectedCount,
        double approveRejectRatio
) {
}
