package com.chubb.apac.claims.claims.domain;

import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimAssigned;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimReassigned;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimRejected;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimReported;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimSettled;
import com.chubb.apac.claims.claims.events.ClaimEvents.ClaimWithdrawn;
import com.chubb.apac.claims.claims.events.ClaimEvents.InformationProvided;
import com.chubb.apac.claims.claims.events.ClaimEvents.InformationRequested;
import com.chubb.apac.claims.claims.events.ClaimEvents.ReserveChanged;
import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.common.Role;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import com.chubb.apac.claims.common.error.ForbiddenException;
import com.chubb.apac.claims.common.error.InvalidTransitionException;
import com.chubb.apac.claims.common.error.NotFoundException;
import com.chubb.apac.claims.policy.domain.CoverageCheck;
import com.chubb.apac.claims.policy.domain.Peril;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.AbstractAggregateRoot;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Aggregate root for a claim. All state changes go through the methods below so
 * the lifecycle rules, audit history, reserve history and domain events are
 * always applied together, inside one DB transaction.
 *
 * Events are registered via AbstractAggregateRoot and published by Spring Data
 * when the repository saves the aggregate.
 */
@Entity
public class Claim extends AbstractAggregateRoot<Claim> {

    @Id
    private UUID id;
    private String claimNumber;
    private String policyNumber;
    private UUID policyId;
    @Enumerated(EnumType.STRING)
    private Peril peril;
    @Embedded
    private CoverageAssessment coverage;
    private String claimantId;
    private String market;
    @Enumerated(EnumType.STRING)
    private LineOfBusiness lineOfBusiness;
    private LocalDate incidentDate;
    private String incidentDescription;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> incidentDetails;
    @Enumerated(EnumType.STRING)
    private ClaimStatus status;
    private String teamId;
    private String assignedHandlerId;
    private String currency;
    private BigDecimal currentReserve;
    private BigDecimal assessedLoss;
    private BigDecimal settledAmount;
    @Enumerated(EnumType.STRING)
    private RejectionReason decisionCode;
    private String decisionReason;
    private Instant reportedAt;
    private Instant assignedAt;
    private Instant decidedAt;

    /** Optimistic lock: two handlers picking up the same claim -> second commit fails. */
    @Version
    private long version;

    @OneToMany(mappedBy = "claim", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("requestedAt")
    private List<InformationRequest> informationRequests = new ArrayList<>();

    @OneToMany(mappedBy = "claim", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("occurredAt")
    private List<ClaimStatusHistory> statusHistory = new ArrayList<>();

    @OneToMany(mappedBy = "claim", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("occurredAt")
    private List<ReserveMovement> reserveMovements = new ArrayList<>();

    protected Claim() {
    }

    // ---------------------------------------------------------------- creation

    /**
     * First notice of loss. The policy has already passed the hard checks (exists, is the
     * claimant's, fits the peril); the coverage check result is stored, not enforced, so the
     * incident is always on record and a handler makes the call.
     */
    public static Claim report(String claimNumber, String claimantId, String policyNumber, UUID policyId,
                               String market, LineOfBusiness lineOfBusiness, Peril peril, CoverageCheck coverageCheck,
                               LocalDate incidentDate, String incidentDescription,
                               Map<String, Object> incidentDetails, String currency, String teamId, Instant now) {
        if (incidentDate.isAfter(LocalDate.ofInstant(now, java.time.ZoneOffset.UTC))) {
            throw new BusinessRuleException("Incident date cannot be in the future");
        }
        Claim claim = new Claim();
        claim.id = UUID.randomUUID();
        claim.claimNumber = claimNumber;
        claim.claimantId = claimantId;
        claim.policyNumber = policyNumber;
        claim.policyId = policyId;
        claim.peril = peril;
        claim.coverage = CoverageAssessment.from(coverageCheck);
        claim.market = market;
        claim.lineOfBusiness = lineOfBusiness;
        claim.incidentDate = incidentDate;
        claim.incidentDescription = incidentDescription;
        claim.incidentDetails = incidentDetails;
        claim.currency = currency;
        claim.teamId = teamId;
        claim.currentReserve = BigDecimal.ZERO;
        claim.reportedAt = now;
        claim.status = ClaimStatus.SUBMITTED;
        claim.statusHistory.add(new ClaimStatusHistory(claim, null, ClaimStatus.SUBMITTED, claimantId,
                Role.CLAIMANT, "Claim reported", now));
        claim.registerEvent(new ClaimReported(UUID.randomUUID(), claim.id, claimNumber, claimantId, now,
                claimantId, market, lineOfBusiness, teamId, policyNumber, peril.name(),
                claim.coverage.getVerdict()));
        return claim;
    }

    // ------------------------------------------------------------- handler actions

    /** Handler picks up an unassigned claim from their own team's queue. */
    public void assignTo(String handlerId, String handlerTeamId, Instant now) {
        if (!teamId.equals(handlerTeamId)) {
            throw new ForbiddenException("Claim belongs to team " + teamId + ", handler is in " + handlerTeamId);
        }
        if (assignedHandlerId != null) {
            throw new InvalidTransitionException("Claim " + claimNumber + " is already assigned");
        }
        transitionTo(ClaimStatus.IN_REVIEW, handlerId, Role.HANDLER, "Picked up by " + handlerId, now);
        this.assignedHandlerId = handlerId;
        this.assignedAt = now;
        registerEvent(new ClaimAssigned(UUID.randomUUID(), id, claimNumber, handlerId, now, handlerId));
    }

    /**
     * A manager moves the claim to another handler in the claim's team, e.g. when the current
     * handler is away. An unassigned claim is assigned (SUBMITTED -> IN_REVIEW); otherwise the
     * status stays and the move is recorded in the audit trail.
     */
    public void reassign(String managerId, String managerTeamId, String newHandlerId, String newHandlerTeamId,
                         String reason, Instant now) {
        if (!teamId.equals(managerTeamId)) {
            throw new ForbiddenException("Claim belongs to team " + teamId + ", manager is in " + managerTeamId);
        }
        if (!teamId.equals(newHandlerTeamId)) {
            throw new BusinessRuleException("Handler " + newHandlerId + " is not in team " + teamId);
        }
        if (status.isTerminal()) {
            throw new InvalidTransitionException("Claim " + claimNumber + " is " + status + " and cannot be reassigned");
        }
        if (newHandlerId.equals(assignedHandlerId)) {
            throw new BusinessRuleException("Claim " + claimNumber + " is already assigned to " + newHandlerId);
        }
        String previous = assignedHandlerId;
        String note = (previous == null ? "Assigned to " : "Reassigned from " + previous + " to ") + newHandlerId
                + (reason == null || reason.isBlank() ? "" : ": " + reason);
        if (status == ClaimStatus.SUBMITTED) {
            transitionTo(ClaimStatus.IN_REVIEW, managerId, Role.MANAGER, note, now);
        } else {
            statusHistory.add(new ClaimStatusHistory(this, status, status, managerId, Role.MANAGER, note, now));
        }
        this.assignedHandlerId = newHandlerId;
        this.assignedAt = now;
        registerEvent(new ClaimReassigned(UUID.randomUUID(), id, claimNumber, managerId, now, previous, newHandlerId,
                reason));
    }

    public InformationRequest requestInformation(String handlerId, String question, Instant now) {
        requireAssignedHandler(handlerId);
        transitionTo(ClaimStatus.AWAITING_INFORMATION, handlerId, Role.HANDLER, question, now);
        InformationRequest request = new InformationRequest(this, handlerId, question, now);
        informationRequests.add(request);
        registerEvent(new InformationRequested(UUID.randomUUID(), id, claimNumber, handlerId, now, claimantId,
                request.getId(), question));
        return request;
    }

    /** Reserve = handler's current estimate of what this claim will cost. Drives exposure. */
    public void setReserve(String handlerId, BigDecimal amount, String reason, Instant now) {
        requireAssignedHandler(handlerId);
        if (status.isTerminal()) {
            throw new InvalidTransitionException("Cannot change reserve on a " + status + " claim");
        }
        if (amount.signum() < 0) {
            throw new BusinessRuleException("Reserve cannot be negative");
        }
        changeReserve(amount, handlerId, reason, now);
    }

    /**
     * Decision: pay the claim. The handler gives the assessed loss; the policy decides the
     * payout: loss minus excess, capped at the limit. Releases the reserve, since liability
     * is now paid, not outstanding.
     */
    public void settle(String handlerId, BigDecimal assessedLoss, String note, Instant now) {
        requireAssignedHandler(handlerId);
        if (assessedLoss.signum() <= 0) {
            throw new BusinessRuleException("Assessed loss must be greater than zero");
        }
        if (coverage == null) {
            throw new BusinessRuleException("Claim " + claimNumber + " has no coverage check; it cannot be settled");
        }
        if (!coverage.isCovered()) {
            throw new BusinessRuleException("Claim " + claimNumber + " is not covered (" + coverage.getIssues()
                    + "); reject it instead");
        }
        BigDecimal payout = assessedLoss.subtract(coverage.getExcess()).min(coverage.getLimit());
        if (payout.signum() <= 0) {
            throw new BusinessRuleException("Assessed loss " + assessedLoss + " does not exceed the excess "
                    + coverage.getExcess() + "; reject it with BELOW_EXCESS");
        }
        transitionTo(ClaimStatus.SETTLED, handlerId, Role.HANDLER, note, now);
        this.assessedLoss = assessedLoss;
        this.settledAmount = payout;
        this.decisionReason = note;
        this.decidedAt = now;
        changeReserve(BigDecimal.ZERO, handlerId, "Released on settlement", now);
        registerEvent(new ClaimSettled(UUID.randomUUID(), id, claimNumber, handlerId, now, claimantId, payout,
                assessedLoss, coverage.getExcess(), currency));
    }

    /**
     * Decision: decline the claim. A coverage reason code must match what the coverage check
     * found, so a covered claim can't be declined as "not covered". The claimant receives the reason.
     * Allowed while awaiting information (e.g. the claimant never answers); open requests are cancelled.
     */
    public void reject(String handlerId, RejectionReason code, String note, Instant now) {
        requireAssignedHandler(handlerId);
        if (code == null) {
            throw new BusinessRuleException("A rejection reason code is required");
        }
        boolean hasNote = note != null && !note.isBlank();
        if (code.needsNote() && !hasNote) {
            throw new BusinessRuleException("A note is required when rejecting with " + code);
        }
        if (code.coverageIssue() != null
                && (coverage == null || !coverage.getIssues().contains(code.coverageIssue()))) {
            throw new BusinessRuleException("The coverage check for claim " + claimNumber + " does not show "
                    + code.coverageIssue());
        }
        String reason = hasNote ? note : code.description();
        transitionTo(ClaimStatus.REJECTED, handlerId, Role.HANDLER, code + ": " + reason, now);
        informationRequests.forEach(InformationRequest::cancel);
        this.decisionCode = code;
        this.decisionReason = reason;
        this.decidedAt = now;
        changeReserve(BigDecimal.ZERO, handlerId, "Released on rejection", now);
        registerEvent(new ClaimRejected(UUID.randomUUID(), id, claimNumber, handlerId, now, claimantId, code.name(),
                reason));
    }

    // ------------------------------------------------------------ claimant actions

    /** The claimant withdraws an open claim. Terminal: reserve released, open requests cancelled. */
    public void withdraw(String actorClaimantId, String reason, Instant now) {
        requireOwner(actorClaimantId);
        String note = reason == null || reason.isBlank() ? "Withdrawn by the claimant" : reason;
        transitionTo(ClaimStatus.WITHDRAWN, actorClaimantId, Role.CLAIMANT, note, now);
        informationRequests.forEach(InformationRequest::cancel);
        this.decisionReason = note;
        this.decidedAt = now;
        changeReserve(BigDecimal.ZERO, actorClaimantId, "Released on withdrawal", now);
        registerEvent(new ClaimWithdrawn(UUID.randomUUID(), id, claimNumber, actorClaimantId, now, claimantId, note));
    }

    public void provideInformation(String actorClaimantId, UUID requestId, String response, Instant now) {
        requireOwner(actorClaimantId);
        InformationRequest request = informationRequests.stream()
                .filter(r -> r.getId().equals(requestId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Information request " + requestId + " not found"));
        if (!request.isOpen()) {
            throw new InvalidTransitionException("Information request " + requestId + " is already answered");
        }
        transitionTo(ClaimStatus.IN_REVIEW, actorClaimantId, Role.CLAIMANT, "Information provided", now);
        request.answer(response, now);
        registerEvent(new InformationProvided(UUID.randomUUID(), id, claimNumber, actorClaimantId, now, requestId));
    }

    // ------------------------------------------------------------------- guards

    public boolean isOwnedBy(String actorClaimantId) {
        return claimantId.equals(actorClaimantId);
    }

    private void requireOwner(String actorClaimantId) {
        if (!isOwnedBy(actorClaimantId)) {
            throw new ForbiddenException("Claim does not belong to this claimant");
        }
    }

    private void requireAssignedHandler(String handlerId) {
        if (!handlerId.equals(assignedHandlerId)) {
            throw new ForbiddenException("Only the assigned handler can act on claim " + claimNumber);
        }
    }

    /** The single choke point for status changes: validates, audits. */
    private void transitionTo(ClaimStatus target, String actorId, Role actorRole, String note, Instant now) {
        if (!status.canTransitionTo(target)) {
            throw new InvalidTransitionException(
                    "Claim " + claimNumber + " cannot move from " + status + " to " + target);
        }
        statusHistory.add(new ClaimStatusHistory(this, status, target, actorId, actorRole, note, now));
        this.status = target;
    }

    private void changeReserve(BigDecimal amount, String actorId, String reason, Instant now) {
        if (currentReserve.compareTo(amount) == 0) {
            return;
        }
        reserveMovements.add(new ReserveMovement(this, currentReserve, amount, actorId, reason, now));
        BigDecimal previous = currentReserve;
        this.currentReserve = amount;
        registerEvent(new ReserveChanged(UUID.randomUUID(), id, claimNumber, actorId, now, previous, amount,
                currency));
    }

    /** Events registered but not yet published (visible to tests in this package). */
    java.util.Collection<Object> pendingEvents() {
        return domainEvents();
    }

    // ------------------------------------------------------------------ getters

    public UUID getId() { return id; }
    public String getClaimNumber() { return claimNumber; }
    public String getPolicyNumber() { return policyNumber; }
    public UUID getPolicyId() { return policyId; }
    public Peril getPeril() { return peril; }
    /** Null for claims reported before policies existed. */
    public CoverageAssessment getCoverage() { return coverage; }
    public BigDecimal getAssessedLoss() { return assessedLoss; }
    public RejectionReason getDecisionCode() { return decisionCode; }
    public String getClaimantId() { return claimantId; }
    public String getMarket() { return market; }
    public LineOfBusiness getLineOfBusiness() { return lineOfBusiness; }
    public LocalDate getIncidentDate() { return incidentDate; }
    public String getIncidentDescription() { return incidentDescription; }
    public Map<String, Object> getIncidentDetails() { return incidentDetails; }
    public ClaimStatus getStatus() { return status; }
    public String getTeamId() { return teamId; }
    public String getAssignedHandlerId() { return assignedHandlerId; }
    public String getCurrency() { return currency; }
    public BigDecimal getCurrentReserve() { return currentReserve; }
    public BigDecimal getSettledAmount() { return settledAmount; }
    public String getDecisionReason() { return decisionReason; }
    public Instant getReportedAt() { return reportedAt; }
    public Instant getAssignedAt() { return assignedAt; }
    public Instant getDecidedAt() { return decidedAt; }
    public List<InformationRequest> getInformationRequests() { return List.copyOf(informationRequests); }
    public List<ClaimStatusHistory> getStatusHistory() { return List.copyOf(statusHistory); }
    public List<ReserveMovement> getReserveMovements() { return List.copyOf(reserveMovements); }
}
