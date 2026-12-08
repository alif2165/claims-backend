package com.chubb.apac.claims.workload.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class WorkloadViews {

    private WorkloadViews() {
    }

    public record HandlerWorkload(String handlerId, String name, long inReview, long awaitingInformation) {
    }

    public record TeamWorkload(String teamId, Map<String, Long> claimsByStatus, long unassigned,
                               Instant oldestUnassignedReportedAt, List<HandlerWorkload> handlers) {
    }

    public record HandlerPerformance(String handlerId, String name, long settled, long rejected,
                                     Double avgHoursReportToDecision, Double avgHoursPickUpToDecision) {
    }

    public record TeamPerformance(String teamId, Instant from, Instant to, List<HandlerPerformance> handlers) {
    }

    /**
     * Outstanding liability for one group, per currency (no FX conversion).
     * unreservedClaims = open claims with no estimate yet: exposure we can't size.
     */
    public record ExposureLine(String group, String currency, long openClaims, BigDecimal totalReserve,
                               long unreservedClaims) {
    }

    public record Exposure(String groupBy, Instant asOf, List<ExposureLine> lines) {
    }
}
