package com.chubb.apac.claims.policy;

import com.chubb.apac.claims.common.Actor;
import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.common.Role;
import com.chubb.apac.claims.reference.ClaimsProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Lets a claimant see which policies (and perils) they can claim against in this region. */
@RestController
public class PolicyController {

    private final PolicyService policies;
    private final ClaimsProperties properties;

    public PolicyController(PolicyService policies, ClaimsProperties properties) {
        this.policies = policies;
        this.properties = properties;
    }

    @GetMapping("/api/policies/mine")
    public List<PolicyView> myPolicies(Actor actor) {
        actor.requireRole(Role.CLAIMANT);
        return policies.policiesOf(actor.id(), properties.region()).stream().map(PolicyView::of).toList();
    }

    public record CoverageView(Peril peril, BigDecimal limit, BigDecimal excess) {
    }

    public record PolicyView(String policyNumber, LineOfBusiness lineOfBusiness, PolicyStatus status,
                             LocalDate effectiveFrom, LocalDate effectiveTo, String currency,
                             List<CoverageView> coverages) {

        static PolicyView of(Policy p) {
            return new PolicyView(p.getPolicyNumber(), p.getLineOfBusiness(), p.getStatus(), p.getEffectiveFrom(),
                    p.getEffectiveTo(), p.getCurrency(), p.getCoverages().stream()
                    .map(c -> new CoverageView(c.getPeril(), c.getLimit(), c.getExcess())).toList());
        }
    }
}
