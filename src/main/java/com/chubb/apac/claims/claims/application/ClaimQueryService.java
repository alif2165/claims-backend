package com.chubb.apac.claims.claims.application;

import com.chubb.apac.claims.claims.api.ClaimViews.ClaimDetail;
import com.chubb.apac.claims.claims.api.ClaimViews.ClaimSummary;
import com.chubb.apac.claims.claims.domain.Claim;
import com.chubb.apac.claims.claims.domain.ClaimStatus;
import com.chubb.apac.claims.claims.persistence.ClaimRepository;
import com.chubb.apac.claims.common.Actor;
import com.chubb.apac.claims.common.Role;
import com.chubb.apac.claims.common.error.ForbiddenException;
import com.chubb.apac.claims.common.error.NotFoundException;
import com.chubb.apac.claims.reference.StaffMember;
import com.chubb.apac.claims.reference.StaffMemberRepository;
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
    private final StaffMemberRepository staff;

    public ClaimQueryService(ClaimRepository claims, StaffMemberRepository staff) {
        this.claims = claims;
        this.staff = staff;
    }

    /** Claimants may only see their own claims; staff may see any claim. */
    public ClaimDetail getClaim(Actor actor, UUID claimId) {
        Claim claim = claims.findById(claimId)
                .orElseThrow(() -> new NotFoundException("Claim " + claimId + " not found"));
        if (actor.role() == Role.CLAIMANT && !claim.isOwnedBy(actor.id())) {
            // 404 rather than 403 so claimants can't probe which claim ids exist.
            throw new NotFoundException("Claim " + claimId + " not found");
        }
        return ClaimDetail.of(claim, actor.isStaff());
    }

    public List<ClaimSummary> claimsOfClaimant(Actor actor) {
        actor.requireRole(Role.CLAIMANT);
        return claims.findByClaimantIdOrderByReportedAtDesc(actor.id()).stream().map(ClaimSummary::of).toList();
    }

    /** Unassigned claims for the handler's team, oldest first (FIFO pick-up). */
    public Page<ClaimSummary> queue(Actor actor, Pageable pageable) {
        StaffMember handler = requireStaff(actor, Role.HANDLER);
        return claims.findByTeamIdAndStatusOrderByReportedAtAsc(handler.getTeamId(), ClaimStatus.SUBMITTED, pageable)
                .map(ClaimSummary::of);
    }

    public List<ClaimSummary> myOpenClaims(Actor actor) {
        StaffMember handler = requireStaff(actor, Role.HANDLER);
        return claims.findByAssignedHandlerIdAndStatusInOrderByReportedAtAsc(handler.getId(),
                        EnumSet.of(ClaimStatus.IN_REVIEW, ClaimStatus.AWAITING_INFORMATION))
                .stream().map(ClaimSummary::of).toList();
    }

    private StaffMember requireStaff(Actor actor, Role role) {
        actor.requireRole(role);
        return staff.findById(actor.id())
                .filter(s -> s.getRole() == role)
                .orElseThrow(() -> new ForbiddenException("Unknown " + role.name().toLowerCase() + " " + actor.id()));
    }
}
