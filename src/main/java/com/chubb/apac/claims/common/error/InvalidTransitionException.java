package com.chubb.apac.claims.common.error;

/** The claim's current status does not allow this action (409). */
public class InvalidTransitionException extends RuntimeException {

    public InvalidTransitionException(String message) {
        super(message);
    }
}
