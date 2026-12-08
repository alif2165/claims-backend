package com.chubb.apac.claims.policy;

import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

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
    private static PolicySnapshot motor(String number, PolicyStatus status, String from, String to) {
        return PolicySnapshot.of(new Policy(number, "cust-1", "SG", LineOfBusiness.MOTOR, status,
                LocalDate.parse(from), LocalDate.parse(to), "SGD")
                .cover(Peril.ACCIDENTAL_DAMAGE, new BigDecimal("80000"), new BigDecimal("2000")));
    }

    @Test
    void incidentDatePicksBetweenLapsedAndCurrentPolicy() {
        PolicySnapshot lapsed = motor("SG-MOTOR-0001", PolicyStatus.LAPSED, "2025-06-01", "2026-05-31");
        PolicySnapshot current = motor("SG-MOTOR-0002", PolicyStatus.ACTIVE, "2026-06-01", "2027-05-31");
        List<PolicySnapshot> both = List.of(lapsed, current);

        assertThat(PolicyService.choose(both, Peril.ACCIDENTAL_DAMAGE, LocalDate.parse("2026-05-20")))
                .isSameAs(lapsed);
        assertThat(PolicyService.choose(both, Peril.ACCIDENTAL_DAMAGE, LocalDate.parse("2026-11-30")))
                .isSameAs(current);
    }

    @Test
    void whenNothingCoversTheClosestPolicyIsChosen() {
        PolicySnapshot lapsed = motor("SG-MOTOR-0001", PolicyStatus.LAPSED, "2025-06-01", "2026-05-31");
        PolicySnapshot current = motor("SG-MOTOR-0002", PolicyStatus.ACTIVE, "2026-06-01", "2027-05-31");

        // Before either policy started: both are outside their period, so take the most recent
        assertThat(PolicyService.choose(List.of(lapsed, current), Peril.ACCIDENTAL_DAMAGE,
                LocalDate.parse("2025-01-10"))).isSameAs(current);
        // Peril on neither: fewest issues wins (current is in period)
        assertThat(PolicyService.choose(List.of(lapsed, current), Peril.THEFT, LocalDate.parse("2026-11-30")))
                .isSameAs(current);
    }

    @Test
    void twoPoliciesCoveringTheSameIncidentIsAmbiguous() {
        PolicySnapshot car1 = motor("SG-MOTOR-0002", PolicyStatus.ACTIVE, "2026-06-01", "2027-05-31");
        PolicySnapshot car2 = motor("SG-MOTOR-0003", PolicyStatus.ACTIVE, "2026-01-01", "2026-12-31");

        assertThatThrownBy(() -> PolicyService.choose(List.of(car1, car2), Peril.ACCIDENTAL_DAMAGE,
                LocalDate.parse("2026-11-30")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("SG-MOTOR-0002, SG-MOTOR-0003");
    }
}
