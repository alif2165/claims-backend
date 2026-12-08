package com.chubb.apac.claims.claims.service;

import com.chubb.apac.claims.claims.domain.Claim;
import com.chubb.apac.claims.claims.domain.ClaimStatus;
import com.chubb.apac.claims.claims.dto.ClaimViews.ClaimDetail;
import com.chubb.apac.claims.claims.dto.ClaimViews.ClaimSummary;
import com.chubb.apac.claims.claims.repository.ClaimRepository;
import com.chubb.apac.claims.common.Actor;
import com.chubb.apac.claims.common.Role;
import com.chubb.apac.claims.common.error.ForbiddenException;
import com.chubb.apac.claims.common.error.NotFoundException;
import com.chubb.apac.claims.reference.configuration.ClaimsProperties;
import com.chubb.apac.claims.reference.domain.StaffMember;
import com.chubb.apac.claims.reference.service.StaffDirectory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * Read side for claimants and handlers. Reads the claim tables directly (strongly
 * consistent), so a handler never sees a stale queue when picking up work.
 */
@Service
@Transactional(readOnly = true)
public class ClaimQueryService {

    private final ClaimRepository claims;
    private final StaffDirectory staff;
    private final ClaimsProperties properties;

    public ClaimQueryService(ClaimRepository claims, StaffDirectory staff, ClaimsProperties properties) {
        this.claims = claims;
        this.staff = staff;
        this.properties = properties;
    }

    /**
     * Claimants may only see their own claims. Handlers and managers may only see claims of
     * their own team (need-to-know: claims carry personal and financial data).
     */
    public ClaimDetail getClaim(Actor actor, UUID claimId) {
        Claim claim = claims.findByIdAndMarket(claimId, properties.region())
                .orElseThrow(() -> new NotFoundException("Claim " + claimId + " not found"));
        if (actor.role() == Role.CLAIMANT && !claim.isOwnedBy(actor.id())) {
            // 404 rather than 403 so claimants can't probe which claim ids exist.
            throw new NotFoundException("Claim " + claimId + " not found");
        }
        if (actor.isStaff()) {
            StaffMember member = requireStaff(actor, actor.role());
            if (!member.getTeamId().equals(claim.getTeamId())) {
                throw new ForbiddenException("Claim " + claim.getClaimNumber() + " belongs to team "
                        + claim.getTeamId() + "; " + actor.id() + " is in " + member.getTeamId());
            }
        }
        return ClaimDetail.of(claim, actor.isStaff());
    }

    public List<ClaimSummary> claimsOfClaimant(Actor actor) {
        actor.requireRole(Role.CLAIMANT);
        return claims.findByClaimantIdAndMarketOrderByReportedAtDesc(actor.id(), properties.region()).stream()
                .map(ClaimSummary::of).toList();
    }

    /** Unassigned claims for the handler's team, oldest first (FIFO pick-up). */
    public Page<ClaimSummary> queue(Actor actor, Pageable pageable) {
        StaffMember handler = requireStaff(actor, Role.HANDLER);
        return claims.findByTeamIdAndStatusOrderByReportedAtAsc(handler.getTeamId(), ClaimStatus.SUBMITTED, pageable)
                .map(ClaimSummary::of);
    }

    /** The handler's open claims, oldest first, paged like the queue. */
    public Page<ClaimSummary> myOpenClaims(Actor actor, Pageable pageable) {
        StaffMember handler = requireStaff(actor, Role.HANDLER);
        return claims.findByAssignedHandlerIdAndStatusInOrderByReportedAtAsc(handler.getId(),
                        EnumSet.of(ClaimStatus.IN_REVIEW, ClaimStatus.AWAITING_INFORMATION), pageable)
                .map(ClaimSummary::of);
    }

    private StaffMember requireStaff(Actor actor, Role role) {
        return staff.require(actor, role);
    }
}
