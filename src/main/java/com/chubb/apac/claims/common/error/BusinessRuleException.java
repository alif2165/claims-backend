package com.chubb.apac.claims.common.error;

/** Request is well-formed but breaks a business rule (422). */
public class BusinessRuleException extends RuntimeException {

    public BusinessRuleException(String message) {
        super(message);
    }
}
