package com.chubb.apac.claims.claims.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Every change to a claim's reserve (estimated liability). Kept as history so
 * exposure can be explained and audited, not just reported.
 */
@Entity
public class ReserveMovement {

    @Id
    private UUID id;
    @ManyToOne(optional = false)
    @JoinColumn(name = "claim_id")
    private Claim claim;
    private BigDecimal previousAmount;
    private BigDecimal newAmount;
    private String setBy;
    private String reason;
    private Instant occurredAt;

    protected ReserveMovement() {
    }

    ReserveMovement(Claim claim, BigDecimal previousAmount, BigDecimal newAmount, String setBy,
                    String reason, Instant now) {
        this.id = UUID.randomUUID();
        this.claim = claim;
        this.previousAmount = previousAmount;
        this.newAmount = newAmount;
        this.setBy = setBy;
        this.reason = reason;
        this.occurredAt = now;
    }

    public BigDecimal getPreviousAmount() { return previousAmount; }
    public BigDecimal getNewAmount() { return newAmount; }
    public String getSetBy() { return setBy; }
    public String getReason() { return reason; }
    public Instant getOccurredAt() { return occurredAt; }
}
