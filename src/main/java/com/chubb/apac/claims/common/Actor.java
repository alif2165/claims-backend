package com.chubb.apac.claims.common;

import com.chubb.apac.claims.common.error.ForbiddenException;

/**
 * Who is making the request. Stubbed from X-Actor-Id / X-Actor-Role headers
 * because authentication is out of scope; role checks are still enforced.
 */
public record Actor(String id, Role role) {

    public Actor requireRole(Role required) {
        if (role != required) {
            throw new ForbiddenException("This action requires role " + required + " but caller is " + role);
        }
        return this;
    }

    public boolean isStaff() {
        return role == Role.HANDLER || role == Role.MANAGER;
    }
}
