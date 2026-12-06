package com.chubb.apac.claims.common.error;

/** Actor headers are missing or invalid (401). */
public class UnauthenticatedException extends RuntimeException {

    public UnauthenticatedException(String message) {
        super(message);
    }
}
