package com.chubb.apac.claims.claims.api;

import com.chubb.apac.claims.claims.api.ClaimRequests.ProvideInformation;
import com.chubb.apac.claims.claims.api.ClaimRequests.ReportClaim;
import com.chubb.apac.claims.claims.api.ClaimRequests.Withdraw;
import com.chubb.apac.claims.claims.api.ClaimViews.ClaimDetail;
import com.chubb.apac.claims.claims.api.ClaimViews.ClaimSummary;
import com.chubb.apac.claims.claims.application.ClaimCommandService;
import com.chubb.apac.claims.claims.application.ClaimQueryService;
import com.chubb.apac.claims.claims.domain.Claim;
import com.chubb.apac.claims.common.Actor;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

/** Claimant-facing endpoints: report, track, answer information requests. */
@RestController
@RequestMapping("/api/claims")
public class ClaimantController {

    private final ClaimCommandService commands;
    private final ClaimQueryService queries;

    public ClaimantController(ClaimCommandService commands, ClaimQueryService queries) {
        this.commands = commands;
        this.queries = queries;
    }

    @PostMapping
    public ResponseEntity<ClaimSummary> report(Actor actor, @Valid @RequestBody ReportClaim request) {
        Claim claim = commands.report(actor, request);
        return ResponseEntity.created(URI.create("/api/claims/" + claim.getId())).body(ClaimSummary.of(claim));
    }

    @GetMapping("/mine")
    public List<ClaimSummary> myClaims(Actor actor) {
        return queries.claimsOfClaimant(actor);
    }

    /** Tracking view for claimants; also used by staff (who additionally see reserve and handler). */
    @GetMapping("/{claimId}")
    public ClaimDetail get(Actor actor, @PathVariable UUID claimId) {
        return queries.getClaim(actor, claimId);
    }

    @PostMapping("/{claimId}/withdraw")
    public ClaimSummary withdraw(Actor actor, @PathVariable UUID claimId,
                                 @Valid @RequestBody(required = false) Withdraw body) {
        return ClaimSummary.of(commands.withdraw(actor, claimId, body == null ? null : body.reason()));
    }

    @PostMapping("/{claimId}/information-requests/{requestId}/response")
    public ClaimSummary provideInformation(Actor actor, @PathVariable UUID claimId, @PathVariable UUID requestId,
                                           @Valid @RequestBody ProvideInformation body) {
        return ClaimSummary.of(commands.provideInformation(actor, claimId, requestId, body.response()));
    }
}
