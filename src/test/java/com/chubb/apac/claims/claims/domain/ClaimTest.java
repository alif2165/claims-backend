package com.chubb.apac.claims.claims.domain;

import com.chubb.apac.claims.claims.events.ClaimEvent;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimReassigned;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimRejected;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimReported;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimSettled;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimWithdrawn;
import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import com.chubb.apac.claims.common.error.ForbiddenException;
import com.chubb.apac.claims.common.error.InvalidTransitionException;
import com.chubb.apac.claims.policy.domain.CoverageCheck;
import com.chubb.apac.claims.policy.domain.CoverageIssue;
import com.chubb.apac.claims.policy.domain.Peril;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final String CLAIMANT = "claimant-1";
    private static final String HANDLER = "sg-motor-handler-1";
    private static final String TEAM = "SG-MOTOR";

    private static final CoverageCheck COVERED =
            new CoverageCheck(List.of(), new BigDecimal("80000"), new BigDecimal("500"));

    private Claim newClaim() {
        return newClaim(COVERED);
    }

    private Claim newClaim(CoverageCheck coverage) {
        return Claim.report("CLM-SG-2026-000001", CLAIMANT, "SG-MOTOR-0002", UUID.randomUUID(), "SG",
                LineOfBusiness.MOTOR, Peril.ACCIDENTAL_DAMAGE, coverage, LocalDate.parse("2026-11-30"),
                "Rear-ended at traffic light", Map.of("vehicleReg", "SGX1234A"), "SGD", TEAM, NOW);
    }

    private Claim inReview() {
        Claim claim = newClaim();
        claim.assignTo(HANDLER, TEAM, NOW);
        return claim;
    }

    @Test
    void reportingCreatesSubmittedClaimWithHistoryAndEvent() {
        Claim claim = newClaim();

        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.SUBMITTED);
        assertThat(claim.getCurrentReserve()).isEqualByComparingTo("0");
        assertThat(claim.getStatusHistory()).singleElement()
                .satisfies(h -> assertThat(h.getToStatus()).isEqualTo(ClaimStatus.SUBMITTED));
        assertThat(claim.pendingEvents()).singleElement().isInstanceOf(ClaimReported.class);
    }

    @Test
    void incidentDateInTheFutureIsRejected() {
        assertThatThrownBy(() -> Claim.report("CLM-1", CLAIMANT, "POL", UUID.randomUUID(), "SG",
                LineOfBusiness.MOTOR, Peril.THEFT, COVERED, LocalDate.parse("2026-12-02"), "x", Map.of(), "SGD",
                TEAM, NOW))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void handlerFromAnotherTeamCannotPickUp() {
        assertThatThrownBy(() -> newClaim().assignTo("hk-motor-handler-1", "HK-MOTOR", NOW))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void claimCannotBePickedUpTwice() {
        Claim claim = inReview();
        assertThatThrownBy(() -> claim.assignTo("sg-motor-handler-2", TEAM, NOW))
                .isInstanceOf(InvalidTransitionException.class);
    }

    @Test
    void onlyAssignedHandlerCanAct() {
        Claim claim = inReview();
        assertThatThrownBy(() -> claim.settle("sg-motor-handler-2", new BigDecimal("1000"), "ok", NOW))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void informationRoundTripReturnsClaimToReview() {
        Claim claim = inReview();
        InformationRequest request = claim.requestInformation(HANDLER, "Please upload the police report", NOW);
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.AWAITING_INFORMATION);

        claim.provideInformation(CLAIMANT, request.getId(), "Report ref PR-889", NOW);

        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.IN_REVIEW);
        assertThat(claim.getInformationRequests()).singleElement()
                .satisfies(r -> assertThat(r.getResponse()).isEqualTo("Report ref PR-889"));
    }

    @Test
    void onlyOwnerCanAnswerAndOnlyOnce() {
        Claim claim = inReview();
        UUID requestId = claim.requestInformation(HANDLER, "Photos?", NOW).getId();

        assertThatThrownBy(() -> claim.provideInformation("someone-else", requestId, "x", NOW))
                .isInstanceOf(ForbiddenException.class);

        claim.provideInformation(CLAIMANT, requestId, "attached", NOW);
        assertThatThrownBy(() -> claim.provideInformation(CLAIMANT, requestId, "again", NOW))
                .isInstanceOf(InvalidTransitionException.class);
    }

    @Test
    void cannotSettleWhileAwaitingInformation() {
        Claim claim = inReview();
        claim.requestInformation(HANDLER, "Photos?", NOW);
        assertThatThrownBy(() -> claim.settle(HANDLER, new BigDecimal("1000"), "ok", NOW))
                .isInstanceOf(InvalidTransitionException.class);
    }

    @Test
    void settlingPaysLossMinusExcessAndReleasesReserve() {
        Claim claim = inReview();
        claim.setReserve(HANDLER, new BigDecimal("5000"), "Initial estimate", NOW);

        claim.settle(HANDLER, new BigDecimal("4700"), "Repair invoice verified", NOW);

        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.SETTLED);
        assertThat(claim.getAssessedLoss()).isEqualByComparingTo("4700");
        assertThat(claim.getSettledAmount()).isEqualByComparingTo("4200");
        assertThat(claim.getCurrentReserve()).isEqualByComparingTo("0");
        assertThat(claim.getReserveMovements()).hasSize(2);
        assertThat(claim.pendingEvents()).last().isInstanceOfSatisfying(ClaimSettled.class,
                e -> assertThat(e.amount()).isEqualByComparingTo("4200"));
    }

    @Test
    void payoutIsCappedAtTheCoverageLimit() {
        Claim claim = inReview();
        claim.settle(HANDLER, new BigDecimal("120000"), "Total loss", NOW);
        assertThat(claim.getSettledAmount()).isEqualByComparingTo("80000");
    }

    @Test
    void lossWithinTheExcessCannotBeSettled() {
        assertThatThrownBy(() -> inReview().settle(HANDLER, new BigDecimal("500"), "x", NOW))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("BELOW_EXCESS");
    }

    @Test
    void assessedLossMustBePositive() {
        assertThatThrownBy(() -> inReview().settle(HANDLER, BigDecimal.ZERO, "x", NOW))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void uncoveredClaimCannotBeSettledButCanBeRejectedForTheCoverageReason() {
        Claim claim = newClaim(new CoverageCheck(List.of(CoverageIssue.OUTSIDE_POLICY_PERIOD),
                new BigDecimal("80000"), new BigDecimal("500")));
        claim.assignTo(HANDLER, TEAM, NOW);

        assertThatThrownBy(() -> claim.settle(HANDLER, new BigDecimal("4700"), "x", NOW))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not covered");
        assertThatThrownBy(() -> claim.reject(HANDLER, RejectionReason.PERIL_NOT_COVERED, null, NOW))
                .isInstanceOf(BusinessRuleException.class);

        claim.reject(HANDLER, RejectionReason.OUTSIDE_POLICY_PERIOD, null, NOW);
        assertThat(claim.getDecisionCode()).isEqualTo(RejectionReason.OUTSIDE_POLICY_PERIOD);
        assertThat(claim.getDecisionReason()).isEqualTo("The incident happened outside the policy period");
    }

    @Test
    void coveredClaimCannotBeRejectedAsNotCovered() {
        assertThatThrownBy(() -> inReview().reject(HANDLER, RejectionReason.PERIL_NOT_COVERED, null, NOW))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void rejectionWithOtherNeedsANoteAndReleasesReserve() {
        Claim claim = inReview();
        claim.setReserve(HANDLER, new BigDecimal("1000"), "estimate", NOW);

        assertThatThrownBy(() -> claim.reject(HANDLER, RejectionReason.OTHER, " ", NOW))
                .isInstanceOf(BusinessRuleException.class);

        claim.reject(HANDLER, RejectionReason.OTHER, "Damage pre-dates the incident", NOW);
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.REJECTED);
        assertThat(claim.getCurrentReserve()).isEqualByComparingTo("0");
        assertThat(claim.pendingEvents()).last().isInstanceOf(ClaimRejected.class);
    }

    @Test
    void claimAwaitingInformationCanBeRejectedAndItsOpenRequestIsCancelled() {
        Claim claim = inReview();
        claim.requestInformation(HANDLER, "Police report number?", NOW);

        claim.reject(HANDLER, RejectionReason.OTHER, "No response from the claimant after 30 days", NOW);

        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.REJECTED);
        assertThat(claim.getInformationRequests()).singleElement()
                .satisfies(r -> assertThat(r.getStatus()).isEqualTo(InformationRequest.Status.CANCELLED));
    }

    @Test
    void managerReassignsToAnotherHandlerInTheTeamAndItIsAudited() {
        Claim claim = inReview();
        claim.reassign("sg-motor-manager", TEAM, "sg-motor-handler-2", TEAM, "Handler 1 on leave", NOW);

        assertThat(claim.getAssignedHandlerId()).isEqualTo("sg-motor-handler-2");
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.IN_REVIEW);
        assertThat(claim.getStatusHistory()).last()
                .satisfies(h -> assertThat(h.getNote()).contains("Reassigned from " + HANDLER));
        assertThat(claim.pendingEvents()).last().isInstanceOf(ClaimReassigned.class);
        // The old handler can no longer act
        assertThatThrownBy(() -> claim.setReserve(HANDLER, BigDecimal.TEN, "x", NOW))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void reassigningAnUnassignedClaimAssignsIt() {
        Claim claim = newClaim();
        claim.reassign("sg-motor-manager", TEAM, HANDLER, TEAM, null, NOW);
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.IN_REVIEW);
        assertThat(claim.getAssignedHandlerId()).isEqualTo(HANDLER);
    }

    @Test
    void reassignRulesTeamAndOpenClaimsOnly() {
        assertThatThrownBy(() -> inReview().reassign("hk-motor-manager", "HK-MOTOR", "sg-motor-handler-2", TEAM,
                null, NOW)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> inReview().reassign("sg-motor-manager", TEAM, "sg-property-handler-1",
                "SG-PROPERTY", null, NOW)).isInstanceOf(BusinessRuleException.class);
        Claim settled = inReview();
        settled.settle(HANDLER, new BigDecimal("1000"), "ok", NOW);
        assertThatThrownBy(() -> settled.reassign("sg-motor-manager", TEAM, "sg-motor-handler-2", TEAM, null, NOW))
                .isInstanceOf(InvalidTransitionException.class);
    }

    @Test
    void claimantCanWithdrawAnOpenClaim() {
        Claim claim = inReview();
        claim.setReserve(HANDLER, new BigDecimal("3000"), "estimate", NOW);
        claim.requestInformation(HANDLER, "Photos?", NOW);

        assertThatThrownBy(() -> claim.withdraw("someone-else", null, NOW)).isInstanceOf(ForbiddenException.class);
        claim.withdraw(CLAIMANT, "Settled privately with the other driver", NOW);

        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.WITHDRAWN);
        assertThat(claim.getCurrentReserve()).isEqualByComparingTo("0");
        assertThat(claim.getInformationRequests()).allMatch(r -> r.getStatus() == InformationRequest.Status.CANCELLED);
        assertThat(claim.pendingEvents()).last().isInstanceOf(ClaimWithdrawn.class);
        assertThatThrownBy(() -> claim.withdraw(CLAIMANT, null, NOW)).isInstanceOf(InvalidTransitionException.class);
    }

    @Test
    void reserveCannotChangeAfterDecisionOrGoNegative() {
        Claim claim = inReview();
        assertThatThrownBy(() -> claim.setReserve(HANDLER, new BigDecimal("-1"), "x", NOW))
                .isInstanceOf(BusinessRuleException.class);

        claim.settle(HANDLER, new BigDecimal("1000"), "ok", NOW);
        assertThatThrownBy(() -> claim.setReserve(HANDLER, new BigDecimal("1"), "x", NOW))
                .isInstanceOf(InvalidTransitionException.class);
    }

    @Test
    void everyStatusChangeIsAudited() {
        Claim claim = inReview();
        UUID req = claim.requestInformation(HANDLER, "q", NOW).getId();
        claim.provideInformation(CLAIMANT, req, "a", NOW);
        claim.settle(HANDLER, new BigDecimal("1000"), "ok", NOW);

        assertThat(claim.getStatusHistory()).extracting(ClaimStatusHistory::getToStatus).containsExactly(
                ClaimStatus.SUBMITTED, ClaimStatus.IN_REVIEW, ClaimStatus.AWAITING_INFORMATION,
                ClaimStatus.IN_REVIEW, ClaimStatus.SETTLED);
        assertThat(claim.pendingEvents()).allMatch(e -> e instanceof ClaimEvent);
    }
}
