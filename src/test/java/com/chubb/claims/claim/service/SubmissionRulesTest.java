package com.chubb.claims.claim.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.chubb.claims.claim.entity.Policy;
import com.chubb.claims.common.domain.Market;
import com.chubb.claims.common.domain.ProductType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SubmissionRulesTest {

    private final Policy policy = new Policy("SG-POL-0001", UUID.randomUUID(), Market.SG, ProductType.MOTOR,
            new BigDecimal("50000.00"), new BigDecimal("500.00"), "SGD",
            LocalDate.of(2025, 1, 1), LocalDate.of(2026, 12, 31));

    @Test
    void policyIsActiveOnStartDate() {
        assertThat(SubmissionRules.isPolicyActive(policy, LocalDate.of(2025, 1, 1))).isTrue();
    }

    @Test
    void policyIsActiveOnEndDate() {
        assertThat(SubmissionRules.isPolicyActive(policy, LocalDate.of(2026, 12, 31))).isTrue();
    }

    @Test
    void policyIsNotActiveBeforeStart() {
        assertThat(SubmissionRules.isPolicyActive(policy, LocalDate.of(2024, 12, 31))).isFalse();
    }

    @Test
    void policyIsNotActiveAfterEnd() {
        assertThat(SubmissionRules.isPolicyActive(policy, LocalDate.of(2027, 1, 1))).isFalse();
    }

    @Test
    void incidentWithinPolicyPeriodIsAccepted() {
        assertThat(SubmissionRules.isIncidentWithinPolicyPeriod(LocalDate.of(2026, 6, 15), policy)).isTrue();
    }

    @Test
    void incidentBeforePolicyStartIsRejected() {
        assertThat(SubmissionRules.isIncidentWithinPolicyPeriod(LocalDate.of(2024, 1, 1), policy)).isFalse();
    }

    @Test
    void incidentAfterPolicyEndIsRejected() {
        assertThat(SubmissionRules.isIncidentWithinPolicyPeriod(LocalDate.of(2027, 1, 1), policy)).isFalse();
    }

    @Test
    void reportedOnSameDayAsIncidentIsAccepted() {
        Instant reportedAt = LocalDate.of(2026, 11, 20).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        assertThat(SubmissionRules.isReportedOnOrAfterIncident(LocalDate.of(2026, 11, 20), reportedAt)).isTrue();
    }

    @Test
    void reportedBeforeIncidentIsRejected() {
        Instant reportedAt = LocalDate.of(2026, 11, 19).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        assertThat(SubmissionRules.isReportedOnOrAfterIncident(LocalDate.of(2026, 11, 20), reportedAt)).isFalse();
    }
}
