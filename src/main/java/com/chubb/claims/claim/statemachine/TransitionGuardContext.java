package com.chubb.claims.claim.statemachine;

import java.math.BigDecimal;

/**
 * Carries only the fields a given action's guard actually needs - most are null/false
 * for actions that have no extra guard beyond the transition table itself.
 */
public record TransitionGuardContext(
        BigDecimal reserveAmount,
        BigDecimal reserveCap,
        BigDecimal authorityLimit,
        boolean actingAsManager,
        String reasonCode,
        boolean actorIsClaimant
) {

    public static TransitionGuardContext none() {
        return new TransitionGuardContext(null, null, null, false, null, false);
    }

    public static TransitionGuardContext forApprove(BigDecimal reserveAmount, BigDecimal reserveCap,
                                                      BigDecimal authorityLimit, boolean actingAsManager) {
        return new TransitionGuardContext(reserveAmount, reserveCap, authorityLimit, actingAsManager, null, false);
    }

    public static TransitionGuardContext forReject(String reasonCode) {
        return new TransitionGuardContext(null, null, null, false, reasonCode, false);
    }

    public static TransitionGuardContext forWithdraw(boolean actorIsClaimant) {
        return new TransitionGuardContext(null, null, null, false, null, actorIsClaimant);
    }
}
