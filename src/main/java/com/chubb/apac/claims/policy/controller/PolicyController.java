package com.chubb.apac.claims.policy.controller;

import com.chubb.apac.claims.common.Actor;
import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.common.Role;
import com.chubb.apac.claims.policy.domain.Peril;
import com.chubb.apac.claims.policy.domain.PolicySnapshot;
import com.chubb.apac.claims.policy.domain.PolicyStatus;
import com.chubb.apac.claims.policy.service.PolicyService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Lets a claimant see which policies (and perils) they can claim against in this region. */
@RestController
public class PolicyController {

    private final PolicyService policies;

    public PolicyController(PolicyService policies) {
        this.policies = policies;
    }

    @GetMapping("/api/policies/mine")
    public List<PolicyView> myPolicies(Actor actor) {
        actor.requireRole(Role.CLAIMANT);
        return policies.policiesOf(actor.id()).stream().map(PolicyView::of).toList();
    }

    public record CoverageView(Peril peril, BigDecimal limit, BigDecimal excess) {
    }

    public record PolicyView(String policyNumber, LineOfBusiness lineOfBusiness, PolicyStatus status,
                             LocalDate effectiveFrom, LocalDate effectiveTo, String currency,
                             List<CoverageView> coverages) {

        static PolicyView of(PolicySnapshot p) {
            return new PolicyView(p.policyNumber(), p.lineOfBusiness(), p.status(), p.effectiveFrom(),
                    p.effectiveTo(), p.currency(), p.coverages().stream()
                    .map(c -> new CoverageView(c.peril(), c.limit(), c.excess())).toList());
        }
    }
}
