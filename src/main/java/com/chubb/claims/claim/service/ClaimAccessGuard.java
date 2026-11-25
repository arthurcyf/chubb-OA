package com.chubb.claims.claim.service;

import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.entity.Handler;
import com.chubb.claims.claim.repository.HandlerRepository;
import com.chubb.claims.common.auth.Actor;
import com.chubb.claims.common.auth.Role;
import com.chubb.claims.common.error.ForbiddenException;
import org.springframework.stereotype.Component;

/**
 * Shared ownership rule for every officer-only action on a claim: a CLAIMANT can never
 * call these, a HANDLER must be the claim's own assigned handler, and a MANAGER can act
 * on any claim regardless of assignment (oversight override). Used by both
 * ClaimTransitionService and ReserveService so this rule has one place to change.
 */
@Component
public class ClaimAccessGuard {

    private final HandlerRepository handlerRepository;

    public ClaimAccessGuard(HandlerRepository handlerRepository) {
        this.handlerRepository = handlerRepository;
    }

    public void assertOfficerOwnsClaim(Claim claim, Actor actor) {
        if (actor.role() == Role.CLAIMANT) {
            throw new ForbiddenException("Only claims officers can act on this claim.");
        }
        if (actor.role() == Role.HANDLER) {
            Handler handler = handlerRepository.findByPartyId(actor.userId())
                    .orElseThrow(() -> new IllegalStateException("No handler record for actor " + actor.userId()));
            if (!handler.getId().equals(claim.getAssignedHandlerId())) {
                throw new ForbiddenException("This claim is not assigned to you.");
            }
        }
    }
}
