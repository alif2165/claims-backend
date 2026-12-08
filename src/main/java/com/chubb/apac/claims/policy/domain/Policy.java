package com.chubb.apac.claims.policy.domain;

import com.chubb.apac.claims.common.LineOfBusiness;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Aggregate root: a policy and the perils it covers, as stored in Postgres. The rest of the app
 * only sees it as a {@link PolicySnapshot}, which is what {@link PolicyCache} keeps in Redis.
 */
@Entity
public class Policy {

    @Id
    private UUID id;
    private String policyNumber;
    private String holderId;
    private String market;
    @Enumerated(EnumType.STRING)
    private LineOfBusiness lineOfBusiness;
    @Enumerated(EnumType.STRING)
    private PolicyStatus status;
    private LocalDate effectiveFrom;
    private LocalDate effectiveTo;
    private String currency;

    @OneToMany(mappedBy = "policy", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<PolicyCoverage> coverages = new ArrayList<>();

    protected Policy() {
    }

    public Policy(String policyNumber, String holderId, String market, LineOfBusiness lineOfBusiness,
                  PolicyStatus status, LocalDate effectiveFrom, LocalDate effectiveTo, String currency) {
        this.id = UUID.randomUUID();
        this.policyNumber = policyNumber;
        this.holderId = holderId;
        this.market = market;
        this.lineOfBusiness = lineOfBusiness;
        this.status = status;
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        this.currency = currency;
    }

    public Policy cover(Peril peril, BigDecimal limit, BigDecimal excess) {
        if (!peril.appliesTo(lineOfBusiness)) {
            throw new IllegalArgumentException(peril + " cannot be covered on a " + lineOfBusiness + " policy");
        }
        coverages.add(new PolicyCoverage(this, peril, limit, excess));
        return this;
    }

    /** Is this incident covered? The rules live in {@link PolicySnapshot#checkCoverage}. */
    public CoverageCheck checkCoverage(Peril peril, LocalDate incidentDate) {
        return PolicySnapshot.of(this).checkCoverage(peril, incidentDate);
    }

    public Optional<PolicyCoverage> coverageFor(Peril peril) {
        return coverages.stream().filter(c -> c.getPeril() == peril).findFirst();
    }

    public boolean isHeldBy(String claimantId) {
        return holderId.equals(claimantId);
    }

    public UUID getId() { return id; }
    public String getPolicyNumber() { return policyNumber; }
    public String getHolderId() { return holderId; }
    public String getMarket() { return market; }
    public LineOfBusiness getLineOfBusiness() { return lineOfBusiness; }
    public PolicyStatus getStatus() { return status; }
    public LocalDate getEffectiveFrom() { return effectiveFrom; }
    public LocalDate getEffectiveTo() { return effectiveTo; }
    public String getCurrency() { return currency; }
    public List<PolicyCoverage> getCoverages() { return List.copyOf(coverages); }
}
