package com.chubb.apac.claims.claims.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import java.time.Instant;
import java.util.UUID;

/** A question a handler asks the claimant. Only mutated through {@link Claim}. */
@Entity
public class InformationRequest {

    public enum Status { OPEN, ANSWERED, CANCELLED }

    @Id
    private UUID id;
    @ManyToOne(optional = false)
    @JoinColumn(name = "claim_id")
    private Claim claim;
    private String requestedBy;
    private String question;
    private String response;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant requestedAt;
    private Instant answeredAt;

    protected InformationRequest() {
    }

    InformationRequest(Claim claim, String requestedBy, String question, Instant now) {
        this.id = UUID.randomUUID();
        this.claim = claim;
        this.requestedBy = requestedBy;
        this.question = question;
        this.status = Status.OPEN;
        this.requestedAt = now;
    }

    void answer(String response, Instant now) {
        this.response = response;
        this.status = Status.ANSWERED;
        this.answeredAt = now;
    }

    /** Closed without an answer because the claim was decided or withdrawn first. */
    void cancel() {
        if (status == Status.OPEN) {
            this.status = Status.CANCELLED;
        }
    }

    public boolean isOpen() { return status == Status.OPEN; }
    public UUID getId() { return id; }
    public String getRequestedBy() { return requestedBy; }
    public String getQuestion() { return question; }
    public String getResponse() { return response; }
    public Status getStatus() { return status; }
    public Instant getRequestedAt() { return requestedAt; }
    public Instant getAnsweredAt() { return answeredAt; }
}
