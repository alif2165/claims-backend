package com.chubb.apac.claims.claims.application;

import com.chubb.apac.claims.claims.api.ClaimRequests.ReportClaim;
import com.chubb.apac.claims.claims.domain.Claim;
import com.chubb.apac.claims.claims.domain.Claimant;
import com.chubb.apac.claims.claims.domain.InformationRequest;
import com.chubb.apac.claims.claims.persistence.ClaimRepository;
import com.chubb.apac.claims.claims.persistence.ClaimantRepository;
import com.chubb.apac.claims.common.Actor;
import com.chubb.apac.claims.common.Role;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import com.chubb.apac.claims.common.error.ForbiddenException;
import com.chubb.apac.claims.common.error.NotFoundException;
import com.chubb.apac.claims.reference.ClaimsProperties;
import com.chubb.apac.claims.reference.StaffMember;
import com.chubb.apac.claims.reference.StaffMemberRepository;
import com.chubb.apac.claims.reference.Team;
import com.chubb.apac.claims.reference.TeamRepository;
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
    private final StaffMemberRepository staff;
    private final ClaimsProperties properties;
    private final Clock clock;

    public ClaimCommandService(ClaimRepository claims, ClaimantRepository claimants, TeamRepository teams,
                               StaffMemberRepository staff, ClaimsProperties properties, Clock clock) {
        this.claims = claims;
        this.claimants = claimants;
        this.teams = teams;
        this.staff = staff;
        this.properties = properties;
        this.clock = clock;
    }

    public Claim report(Actor actor, ReportClaim request) {
        actor.requireRole(Role.CLAIMANT);
        if (!properties.supportsMarket(request.market())) {
            throw new BusinessRuleException("Unsupported market " + request.market()
                    + "; supported: " + properties.markets());
        }
        // Routing: the team that owns this market + line of business gets the claim in its queue.
        Team team = teams.findByMarketAndLineOfBusiness(request.market(), request.lineOfBusiness())
                .orElseThrow(() -> new BusinessRuleException("No claims team configured for "
                        + request.market() + " " + request.lineOfBusiness()));
        Instant now = clock.instant();
        if (!claimants.existsById(actor.id())) {
            var contact = request.claimant();
            claimants.save(new Claimant(actor.id(), contact.name(), contact.email(), contact.phone(), now));
        }
        Claim claim = Claim.report(nextClaimNumber(request.market(), now), actor.id(), request.policyNumber(),
                request.market(), request.lineOfBusiness(), request.incidentDate(), request.incidentDescription(),
                request.incidentDetails(), request.currency(), team.getId(), now);
        return claims.save(claim);
    }

    public Claim assign(Actor actor, UUID claimId) {
        StaffMember handler = requireHandler(actor);
        Claim claim = load(claimId);
        claim.assignTo(handler.getId(), handler.getTeamId(), clock.instant());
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

    public Claim settle(Actor actor, UUID claimId, BigDecimal amount, String note) {
        StaffMember handler = requireHandler(actor);
        Claim claim = load(claimId);
        claim.settle(handler.getId(), amount, note, clock.instant());
        return claims.save(claim);
    }

    public Claim reject(Actor actor, UUID claimId, String reason) {
        StaffMember handler = requireHandler(actor);
        Claim claim = load(claimId);
        claim.reject(handler.getId(), reason, clock.instant());
        return claims.save(claim);
    }

    private Claim load(UUID claimId) {
        return claims.findById(claimId).orElseThrow(() -> new NotFoundException("Claim " + claimId + " not found"));
    }

    /** Header says HANDLER; the id must also be a real handler so we know their team. */
    private StaffMember requireHandler(Actor actor) {
        actor.requireRole(Role.HANDLER);
        return staff.findById(actor.id())
                .filter(s -> s.getRole() == Role.HANDLER)
                .orElseThrow(() -> new ForbiddenException("Unknown handler " + actor.id()));
    }

    /** Human-friendly, unique: CLM-SG-2026-000042. Sequence is global so numbers never collide. */
    private String nextClaimNumber(String market, Instant now) {
        return "CLM-%s-%d-%06d".formatted(market, Year.from(now.atZone(ZoneOffset.UTC)).getValue(),
                claims.nextClaimSequence());
    }
}
