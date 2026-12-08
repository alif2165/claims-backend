package com.chubb.apac.claims.claims.service;

import com.chubb.apac.claims.claims.domain.Claim;
import com.chubb.apac.claims.claims.domain.Claimant;
import com.chubb.apac.claims.claims.domain.InformationRequest;
import com.chubb.apac.claims.claims.domain.RejectionReason;
import com.chubb.apac.claims.claims.dto.ClaimRequests.ReportClaim;
import com.chubb.apac.claims.claims.repository.ClaimRepository;
import com.chubb.apac.claims.claims.repository.ClaimantRepository;
import com.chubb.apac.claims.common.Actor;
import com.chubb.apac.claims.common.Role;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import com.chubb.apac.claims.common.error.NotFoundException;
import com.chubb.apac.claims.policy.domain.CoverageCheck;
import com.chubb.apac.claims.policy.domain.PolicySnapshot;
import com.chubb.apac.claims.policy.service.PolicyService;
import com.chubb.apac.claims.reference.configuration.ClaimsProperties;
import com.chubb.apac.claims.reference.domain.StaffMember;
import com.chubb.apac.claims.reference.domain.Team;
import com.chubb.apac.claims.reference.repository.TeamRepository;
import com.chubb.apac.claims.reference.service.StaffDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.Year;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Write side. Each method is one transaction: load the aggregate, check who is
 * calling, call the aggregate, save. Business rules stay in {@link Claim}.
 */
@Service
@Transactional
public class ClaimCommandService {

    private final ClaimRepository claims;
    private final ClaimantRepository claimants;
    private final TeamRepository teams;
    private final StaffDirectory staffDirectory;
    private final PolicyService policies;
    private final ClaimsProperties properties;
    private final Clock clock;

    public ClaimCommandService(ClaimRepository claims, ClaimantRepository claimants, TeamRepository teams,
                               StaffDirectory staffDirectory, PolicyService policies, ClaimsProperties properties,
                               Clock clock) {
        this.claims = claims;
        this.claimants = claimants;
        this.teams = teams;
        this.staffDirectory = staffDirectory;
        this.policies = policies;
        this.properties = properties;
        this.clock = clock;
    }

    public Claim report(Actor actor, ReportClaim request) {
        actor.requireRole(Role.CLAIMANT);
        String region = properties.region();
        PolicySnapshot policy = policies.resolveForClaim(actor.id(), region, request.lineOfBusiness(),
                request.peril(), request.incidentDate(), request.policyNumber());
        // Routing: within this region, the team for the line of business gets the claim.
        Team team = teams.findByMarketAndLineOfBusiness(region, policy.lineOfBusiness())
                .orElseThrow(() -> new BusinessRuleException("No claims team configured for "
                        + region + " " + policy.lineOfBusiness()));
        Instant now = clock.instant();
        if (!claimants.existsById(actor.id())) {
            var contact = request.claimant();
            claimants.save(new Claimant(actor.id(), contact.name(), contact.email(), contact.phone(), now));
        }
        CoverageCheck coverage = policy.checkCoverage(request.peril(), request.incidentDate());
        Claim claim = Claim.report(nextClaimNumber(region, now), actor.id(), policy.policyNumber(),
                policy.id(), region, policy.lineOfBusiness(), request.peril(), coverage,
                request.incidentDate(), request.incidentDescription(), request.incidentDetails(),
                policy.currency(), team.getId(), now);
        return claims.save(claim);
    }

    public Claim assign(Actor actor, UUID claimId) {
        StaffMember handler = requireHandler(actor);
        Claim claim = load(claimId);
        claim.assignTo(handler.getId(), handler.getTeamId(), clock.instant());
        return claims.save(claim);
    }

    public Claim reassign(Actor actor, UUID claimId, String handlerId, String reason) {
        StaffMember manager = staffDirectory.require(actor, Role.MANAGER);
        StaffMember handler = staffDirectory.requireHandler(handlerId);
        Claim claim = load(claimId);
        claim.reassign(manager.getId(), manager.getTeamId(), handler.getId(), handler.getTeamId(), reason,
                clock.instant());
        return claims.save(claim);
    }

    public Claim withdraw(Actor actor, UUID claimId, String reason) {
        actor.requireRole(Role.CLAIMANT);
        Claim claim = load(claimId);
        claim.withdraw(actor.id(), reason, clock.instant());
        return claims.save(claim);
    }

    public InformationRequest requestInformation(Actor actor, UUID claimId, String question) {
        StaffMember handler = requireHandler(actor);
        Claim claim = load(claimId);
        InformationRequest request = claim.requestInformation(handler.getId(), question, clock.instant());
        claims.save(claim);
        return request;
    }

    public Claim provideInformation(Actor actor, UUID claimId, UUID requestId, String response) {
        actor.requireRole(Role.CLAIMANT);
        Claim claim = load(claimId);
        claim.provideInformation(actor.id(), requestId, response, clock.instant());
        return claims.save(claim);
    }

    public Claim setReserve(Actor actor, UUID claimId, BigDecimal amount, String reason) {
        StaffMember handler = requireHandler(actor);
        Claim claim = load(claimId);
        claim.setReserve(handler.getId(), amount, reason, clock.instant());
        return claims.save(claim);
    }

    public Claim settle(Actor actor, UUID claimId, BigDecimal assessedLoss, String note) {
        StaffMember handler = requireHandler(actor);
        Claim claim = load(claimId);
        claim.settle(handler.getId(), assessedLoss, note, clock.instant());
        return claims.save(claim);
    }

    public Claim reject(Actor actor, UUID claimId, RejectionReason reasonCode, String reason) {
        StaffMember handler = requireHandler(actor);
        Claim claim = load(claimId);
        claim.reject(handler.getId(), reasonCode, reason, clock.instant());
        return claims.save(claim);
    }

    private Claim load(UUID claimId) {
        return claims.findByIdAndMarket(claimId, properties.region())
                .orElseThrow(() -> new NotFoundException("Claim " + claimId + " not found"));
    }

    /** Header says HANDLER; must be a real handler in this region so we know their team. */
    private StaffMember requireHandler(Actor actor) {
        return staffDirectory.require(actor, Role.HANDLER);
    }

    /** Human-friendly, unique: CLM-SG-2026-000042. Sequence is global so numbers never collide. */
    private String nextClaimNumber(String market, Instant now) {
        return "CLM-%s-%d-%06d".formatted(market, Year.from(now.atZone(ZoneOffset.UTC)).getValue(),
                claims.nextClaimSequence());
    }
}
