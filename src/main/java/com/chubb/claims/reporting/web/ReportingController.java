package com.chubb.claims.reporting.web;

import com.chubb.claims.common.domain.Market;
import com.chubb.claims.common.domain.ProductType;
import com.chubb.claims.reporting.dto.ExposureReportRow;
import com.chubb.claims.reporting.dto.PerformanceReportRow;
import com.chubb.claims.reporting.dto.WorkloadReportRow;
import com.chubb.claims.reporting.service.ReportingService;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reports")
public class ReportingController {

    private final ReportingService reportingService;

    public ReportingController(ReportingService reportingService) {
        this.reportingService = reportingService;
    }

    @GetMapping("/exposure")
    public List<ExposureReportRow> exposure(@RequestParam(required = false) Market market,
                                            @RequestParam(required = false) ProductType productType) {
        return reportingService.exposure(market, productType);
    }

    @GetMapping("/workload")
    public List<WorkloadReportRow> workload(@RequestParam(required = false) UUID teamId) {
        return reportingService.workload(teamId);
    }

    @GetMapping("/performance")
    public PerformanceReportRow performance(
            @RequestParam(required = false) UUID teamId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reportingService.performance(teamId, from, to);
    }
}
