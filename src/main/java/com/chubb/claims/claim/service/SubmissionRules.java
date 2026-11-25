package com.chubb.claims.claim.service;

import com.chubb.claims.claim.entity.Policy;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * Pure submission-validation predicates, kept free of repositories/exceptions so they're
 * trivial to unit test in isolation.
 */
public final class SubmissionRules {

    private SubmissionRules() {
    }

    public static boolean isPolicyActive(Policy policy, LocalDate today) {
        return !today.isBefore(policy.getStartDate()) && !today.isAfter(policy.getEndDate());
    }

    public static boolean isIncidentWithinPolicyPeriod(LocalDate incidentDate, Policy policy) {
        return !incidentDate.isBefore(policy.getStartDate()) && !incidentDate.isAfter(policy.getEndDate());
    }

    public static boolean isReportedOnOrAfterIncident(LocalDate incidentDate, Instant reportedAt) {
        LocalDate reportedDate = reportedAt.atZone(ZoneOffset.UTC).toLocalDate();
        return !reportedDate.isBefore(incidentDate);
    }
}
