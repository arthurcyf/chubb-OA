package com.chubb.claims.common.error;

/**
 * Missing/invalid X-User-Id or X-Role stub-auth headers. Not one of the 404/409/422
 * triad the brief calls out, but 401 is the honest status for "we don't know who you
 * are" and the stub filter is where that would surface.
 */
public class UnauthorizedException extends RuntimeException {

    public UnauthorizedException(String message) {
        super(message);
    }
}
