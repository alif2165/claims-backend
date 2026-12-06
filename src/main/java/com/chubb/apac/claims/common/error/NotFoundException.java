package com.chubb.apac.claims.common.error;

/** Resource does not exist (404). */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
