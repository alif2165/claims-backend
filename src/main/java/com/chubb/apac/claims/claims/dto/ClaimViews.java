package com.chubb.apac.claims.claims.dto;

import com.chubb.apac.claims.claims.domain.Claim;
import com.chubb.apac.claims.claims.domain.ClaimStatus;
import com.chubb.apac.claims.claims.domain.ClaimStatusHistory;
import com.chubb.apac.claims.claims.domain.CoverageAssessment;
import com.chubb.apac.claims.claims.domain.InformationRequest;
import com.chubb.apac.claims.claims.domain.RejectionReason;
import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.common.Role;
import com.chubb.apac.claims.policy.domain.CoverageIssue;
import com.chubb.apac.claims.policy.domain.Peril;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Response bodies. Entities never leave the service layer. */
public final class ClaimViews {

    private ClaimViews() {
    }

    public record ClaimSummary(UUID id, String claimNumber, ClaimStatus status, String market,
                               LineOfBusiness lineOfBusiness, String policyNumber, Peril peril,
                               String coverageVerdict, Instant reportedAt, String assignedHandlerId) {

        public static ClaimSummary of(Claim c) {
            return new ClaimSummary(c.getId(), c.getClaimNumber(), c.getStatus(), c.getMarket(),
                    c.getLineOfBusiness(), c.getPolicyNumber(), c.getPeril(),
                    c.getCoverage() == null ? null : c.getCoverage().getVerdict(), c.getReportedAt(),
                    c.getAssignedHandlerId());
        }
    }

    /** What the policy says about this claim, as checked when it was reported. Staff only. */
    public record CoverageView(String verdict, List<CoverageIssue> issues, BigDecimal limit, BigDecimal excess) {

        static CoverageView of(CoverageAssessment a) {
            return a == null ? null : new CoverageView(a.getVerdict(), a.getIssues(), a.getLimit(), a.getExcess());
        }
    }

    public record TimelineEntry(ClaimStatus from, ClaimStatus to, Role actorRole, String note, Instant at) {

        static TimelineEntry of(ClaimStatusHistory h) {
            return new TimelineEntry(h.getFromStatus(), h.getToStatus(), h.getActorRole(), h.getNote(),
                    h.getOccurredAt());
        }
    }

    public record InformationRequestView(UUID id, String question, String response,
                                         InformationRequest.Status status, Instant requestedAt,
                                         Instant answeredAt) {

        public static InformationRequestView of(InformationRequest r) {
            return new InformationRequestView(r.getId(), r.getQuestion(), r.getResponse(), r.getStatus(),
                    r.getRequestedAt(), r.getAnsweredAt());
        }
    }

    /**
     * Decision the claimant receives. SETTLED: assessed loss, the excess they bear, and the
     * payout. REJECTED: reason code and wording.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Decision(ClaimStatus outcome, BigDecimal assessedLoss, BigDecimal excessApplied,
                           BigDecimal settledAmount, String currency, RejectionReason reasonCode, String reason,
                           Instant decidedAt) {

        static Decision of(Claim c) {
            if (!c.getStatus().isTerminal()) {
                return null;
            }
            boolean settled = c.getStatus() == ClaimStatus.SETTLED;
            return new Decision(c.getStatus(), c.getAssessedLoss(),
                    settled && c.getCoverage() != null ? c.getCoverage().getExcess() : null,
                    c.getSettledAmount(), c.getCurrency(), c.getDecisionCode(), c.getDecisionReason(),
                    c.getDecidedAt());
        }
    }

    /**
     * Full claim. Staff-only fields (reserve, handler) are null for claimants and omitted
     * from the JSON: the reserve is an internal liability estimate, not something we disclose.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ClaimDetail(UUID id, String claimNumber, ClaimStatus status, String policyNumber, String market,
                              LineOfBusiness lineOfBusiness, Peril peril, LocalDate incidentDate,
                              String incidentDescription,
                              Map<String, Object> incidentDetails, String currency, Instant reportedAt,
                              String teamId, String assignedHandlerId, BigDecimal currentReserve,
                              CoverageView coverage, Decision decision, List<InformationRequestView> informationRequests,
                              List<TimelineEntry> timeline) {

        public static ClaimDetail of(Claim c, boolean staffView) {
            return new ClaimDetail(c.getId(), c.getClaimNumber(), c.getStatus(), c.getPolicyNumber(), c.getMarket(),
                    c.getLineOfBusiness(), c.getPeril(), c.getIncidentDate(), c.getIncidentDescription(), c.getIncidentDetails(),
                    c.getCurrency(), c.getReportedAt(),
                    staffView ? c.getTeamId() : null,
                    staffView ? c.getAssignedHandlerId() : null,
                    staffView ? c.getCurrentReserve() : null,
                    staffView ? CoverageView.of(c.getCoverage()) : null,
                    Decision.of(c),
                    c.getInformationRequests().stream().map(InformationRequestView::of).toList(),
                    c.getStatusHistory().stream().map(TimelineEntry::of).toList());
        }
    }
}
