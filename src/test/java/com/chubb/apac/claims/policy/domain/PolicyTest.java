package com.chubb.apac.claims.policy.domain;

import com.chubb.apac.claims.common.LineOfBusiness;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PolicyTest {

    private static Policy homePolicy(PolicyStatus status) {
        return new Policy("SG-PROP-0001", "cust-1", "SG", LineOfBusiness.PROPERTY, status,
                LocalDate.parse("2026-07-01"), LocalDate.parse("2027-06-30"), "SGD")
                .cover(Peril.FIRE, new BigDecimal("500000"), new BigDecimal("1000"))
                .cover(Peril.THEFT, new BigDecimal("50000"), new BigDecimal("500"));
    }

    @Test
    void coveredPerilInsideThePeriodIsCoveredWithItsLimitAndExcess() {
        CoverageCheck check = homePolicy(PolicyStatus.ACTIVE).checkCoverage(Peril.FIRE, LocalDate.parse("2026-11-20"));

        assertThat(check.covered()).isTrue();
        assertThat(check.limit()).isEqualByComparingTo("500000");
        assertThat(check.excess()).isEqualByComparingTo("1000");
    }

    @Test
    void perilMissingFromThePolicyIsNotCovered() {
        CoverageCheck check = homePolicy(PolicyStatus.ACTIVE).checkCoverage(Peril.FLOOD, LocalDate.parse("2026-11-20"));

        assertThat(check.covered()).isFalse();
        assertThat(check.issues()).containsExactly(CoverageIssue.PERIL_NOT_COVERED);
        assertThat(check.limit()).isNull();
    }

    @Test
    void lapsedPolicyStillCoversIncidentsInsideItsPeriod() {
        Policy lapsed = homePolicy(PolicyStatus.LAPSED);

        assertThat(lapsed.checkCoverage(Peril.FIRE, LocalDate.parse("2027-01-10")).covered()).isTrue();
        assertThat(lapsed.checkCoverage(Peril.FIRE, LocalDate.parse("2027-08-01")).issues())
                .containsExactly(CoverageIssue.OUTSIDE_POLICY_PERIOD);
    }

    @Test
    void cancelledPolicyCoversNothingAndAllIssuesAreReported() {
        CoverageCheck check = homePolicy(PolicyStatus.CANCELLED).checkCoverage(Peril.FLOOD,
                LocalDate.parse("2026-01-01"));

        assertThat(check.issues()).containsExactly(CoverageIssue.POLICY_CANCELLED,
                CoverageIssue.OUTSIDE_POLICY_PERIOD, CoverageIssue.PERIL_NOT_COVERED);
    }

    @Test
    void perilMustFitTheLineOfBusiness() {
        assertThat(Peril.THEFT.appliesTo(LineOfBusiness.MOTOR)).isTrue();
        assertThat(Peril.FLOOD.appliesTo(LineOfBusiness.MOTOR)).isFalse();
        assertThatThrownBy(() -> homePolicy(PolicyStatus.ACTIVE)
                .cover(Peril.THIRD_PARTY, BigDecimal.TEN, BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
