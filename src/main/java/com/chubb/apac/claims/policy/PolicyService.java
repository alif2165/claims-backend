package com.chubb.apac.claims.policy;

import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

/**
 * The Policy & Coverage module's API to the rest of the app. In a split deployment this
 * becomes a synchronous REST call to the policy system: reporting a claim needs the answer now.
 */
@Service
@Transactional(readOnly = true)
public class PolicyService {

    private final PolicyRepository policies;

    public PolicyService(PolicyRepository policies) {
        this.policies = policies;
    }

    /**
     * Finds the policy a new claim falls under. The customer only says what happened (line of
     * business, peril, date); the policy number is optional and only needed to choose between
     * several policies that would all cover the incident.
     *
     * Hard failures (422): the peril doesn't fit the line of business, the customer has no policy
     * of that line in this region, a given policy number isn't theirs or is another line, or the
     * incident is covered by more than one policy and no number was given. Everything softer
     * (cancelled, outside period, peril not on the policy) is recorded on the claim instead.
     */
    public Policy resolveForClaim(String claimantId, String region, LineOfBusiness lineOfBusiness, Peril peril,
                                  LocalDate incidentDate, String policyNumber) {
        if (!peril.appliesTo(lineOfBusiness)) {
            throw new BusinessRuleException(peril + " is not a valid peril for " + lineOfBusiness);
        }
        if (policyNumber != null && !policyNumber.isBlank()) {
            Policy policy = requireClaimablePolicy(policyNumber, claimantId, region, peril);
            if (policy.getLineOfBusiness() != lineOfBusiness) {
                throw new BusinessRuleException("Policy " + policyNumber + " is a " + policy.getLineOfBusiness()
                        + " policy, not " + lineOfBusiness);
            }
            return policy;
        }
        List<Policy> candidates = policies.findByHolderIdAndMarketAndLineOfBusiness(claimantId, region,
                lineOfBusiness);
        if (candidates.isEmpty()) {
            throw new BusinessRuleException("No " + lineOfBusiness + " policy found for this claimant in " + region);
        }
        return choose(candidates, peril, incidentDate);
    }

    /**
     * Pick the policy for this incident:
     * 1. exactly one policy covers it -> that one;
     * 2. several cover it -> ambiguous, the claimant must say which (422);
     * 3. none covers it -> the closest match (fewest coverage issues, then the most recent
     *    start date), so the claim is recorded against it as NOT_COVERED and a handler can decline it.
     */
    static Policy choose(List<Policy> candidates, Peril peril, LocalDate incidentDate) {
        List<Policy> covering = candidates.stream()
                .filter(p -> p.checkCoverage(peril, incidentDate).covered())
                .toList();
        if (covering.size() == 1) {
            return covering.get(0);
        }
        if (covering.size() > 1) {
            throw new BusinessRuleException("More than one policy covers this incident ("
                    + String.join(", ", covering.stream().map(Policy::getPolicyNumber).sorted().toList())
                    + "); send policyNumber to choose");
        }
        return candidates.stream()
                .min(Comparator.<Policy>comparingInt(p -> p.checkCoverage(peril, incidentDate).issues().size())
                        .thenComparing(Policy::getEffectiveFrom, Comparator.reverseOrder()))
                .orElseThrow();
    }

    /** Explicit policy number: it must exist, be this region's, belong to the claimant and fit the peril. */
    public Policy requireClaimablePolicy(String policyNumber, String claimantId, String region, Peril peril) {
        Policy policy = policies.findByPolicyNumber(policyNumber)
                .orElseThrow(() -> new BusinessRuleException("Policy " + policyNumber + " not found"));
        if (!policy.getMarket().equals(region)) {
            throw new BusinessRuleException("Policy " + policyNumber + " is a " + policy.getMarket()
                    + " policy; this deployment serves " + region);
        }
        if (!policy.isHeldBy(claimantId)) {
            throw new BusinessRuleException("Policy " + policyNumber + " is not held by this claimant");
        }
        if (!peril.appliesTo(policy.getLineOfBusiness())) {
            throw new BusinessRuleException(peril + " is not a valid peril for a "
                    + policy.getLineOfBusiness() + " policy");
        }
        return policy;
    }

    public List<Policy> policiesOf(String holderId, String region) {
        return policies.findByHolderIdAndMarketOrderByPolicyNumber(holderId, region);
    }
}
