package com.chubb.claims.common.error;

/**
 * The actor is known (stub auth succeeded) but their role/ownership doesn't permit this
 * action - e.g. a HANDLER calling a MANAGER-only endpoint, or a claimant viewing someone
 * else's claim.
 */
public class ForbiddenException extends RuntimeException {

    public ForbiddenException(String message) {
        super(message);
    }
}
