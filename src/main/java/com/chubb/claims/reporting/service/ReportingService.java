package com.chubb.claims.reporting.service;

import com.chubb.claims.common.auth.ActorContext;
import com.chubb.claims.common.auth.Role;
import com.chubb.claims.common.domain.Market;
import com.chubb.claims.common.domain.ProductType;
import com.chubb.claims.common.error.BusinessRuleViolationException;
import com.chubb.claims.common.error.ForbiddenException;
import com.chubb.claims.reporting.dto.ExposureReportRow;
import com.chubb.claims.reporting.dto.PerformanceReportRow;
import com.chubb.claims.reporting.dto.WorkloadReportRow;
import com.chubb.claims.reporting.repository.ReportingRepository;
import com.chubb.claims.reporting.repository.ReportingRepository.HandlerStatusCount;
import com.chubb.claims.reporting.repository.ReportingRepository.PerformanceRow;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Manager-only. Merging/derived figures live here; the SQL stays in ReportingRepository. */
@Service
@Transactional(readOnly = true)
public class ReportingService {

    static final int DEFAULT_PERFORMANCE_WINDOW_DAYS = 30;

    private final ReportingRepository reportingRepository;
    private final Clock clock;

    public ReportingService(ReportingRepository reportingRepository, Clock clock) {
        this.reportingRepository = reportingRepository;
        this.clock = clock;
    }

    /**
     * outstanding == open reserve: settlement zeroes the indemnity reserve (full-and-final),
     * and open claims never have a payment row under this design, so there's nothing paid
     * to subtract from an open claim's current reserve.
     */
    public List<ExposureReportRow> exposure(Market market, ProductType productType) {
        assertManager();
        return reportingRepository.exposure(market == null ? null : market.name(),
                        productType == null ? null : productType.name()).stream()
                .map(r -> new ExposureReportRow(r.currency(), r.openCount(), r.openReserve(), r.paid(), r.openReserve()))
                .toList();
    }

    public List<WorkloadReportRow> workload(UUID teamId) {
        assertManager();
        Map<UUID, Long> breaches = reportingRepository.slaBreachesByHandler(teamId, clock.instant());

        Map<UUID, String> names = new LinkedHashMap<>();
        Map<UUID, Map<String, Long>> byStatus = new LinkedHashMap<>();
        for (HandlerStatusCount row : reportingRepository.openClaimsByHandlerAndStatus(teamId)) {
            names.put(row.handlerId(), row.handlerName());
            Map<String, Long> counts = byStatus.computeIfAbsent(row.handlerId(), id -> new LinkedHashMap<>());
            if (row.status() != null) {
                counts.put(row.status(), row.count());
            }
        }

        List<WorkloadReportRow> result = new ArrayList<>();
        names.forEach((handlerId, name) -> result.add(new WorkloadReportRow(handlerId, name, byStatus.get(handlerId),
                breaches.getOrDefault(handlerId, 0L))));
        return result;
    }

    /** from/to are inclusive calendar dates (UTC); both default to the last 30 days ending today. */
    public PerformanceReportRow performance(UUID teamId, LocalDate from, LocalDate to) {
        assertManager();
        LocalDate effectiveTo = to != null ? to : LocalDate.now(clock);
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(DEFAULT_PERFORMANCE_WINDOW_DAYS);
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new BusinessRuleViolationException("INVALID_DATE_RANGE", "'from' must be on or before 'to'.");
        }

        PerformanceRow row = reportingRepository.performance(teamId,
                effectiveFrom.atStartOfDay(ZoneOffset.UTC).toInstant(),
                effectiveTo.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());

        double avgCycleDays = row.avgCycleDays() == null ? 0.0 : round2(row.avgCycleDays());
        double ratio = round2((double) row.approvedCount() / Math.max(1, row.rejectedCount()));
        return new PerformanceReportRow(effectiveFrom, effectiveTo, row.closedCount(), avgCycleDays,
                row.approvedCount(), row.rejectedCount(), ratio);
    }

    private static void assertManager() {
        if (ActorContext.current().role() != Role.MANAGER) {
            throw new ForbiddenException("Reports are available to managers only.");
        }
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
