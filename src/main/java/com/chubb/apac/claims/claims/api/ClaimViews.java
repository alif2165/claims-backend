package com.chubb.apac.claims.claims.api;

import com.chubb.apac.claims.claims.domain.Claim;
import com.chubb.apac.claims.claims.domain.ClaimStatus;
import com.chubb.apac.claims.claims.domain.ClaimStatusHistory;
import com.chubb.apac.claims.claims.domain.InformationRequest;
import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.common.Role;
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
                               LineOfBusiness lineOfBusiness, String policyNumber, Instant reportedAt,
                               String assignedHandlerId) {

        public static ClaimSummary of(Claim c) {
            return new ClaimSummary(c.getId(), c.getClaimNumber(), c.getStatus(), c.getMarket(),
                    c.getLineOfBusiness(), c.getPolicyNumber(), c.getReportedAt(), c.getAssignedHandlerId());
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

    /** Decision the claimant receives: SETTLED (with amount) or REJECTED (with reason). */
    public record Decision(ClaimStatus outcome, BigDecimal settledAmount, String currency, String reason,
                           Instant decidedAt) {
    }

    /**
     * Full claim. Staff-only fields (reserve, handler) are null for claimants and omitted
     * from the JSON: the reserve is an internal liability estimate, not something we disclose.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ClaimDetail(UUID id, String claimNumber, ClaimStatus status, String policyNumber, String market,
                              LineOfBusiness lineOfBusiness, LocalDate incidentDate, String incidentDescription,
                              Map<String, Object> incidentDetails, String currency, Instant reportedAt,
                              String teamId, String assignedHandlerId, BigDecimal currentReserve,
                              Decision decision, List<InformationRequestView> informationRequests,
                              List<TimelineEntry> timeline) {

        public static ClaimDetail of(Claim c, boolean staffView) {
            Decision decision = c.getStatus().isTerminal()
                    ? new Decision(c.getStatus(), c.getSettledAmount(), c.getCurrency(), c.getDecisionReason(),
                    c.getDecidedAt())
                    : null;
            return new ClaimDetail(c.getId(), c.getClaimNumber(), c.getStatus(), c.getPolicyNumber(), c.getMarket(),
                    c.getLineOfBusiness(), c.getIncidentDate(), c.getIncidentDescription(), c.getIncidentDetails(),
                    c.getCurrency(), c.getReportedAt(),
                    staffView ? c.getTeamId() : null,
                    staffView ? c.getAssignedHandlerId() : null,
                    staffView ? c.getCurrentReserve() : null,
                    decision,
                    c.getInformationRequests().stream().map(InformationRequestView::of).toList(),
                    c.getStatusHistory().stream().map(TimelineEntry::of).toList());
        }
    }
}
