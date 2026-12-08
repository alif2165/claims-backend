package com.chubb.apac.claims.policy.domain;

/**
 * ACTIVE: in force. LAPSED: period ended without renewal; incidents inside the period are
 * still covered. CANCELLED: treated as void, so nothing is covered (ASSUMPTION: we don't
 * model a cancellation date).
 */
public enum PolicyStatus {
    ACTIVE,
    LAPSED,
    CANCELLED
}
