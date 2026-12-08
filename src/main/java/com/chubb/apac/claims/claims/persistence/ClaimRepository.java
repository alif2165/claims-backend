package com.chubb.apac.claims.claims.persistence;

import com.chubb.apac.claims.claims.domain.Claim;
import com.chubb.apac.claims.claims.domain.ClaimStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ClaimRepository extends JpaRepository<Claim, UUID> {

    /** Handler queue. Served by ix_claim_team_status_reported. */
    Page<Claim> findByTeamIdAndStatusOrderByReportedAtAsc(String teamId, ClaimStatus status, Pageable pageable);

    /** Handler's own open claims. Served by ix_claim_handler_status. */
    Page<Claim> findByAssignedHandlerIdAndStatusInOrderByReportedAtAsc(String handlerId,
                                                                       Collection<ClaimStatus> statuses,
                                                                       Pageable pageable);

    /** Claimant tracking within this region. Served by ix_claim_claimant. */
    List<Claim> findByClaimantIdAndMarketOrderByReportedAtDesc(String claimantId, String market);

    /** Claims are only visible to the deployment of the region they belong to. */
    Optional<Claim> findByIdAndMarket(UUID id, String market);

    @Query(value = "SELECT nextval('claim_number_seq')", nativeQuery = true)
    long nextClaimSequence();
}
