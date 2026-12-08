package com.chubb.apac.claims.policy;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PolicyRepository extends JpaRepository<Policy, UUID> {

    @EntityGraph(attributePaths = "coverages")
    Optional<Policy> findByPolicyNumber(String policyNumber);

    @EntityGraph(attributePaths = "coverages")
    List<Policy> findByHolderIdAndMarketOrderByPolicyNumber(String holderId, String market);
}
