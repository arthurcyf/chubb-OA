package com.chubb.claims.reporting.dto;

import java.math.BigDecimal;

/** One row per currency - amounts are never summed across currencies (no FX conversion). */
public record ExposureReportRow(
        String currency,
        long openCount,
        BigDecimal openReserve,
        BigDecimal paid,
        BigDecimal outstanding
) {
}
