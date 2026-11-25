package com.chubb.claims.claim.statemachine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.common.error.BusinessRuleViolationException;
import com.chubb.claims.common.error.ForbiddenException;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ClaimStateMachineTest {

    /** The 9 allowed (from, action) -> to edges, expressed independently of the production table. */
    private static final Map<ClaimStatus, Map<ClaimAction, ClaimStatus>> ALLOWED = new EnumMap<>(ClaimStatus.class);

    static {
        ALLOWED.put(ClaimStatus.SUBMITTED, Map.of(
                ClaimAction.ASSIGN, ClaimStatus.UNDER_ASSESSMENT,
                ClaimAction.WITHDRAW, ClaimStatus.WITHDRAWN));
        ALLOWED.put(ClaimStatus.UNDER_ASSESSMENT, Map.of(
                ClaimAction.REQUEST_INFO, ClaimStatus.AWAITING_INFO,
                ClaimAction.APPROVE, ClaimStatus.APPROVED,
                ClaimAction.REJECT, ClaimStatus.REJECTED,
                ClaimAction.WITHDRAW, ClaimStatus.WITHDRAWN));
        ALLOWED.put(ClaimStatus.AWAITING_INFO, Map.of(
                ClaimAction.PROVIDE_INFO, ClaimStatus.UNDER_ASSESSMENT,
                ClaimAction.WITHDRAW, ClaimStatus.WITHDRAWN));
        ALLOWED.put(ClaimStatus.APPROVED, Map.of(
                ClaimAction.SETTLE, ClaimStatus.SETTLED));
        ALLOWED.put(ClaimStatus.SETTLED, Map.of());
        ALLOWED.put(ClaimStatus.REJECTED, Map.of());
        ALLOWED.put(ClaimStatus.WITHDRAWN, Map.of());
    }

    /** A guard context that satisfies every guard, so the table result is isolated from guard behavior. */
    private static TransitionGuardContext permissiveContext() {
        return new TransitionGuardContext(new BigDecimal("100"), new BigDecimal("1000"),
                new BigDecimal("1000"), false, "ANY_REASON", true);
    }

    static List<Arguments> everyStatusActionPair() {
        List<Arguments> args = new java.util.ArrayList<>();
        for (ClaimStatus status : ClaimStatus.values()) {
            for (ClaimAction action : ClaimAction.values()) {
                args.add(Arguments.of(status, action));
            }
        }
        return args;
    }

    @ParameterizedTest(name = "{0} + {1}")
    @MethodSource("everyStatusActionPair")
    void everyCombinationMatchesTheAllowedSet(ClaimStatus from, ClaimAction action) {
        ClaimStatus expectedTo = ALLOWED.getOrDefault(from, Map.of()).get(action);

        if (expectedTo != null) {
            assertThat(ClaimStateMachine.canTransition(from, action)).isTrue();
            assertThat(ClaimStateMachine.transition(from, action, permissiveContext())).isEqualTo(expectedTo);
        } else {
            assertThat(ClaimStateMachine.canTransition(from, action)).isFalse();
            assertThatThrownBy(() -> ClaimStateMachine.transition(from, action, permissiveContext()))
                    .isInstanceOf(BusinessRuleViolationException.class)
                    .extracting(ex -> ((BusinessRuleViolationException) ex).getCode())
                    .isEqualTo("INVALID_TRANSITION");
        }
    }

    @Test
    void allowedSetHasExactlyNineEdges() {
        long total = ALLOWED.values().stream().mapToLong(Map::size).sum();
        assertThat(total).isEqualTo(9);
    }

    // --- APPROVE guards ---

    @Test
    void approveRejectsZeroReserve() {
        TransitionGuardContext context = TransitionGuardContext.forApprove(BigDecimal.ZERO,
                new BigDecimal("1000"), new BigDecimal("1000"), false);
        assertThatThrownBy(() -> ClaimStateMachine.transition(ClaimStatus.UNDER_ASSESSMENT, ClaimAction.APPROVE, context))
                .isInstanceOf(BusinessRuleViolationException.class)
                .extracting(ex -> ((BusinessRuleViolationException) ex).getCode())
                .isEqualTo("RESERVE_REQUIRED");
    }

    @Test
    void approveRejectsReserveAboveCap() {
        TransitionGuardContext context = TransitionGuardContext.forApprove(new BigDecimal("2000"),
                new BigDecimal("1000"), new BigDecimal("5000"), false);
        assertThatThrownBy(() -> ClaimStateMachine.transition(ClaimStatus.UNDER_ASSESSMENT, ClaimAction.APPROVE, context))
                .isInstanceOf(BusinessRuleViolationException.class)
                .extracting(ex -> ((BusinessRuleViolationException) ex).getCode())
                .isEqualTo("RESERVE_EXCEEDS_CAP");
    }

    @Test
    void approveRejectsOverAuthorityLimitForHandler() {
        TransitionGuardContext context = TransitionGuardContext.forApprove(new BigDecimal("500"),
                new BigDecimal("1000"), new BigDecimal("100"), false);
        assertThatThrownBy(() -> ClaimStateMachine.transition(ClaimStatus.UNDER_ASSESSMENT, ClaimAction.APPROVE, context))
                .isInstanceOf(BusinessRuleViolationException.class)
                .extracting(ex -> ((BusinessRuleViolationException) ex).getCode())
                .isEqualTo("AUTHORITY_LIMIT_EXCEEDED");
    }

    @Test
    void approveAllowsOverAuthorityLimitForManager() {
        TransitionGuardContext context = TransitionGuardContext.forApprove(new BigDecimal("500"),
                new BigDecimal("1000"), new BigDecimal("100"), true);
        assertThat(ClaimStateMachine.transition(ClaimStatus.UNDER_ASSESSMENT, ClaimAction.APPROVE, context))
                .isEqualTo(ClaimStatus.APPROVED);
    }

    @Test
    void approveAllowsWithinAuthorityLimitForHandler() {
        TransitionGuardContext context = TransitionGuardContext.forApprove(new BigDecimal("50"),
                new BigDecimal("1000"), new BigDecimal("100"), false);
        assertThat(ClaimStateMachine.transition(ClaimStatus.UNDER_ASSESSMENT, ClaimAction.APPROVE, context))
                .isEqualTo(ClaimStatus.APPROVED);
    }

    // --- REJECT guards ---

    @Test
    void rejectRequiresAReasonCode() {
        assertThatThrownBy(() -> ClaimStateMachine.transition(ClaimStatus.UNDER_ASSESSMENT, ClaimAction.REJECT,
                TransitionGuardContext.forReject(" ")))
                .isInstanceOf(BusinessRuleViolationException.class)
                .extracting(ex -> ((BusinessRuleViolationException) ex).getCode())
                .isEqualTo("REASON_REQUIRED");
    }

    @Test
    void rejectAllowsANonBlankReasonCode() {
        assertThat(ClaimStateMachine.transition(ClaimStatus.UNDER_ASSESSMENT, ClaimAction.REJECT,
                TransitionGuardContext.forReject("EXCL_WEAR_AND_TEAR")))
                .isEqualTo(ClaimStatus.REJECTED);
    }

    // --- WITHDRAW guards ---

    @Test
    void withdrawRejectsNonClaimantActor() {
        assertThatThrownBy(() -> ClaimStateMachine.transition(ClaimStatus.SUBMITTED, ClaimAction.WITHDRAW,
                TransitionGuardContext.forWithdraw(false)))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void withdrawAllowsClaimantActor() {
        assertThat(ClaimStateMachine.transition(ClaimStatus.SUBMITTED, ClaimAction.WITHDRAW,
                TransitionGuardContext.forWithdraw(true)))
                .isEqualTo(ClaimStatus.WITHDRAWN);
    }
}
