package com.chubb.apac.claims.policy.domain;

import java.math.BigDecimal;
import java.util.List;

/**
 * Result of checking one incident against a policy. limit/excess are null when the
 * peril isn't on the policy at all.
 */
public record CoverageCheck(List<CoverageIssue> issues, BigDecimal limit, BigDecimal excess) {

    public CoverageCheck {
        issues = List.copyOf(issues);
    }

    public boolean covered() {
        return issues.isEmpty();
    }
}
