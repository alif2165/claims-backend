package com.chubb.apac.claims.claims.domain;

import com.chubb.apac.claims.common.Role;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import java.time.Instant;
import java.util.UUID;

/** Append-only audit row written on every status change. Drives the claimant timeline. */
@Entity
public class ClaimStatusHistory {

    @Id
    private UUID id;
    @ManyToOne(optional = false)
    @JoinColumn(name = "claim_id")
    private Claim claim;
    @Enumerated(EnumType.STRING)
    private ClaimStatus fromStatus;
    @Enumerated(EnumType.STRING)
    private ClaimStatus toStatus;
    private String actorId;
    @Enumerated(EnumType.STRING)
    private Role actorRole;
    private String note;
    private Instant occurredAt;

    protected ClaimStatusHistory() {
    }

    ClaimStatusHistory(Claim claim, ClaimStatus from, ClaimStatus to, String actorId, Role actorRole,
                       String note, Instant now) {
        this.id = UUID.randomUUID();
        this.claim = claim;
        this.fromStatus = from;
        this.toStatus = to;
        this.actorId = actorId;
        this.actorRole = actorRole;
        this.note = note;
        this.occurredAt = now;
    }

    public ClaimStatus getFromStatus() { return fromStatus; }
    public ClaimStatus getToStatus() { return toStatus; }
    public String getActorId() { return actorId; }
    public Role getActorRole() { return actorRole; }
    public String getNote() { return note; }
    public Instant getOccurredAt() { return occurredAt; }
}
