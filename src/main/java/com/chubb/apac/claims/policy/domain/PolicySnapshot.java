package com.chubb.apac.claims.policy.domain;

import com.chubb.apac.claims.common.LineOfBusiness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Read-only copy of a policy and its coverages: what the rest of the app works with, and what
 * the policy cache stores in Redis as JSON. A plain record rather than the JPA entity, so a cached
 * copy never drags a Hibernate session or lazy collection along.
 *
 * The coverage rules live here; {@link Policy#checkCoverage} delegates to this, so there is one copy.
 */
public record PolicySnapshot(UUID id, String policyNumber, String holderId, String market,
                             LineOfBusiness lineOfBusiness, PolicyStatus status, LocalDate effectiveFrom,
                             LocalDate effectiveTo, String currency, List<Coverage> coverages) {

    public record Coverage(Peril peril, BigDecimal limit, BigDecimal excess) {
    }

    public PolicySnapshot {
        coverages = List.copyOf(coverages);
    }

    public static PolicySnapshot of(Policy policy) {
        return new PolicySnapshot(policy.getId(), policy.getPolicyNumber(), policy.getHolderId(), policy.getMarket(),
                policy.getLineOfBusiness(), policy.getStatus(), policy.getEffectiveFrom(), policy.getEffectiveTo(),
                policy.getCurrency(), policy.getCoverages().stream()
                .map(c -> new Coverage(c.getPeril(), c.getLimit(), c.getExcess())).toList());
    }

    /**
     * Is this incident covered? Collects every issue rather than stopping at the first,
     * so the handler sees the full picture.
     */
    public CoverageCheck checkCoverage(Peril peril, LocalDate incidentDate) {
        List<CoverageIssue> issues = new ArrayList<>();
        if (status == PolicyStatus.CANCELLED) {
            issues.add(CoverageIssue.POLICY_CANCELLED);
        }
        if (incidentDate.isBefore(effectiveFrom) || incidentDate.isAfter(effectiveTo)) {
            issues.add(CoverageIssue.OUTSIDE_POLICY_PERIOD);
        }
        Optional<Coverage> coverage = coverageFor(peril);
        if (coverage.isEmpty()) {
            issues.add(CoverageIssue.PERIL_NOT_COVERED);
        }
        return new CoverageCheck(issues,
                coverage.map(Coverage::limit).orElse(null),
                coverage.map(Coverage::excess).orElse(null));
    }

    public Optional<Coverage> coverageFor(Peril peril) {
        return coverages.stream().filter(c -> c.peril() == peril).findFirst();
    }
}
