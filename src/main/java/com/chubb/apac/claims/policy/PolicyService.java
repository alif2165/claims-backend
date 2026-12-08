package com.chubb.apac.claims.policy;

import com.chubb.apac.claims.common.error.BusinessRuleException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
     * The hard checks at first notice of loss: the policy must exist, be this region's, belong
     * to the claimant, and be the kind of policy that can cover this peril. Everything softer
     * (cancelled, outside period, peril not on the policy) is recorded on the claim instead.
     */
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
