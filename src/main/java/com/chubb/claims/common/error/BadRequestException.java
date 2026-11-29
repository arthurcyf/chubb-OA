package com.chubb.claims.common.error;

import lombok.Getter;

/**
 * 400s for malformed input that bean validation can't express, such as a bad request header.
 * Carries a machine-readable code like the other domain exceptions.
 */
@Getter
public class BadRequestException extends RuntimeException {

    private final String code;

    public BadRequestException(String code, String message) {
        super(message);
        this.code = code;
    }
}
