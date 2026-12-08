package com.chubb.apac.claims.claims.domain;

import com.chubb.apac.claims.policy.domain.CoverageIssue;

/**
 * Why a handler declined a claim. The first three must match the coverage check
 * recorded at report time. OTHER needs a note from the handler; the rest have standard wording.
 */
public enum RejectionReason {
    POLICY_CANCELLED("The policy was cancelled", CoverageIssue.POLICY_CANCELLED),
    OUTSIDE_POLICY_PERIOD("The incident happened outside the policy period", CoverageIssue.OUTSIDE_POLICY_PERIOD),
    PERIL_NOT_COVERED("The policy does not cover this type of loss", CoverageIssue.PERIL_NOT_COVERED),
    BELOW_EXCESS("The loss does not exceed the policy excess", null),
    OTHER(null, null);

    private final String description;
    private final CoverageIssue coverageIssue;

    RejectionReason(String description, CoverageIssue coverageIssue) {
        this.description = description;
        this.coverageIssue = coverageIssue;
    }

    public String description() { return description; }
    public CoverageIssue coverageIssue() { return coverageIssue; }
    public boolean needsNote() { return this == OTHER; }
}
