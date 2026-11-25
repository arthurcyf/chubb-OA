package com.chubb.claims.common.error;

import lombok.Getter;

/**
 * 422s: the request is well-formed but violates a domain rule (reserve cap, authority
 * limit, submission window, disallowed state transition). Carries a machine-readable code.
 */
@Getter
public class BusinessRuleViolationException extends RuntimeException {

    private final String code;

    public BusinessRuleViolationException(String code, String message) {
        super(message);
        this.code = code;
    }
}
