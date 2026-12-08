package com.chubb.apac.claims.claims.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Domain events raised by the Claim aggregate. Sealed so every consumer switch
 * is exhaustive and a new event type is a compile error until handled.
 * Published to Kafka (claims.claim-events, key = claimId) after the DB commit.
 */
public sealed interface ClaimEvent permits ClaimEvents.ClaimReported, ClaimEvents.ClaimAssigned,
        ClaimEvents.InformationRequested, ClaimEvents.InformationProvided, ClaimEvents.ReserveChanged,
        ClaimEvents.ClaimSettled, ClaimEvents.ClaimRejected, ClaimEvents.ClaimReassigned,
        ClaimEvents.ClaimWithdrawn {

    UUID eventId();

    UUID claimId();

    String claimNumber();

    String actorId();

    Instant occurredAt();

    default String eventType() {
        return getClass().getSimpleName();
    }
}
