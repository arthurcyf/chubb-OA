package com.chubb.claims.claim.statemachine;

import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.common.error.BusinessRuleViolationException;
import com.chubb.claims.common.error.ForbiddenException;
import java.math.BigDecimal;
import java.util.Map;

/**
 * Pure Java - no Spring dependencies - so every transition and guard is unit-testable in
 * isolation. The transition table is the single source of truth for which (status, action)
 * pairs are legal; guards layer extra business rules onto the actions that need them.
 */
public final class ClaimStateMachine {

    private record TransitionKey(ClaimStatus from, ClaimAction action) {
    }

    private static final Map<TransitionKey, ClaimStatus> TRANSITIONS = Map.ofEntries(
            entry(ClaimStatus.SUBMITTED, ClaimAction.ASSIGN, ClaimStatus.UNDER_ASSESSMENT),
            entry(ClaimStatus.SUBMITTED, ClaimAction.WITHDRAW, ClaimStatus.WITHDRAWN),
            entry(ClaimStatus.UNDER_ASSESSMENT, ClaimAction.REQUEST_INFO, ClaimStatus.AWAITING_INFO),
            entry(ClaimStatus.UNDER_ASSESSMENT, ClaimAction.APPROVE, ClaimStatus.APPROVED),
            entry(ClaimStatus.UNDER_ASSESSMENT, ClaimAction.REJECT, ClaimStatus.REJECTED),
            entry(ClaimStatus.UNDER_ASSESSMENT, ClaimAction.WITHDRAW, ClaimStatus.WITHDRAWN),
            entry(ClaimStatus.AWAITING_INFO, ClaimAction.PROVIDE_INFO, ClaimStatus.UNDER_ASSESSMENT),
            entry(ClaimStatus.AWAITING_INFO, ClaimAction.WITHDRAW, ClaimStatus.WITHDRAWN),
            entry(ClaimStatus.APPROVED, ClaimAction.SETTLE, ClaimStatus.SETTLED)
    );

    private ClaimStateMachine() {
    }

    public static boolean canTransition(ClaimStatus from, ClaimAction action) {
        return TRANSITIONS.containsKey(new TransitionKey(from, action));
    }

    /**
     * @throws BusinessRuleViolationException (code INVALID_TRANSITION) if (from, action)
     *     isn't in the table, or if an action-specific guard fails.
     * @throws ForbiddenException if WITHDRAW is attempted by a non-claimant actor.
     */
    public static ClaimStatus transition(ClaimStatus from, ClaimAction action, TransitionGuardContext context) {
        ClaimStatus to = TRANSITIONS.get(new TransitionKey(from, action));
        if (to == null) {
            throw new BusinessRuleViolationException("INVALID_TRANSITION",
                    "Cannot " + action + " a claim in status " + from + ".");
        }
        applyGuards(action, context);
        return to;
    }

    private static void applyGuards(ClaimAction action, TransitionGuardContext context) {
        switch (action) {
            case APPROVE -> applyApproveGuards(context);
            case REJECT -> applyRejectGuards(context);
            case WITHDRAW -> applyWithdrawGuards(context);
            default -> {
                // ASSIGN, REQUEST_INFO, PROVIDE_INFO, SETTLE have no guard beyond the table.
            }
        }
    }

    private static void applyApproveGuards(TransitionGuardContext context) {
        if (context.reserveAmount() == null || context.reserveAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessRuleViolationException("RESERVE_REQUIRED",
                    "A positive indemnity reserve is required before a claim can be approved.");
        }
        if (context.reserveAmount().compareTo(context.reserveCap()) > 0) {
            throw new BusinessRuleViolationException("RESERVE_EXCEEDS_CAP",
                    "Reserve amount exceeds sum insured less excess.");
        }
        if (context.reserveAmount().compareTo(context.authorityLimit()) > 0 && !context.actingAsManager()) {
            throw new BusinessRuleViolationException("AUTHORITY_LIMIT_EXCEEDED",
                    "Reserve amount exceeds the handler's authority limit; a manager must approve.");
        }
    }

    private static void applyRejectGuards(TransitionGuardContext context) {
        if (context.reasonCode() == null || context.reasonCode().isBlank()) {
            throw new BusinessRuleViolationException("REASON_REQUIRED", "A reason code is required to reject a claim.");
        }
    }

    private static void applyWithdrawGuards(TransitionGuardContext context) {
        if (!context.actorIsClaimant()) {
            throw new ForbiddenException("Only the claimant can withdraw a claim.");
        }
    }

    private static Map.Entry<TransitionKey, ClaimStatus> entry(ClaimStatus from, ClaimAction action, ClaimStatus to) {
        return Map.entry(new TransitionKey(from, action), to);
    }
}
