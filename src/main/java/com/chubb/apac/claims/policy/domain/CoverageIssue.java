package com.chubb.apac.claims.policy.domain;

/** Why a claim is not covered. Codes double as rejection reason codes. */
public enum CoverageIssue {
    POLICY_CANCELLED,
    OUTSIDE_POLICY_PERIOD,
    PERIL_NOT_COVERED
}
