package com.chubb.claims.common.error;

import lombok.Getter;

/**
 * 409s that are not plain JPA optimistic-lock failures - e.g. "already assigned",
 * "another OPEN information request exists". Carries a machine-readable code so API
 * clients can branch on it without parsing the message.
 */
@Getter
public class ConflictException extends RuntimeException {

    private final String code;

    public ConflictException(String code, String message) {
        super(message);
        this.code = code;
    }
}
