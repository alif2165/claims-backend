package com.chubb.apac.claims.claims.domain;

import com.chubb.apac.claims.claims.events.ClaimEvent;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimRejected;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimReported;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimSettled;
import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import com.chubb.apac.claims.common.error.ForbiddenException;
import com.chubb.apac.claims.common.error.InvalidTransitionException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final String CLAIMANT = "claimant-1";
    private static final String HANDLER = "sg-motor-handler-1";
    private static final String TEAM = "SG-MOTOR";

    private Claim newClaim() {
        return Claim.report("CLM-SG-2026-000001", CLAIMANT, "POL-123", "SG", LineOfBusiness.MOTOR,
                LocalDate.parse("2026-11-30"), "Rear-ended at traffic light", Map.of("vehicleReg", "SGX1234A"),
                "SGD", TEAM, NOW);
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
        assertThatThrownBy(() -> Claim.report("CLM-1", CLAIMANT, "POL", "SG", LineOfBusiness.MOTOR,
                LocalDate.parse("2026-12-02"), "x", Map.of(), "SGD", TEAM, NOW))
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
        assertThatThrownBy(() -> claim.settle("sg-motor-handler-2", new BigDecimal("100"), "ok", NOW))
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
        assertThatThrownBy(() -> claim.settle(HANDLER, new BigDecimal("100"), "ok", NOW))
                .isInstanceOf(InvalidTransitionException.class);
    }

    @Test
    void settlingRecordsAmountAndReleasesReserve() {
        Claim claim = inReview();
        claim.setReserve(HANDLER, new BigDecimal("5000"), "Initial estimate", NOW);

        claim.settle(HANDLER, new BigDecimal("4200"), "Repair invoice verified", NOW);

        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.SETTLED);
        assertThat(claim.getSettledAmount()).isEqualByComparingTo("4200");
        assertThat(claim.getCurrentReserve()).isEqualByComparingTo("0");
        assertThat(claim.getReserveMovements()).hasSize(2);
        assertThat(claim.pendingEvents()).last().isInstanceOf(ClaimSettled.class);
    }

    @Test
    void settlementAmountMustBePositive() {
        assertThatThrownBy(() -> inReview().settle(HANDLER, BigDecimal.ZERO, "x", NOW))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void rejectionRequiresReasonAndReleasesReserve() {
        Claim claim = inReview();
        claim.setReserve(HANDLER, new BigDecimal("1000"), "estimate", NOW);

        assertThatThrownBy(() -> claim.reject(HANDLER, " ", NOW)).isInstanceOf(BusinessRuleException.class);

        claim.reject(HANDLER, "Policy lapsed at incident date", NOW);
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.REJECTED);
        assertThat(claim.getCurrentReserve()).isEqualByComparingTo("0");
        assertThat(claim.pendingEvents()).last().isInstanceOf(ClaimRejected.class);
    }

    @Test
    void reserveCannotChangeAfterDecisionOrGoNegative() {
        Claim claim = inReview();
        assertThatThrownBy(() -> claim.setReserve(HANDLER, new BigDecimal("-1"), "x", NOW))
                .isInstanceOf(BusinessRuleException.class);

        claim.settle(HANDLER, new BigDecimal("10"), "ok", NOW);
        assertThatThrownBy(() -> claim.setReserve(HANDLER, new BigDecimal("1"), "x", NOW))
                .isInstanceOf(InvalidTransitionException.class);
    }

    @Test
    void everyStatusChangeIsAudited() {
        Claim claim = inReview();
        UUID req = claim.requestInformation(HANDLER, "q", NOW).getId();
        claim.provideInformation(CLAIMANT, req, "a", NOW);
        claim.settle(HANDLER, new BigDecimal("10"), "ok", NOW);

        assertThat(claim.getStatusHistory()).extracting(ClaimStatusHistory::getToStatus).containsExactly(
                ClaimStatus.SUBMITTED, ClaimStatus.IN_REVIEW, ClaimStatus.AWAITING_INFORMATION,
                ClaimStatus.IN_REVIEW, ClaimStatus.SETTLED);
        assertThat(claim.pendingEvents()).allMatch(e -> e instanceof ClaimEvent);
    }
}
