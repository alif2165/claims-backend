package com.chubb.apac.claims.claims.events;

import com.chubb.apac.claims.common.LineOfBusiness;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** The event payloads. Flat records so the JSON on the topic is self-explanatory. */
public final class ClaimEvents {

    private ClaimEvents() {
    }

    public record ClaimReported(UUID eventId, UUID claimId, String claimNumber, String actorId, Instant occurredAt,
                                String claimantId, String market, LineOfBusiness lineOfBusiness, String teamId,
                                String policyNumber, String peril, String coverageVerdict)
            implements ClaimEvent {
    }

    public record ClaimAssigned(UUID eventId, UUID claimId, String claimNumber, String actorId, Instant occurredAt,
                                String handlerId) implements ClaimEvent {
    }

    public record InformationRequested(UUID eventId, UUID claimId, String claimNumber, String actorId,
                                       Instant occurredAt, String claimantId, UUID requestId, String question)
            implements ClaimEvent {
    }

    public record InformationProvided(UUID eventId, UUID claimId, String claimNumber, String actorId,
                                      Instant occurredAt, UUID requestId) implements ClaimEvent {
    }

    public record ReserveChanged(UUID eventId, UUID claimId, String claimNumber, String actorId, Instant occurredAt,
                                 BigDecimal previousAmount, BigDecimal newAmount, String currency)
            implements ClaimEvent {
    }

    public record ClaimSettled(UUID eventId, UUID claimId, String claimNumber, String actorId, Instant occurredAt,
                               String claimantId, BigDecimal amount, BigDecimal assessedLoss, BigDecimal excess,
                               String currency) implements ClaimEvent {
    }

    public record ClaimRejected(UUID eventId, UUID claimId, String claimNumber, String actorId, Instant occurredAt,
                                String claimantId, String reasonCode, String reason) implements ClaimEvent {
    }

    /** A manager moved the claim to another handler (previousHandlerId is null if it was unassigned). */
    public record ClaimReassigned(UUID eventId, UUID claimId, String claimNumber, String actorId, Instant occurredAt,
                                  String previousHandlerId, String handlerId, String reason) implements ClaimEvent {
    }

    public record ClaimWithdrawn(UUID eventId, UUID claimId, String claimNumber, String actorId, Instant occurredAt,
                                 String claimantId, String reason) implements ClaimEvent {
    }
}
