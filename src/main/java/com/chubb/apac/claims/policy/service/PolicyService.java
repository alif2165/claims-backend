package com.chubb.apac.claims.policy.service;

import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import com.chubb.apac.claims.policy.domain.Peril;
import com.chubb.apac.claims.policy.domain.PolicySnapshot;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

/**
 * The Policy & Coverage module's API to the rest of the app. In a split deployment this
 * becomes a synchronous REST call to the policy system: reporting a claim needs the answer now.
 *
 * Policies are read through {@link PolicyCache} (Redis, cache-aside), not straight from Postgres.
 * No transaction here: a cache hit never touches the database, and a miss uses the repository's own.
 */
@Service
public class PolicyService {

    private final PolicyCache cache;

    public PolicyService(PolicyCache cache) {
        this.cache = cache;
    }

    /**
     * Finds the policy a new claim falls under. The customer only says what happened (line of
     * business, peril, date); the policy number is optional and only needed to choose between
     * several policies that would all cover the incident.
     *
     * Hard failures (422): the peril doesn't fit the line of business, the customer has no policy
     * of that line in this region, a given policy number isn't one of theirs in this region or is
     * another line, or the incident is covered by more than one policy and no number was given.
     * Everything softer (cancelled, outside period, peril not on the policy) is recorded on the claim.
     */
    public PolicySnapshot resolveForClaim(String claimantId, String region, LineOfBusiness lineOfBusiness,
                                          Peril peril, LocalDate incidentDate, String policyNumber) {
        if (!peril.appliesTo(lineOfBusiness)) {
            throw new BusinessRuleException(peril + " is not a valid peril for " + lineOfBusiness);
        }
        List<PolicySnapshot> held = cache.policiesOf(claimantId);
        if (policyNumber != null && !policyNumber.isBlank()) {
            // Looked up among the claimant's own policies only: an unknown number, someone else's
            // policy and another region's policy all get the same answer, so numbers can't be probed.
            PolicySnapshot policy = held.stream()
                    .filter(p -> p.policyNumber().equals(policyNumber))
                    .findFirst()
                    .orElseThrow(() -> new BusinessRuleException("Policy " + policyNumber
                            + " not found for this claimant in " + region));
            if (policy.lineOfBusiness() != lineOfBusiness) {
                throw new BusinessRuleException("Policy " + policyNumber + " is a " + policy.lineOfBusiness()
                        + " policy, not " + lineOfBusiness);
            }
            return policy;
        }
        List<PolicySnapshot> candidates = held.stream()
                .filter(p -> p.lineOfBusiness() == lineOfBusiness)
                .toList();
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
    static PolicySnapshot choose(List<PolicySnapshot> candidates, Peril peril, LocalDate incidentDate) {
        List<PolicySnapshot> covering = candidates.stream()
                .filter(p -> p.checkCoverage(peril, incidentDate).covered())
                .toList();
        if (covering.size() == 1) {
            return covering.get(0);
        }
        if (covering.size() > 1) {
            throw new BusinessRuleException("More than one policy covers this incident ("
                    + String.join(", ", covering.stream().map(PolicySnapshot::policyNumber).sorted().toList())
                    + "); send policyNumber to choose");
        }
        return candidates.stream()
                .min(Comparator.<PolicySnapshot>comparingInt(p -> p.checkCoverage(peril, incidentDate).issues().size())
                        .thenComparing(PolicySnapshot::effectiveFrom, Comparator.reverseOrder()))
                .orElseThrow();
    }

    /** The claimant's policies in this deployment's region. */
    public List<PolicySnapshot> policiesOf(String holderId) {
        return cache.policiesOf(holderId);
    }
}
