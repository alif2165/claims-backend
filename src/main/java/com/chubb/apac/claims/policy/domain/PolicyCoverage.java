package com.chubb.apac.claims.policy.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import java.math.BigDecimal;
import java.util.UUID;

/** One covered peril on a policy, with its limit and excess. Part of the Policy aggregate. */
@Entity
public class PolicyCoverage {

    @Id
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "policy_id")
    private Policy policy;
    @Enumerated(EnumType.STRING)
    private Peril peril;
    @Column(name = "coverage_limit")
    private BigDecimal limit;
    private BigDecimal excess;

    protected PolicyCoverage() {
    }

    PolicyCoverage(Policy policy, Peril peril, BigDecimal limit, BigDecimal excess) {
        this.id = UUID.randomUUID();
        this.policy = policy;
        this.peril = peril;
        this.limit = limit;
        this.excess = excess;
    }

    public Peril getPeril() { return peril; }
    public BigDecimal getLimit() { return limit; }
    public BigDecimal getExcess() { return excess; }
}
