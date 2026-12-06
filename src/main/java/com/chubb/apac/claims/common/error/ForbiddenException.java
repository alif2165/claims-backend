package com.chubb.apac.claims.common.error;

/** Caller is not allowed to do this (403). */
public class ForbiddenException extends RuntimeException {

    public ForbiddenException(String message) {
        super(message);
    }
}
