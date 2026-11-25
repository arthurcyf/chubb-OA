package com.chubb.claims.claim.event;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/**
 * Payloads for every claim event, one record per event type. They live in the claim module
 * (not outbox) so the outbox stays generic. Amounts are serialized as plain 2dp strings plus
 * a currency, never JSON numbers, so no consumer ever parses money through a binary float.
 * The event type name is the record's simple name, so the two can't drift apart.
 */
public sealed interface ClaimEvent {

    @JsonIgnore
    default String eventType() {
        return getClass().getSimpleName();
    }

    static String money(BigDecimal amount) {
        return amount == null ? null : amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    record ClaimSubmitted(String claimNumber, String policyNumber, String productType, String sumInsured,
                          String currency) implements ClaimEvent {
    }

    record ClaimAssigned(UUID assignedHandlerId) implements ClaimEvent {
    }

    record InformationRequested(UUID informationRequestId, String question, Instant dueAt) implements ClaimEvent {
    }

    record InformationProvided(UUID informationRequestId) implements ClaimEvent {
    }

    /** amount is the resulting reserve value after this change, not a delta. */
    record ReserveChanged(String reserveType, String amount, String currency) implements ClaimEvent {
    }

    record ClaimApproved(String indemnityReserve, String currency) implements ClaimEvent {
    }

    record ClaimRejected(String reasonCode) implements ClaimEvent {
    }

    record ClaimSettled(String paidAmount, String currency, String remainingReserve) implements ClaimEvent {
    }

    record ClaimWithdrawn(String fromStatus) implements ClaimEvent {
    }
}
