package com.chubb.apac.claims.claims.domain;

import com.chubb.apac.claims.policy.domain.CoverageCheck;
import com.chubb.apac.claims.policy.domain.CoverageIssue;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

/**
 * Snapshot of the coverage check taken when the claim was reported. The decision uses
 * this snapshot, so later policy changes don't silently change an open claim.
 */
@Embeddable
public class CoverageAssessment {

    @Column(name = "coverage_verdict")
    private String verdict;
    @Column(name = "coverage_issues")
    private String issues;
    @Column(name = "coverage_limit")
    private BigDecimal limit;
    @Column(name = "coverage_excess")
    private BigDecimal excess;

    protected CoverageAssessment() {
    }

    static CoverageAssessment from(CoverageCheck check) {
        CoverageAssessment a = new CoverageAssessment();
        a.verdict = check.covered() ? "COVERED" : "NOT_COVERED";
        a.issues = check.issues().isEmpty() ? null
                : String.join(",", check.issues().stream().map(Enum::name).toList());
        a.limit = check.limit();
        a.excess = check.excess();
        return a;
    }

    public boolean isCovered() {
        return "COVERED".equals(verdict);
    }

    public String getVerdict() { return verdict; }
    public List<CoverageIssue> getIssues() {
        return issues == null ? List.of() : Arrays.stream(issues.split(",")).map(CoverageIssue::valueOf).toList();
    }
    public BigDecimal getLimit() { return limit; }
    public BigDecimal getExcess() { return excess; }
}
