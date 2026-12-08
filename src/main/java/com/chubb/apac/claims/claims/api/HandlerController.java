package com.chubb.apac.claims.claims.api;

import com.chubb.apac.claims.claims.api.ClaimRequests.Reassign;
import com.chubb.apac.claims.claims.api.ClaimRequests.Reject;
import com.chubb.apac.claims.claims.api.ClaimRequests.RequestInformation;
import com.chubb.apac.claims.claims.api.ClaimRequests.SetReserve;
import com.chubb.apac.claims.claims.api.ClaimRequests.Settle;
import com.chubb.apac.claims.claims.api.ClaimViews.ClaimSummary;
import com.chubb.apac.claims.claims.api.ClaimViews.InformationRequestView;
import com.chubb.apac.claims.claims.application.ClaimCommandService;
import com.chubb.apac.claims.claims.application.ClaimQueryService;
import com.chubb.apac.claims.common.Actor;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Claims-handler endpoints. Commands are explicit actions (POST /assign, /settle)
 * rather than PATCH status=..., so each maps to one business operation with its own rules.
 */
@RestController
public class HandlerController {

    private final ClaimCommandService commands;
    private final ClaimQueryService queries;

    public HandlerController(ClaimCommandService commands, ClaimQueryService queries) {
        this.commands = commands;
        this.queries = queries;
    }

    @GetMapping("/api/handler/queue")
    public Page<ClaimSummary> queue(Actor actor, @PageableDefault(size = 20) Pageable pageable) {
        return queries.queue(actor, pageable);
    }

    @GetMapping("/api/handler/claims")
    public Page<ClaimSummary> myClaims(Actor actor, @PageableDefault(size = 20) Pageable pageable) {
        return queries.myOpenClaims(actor, pageable);
    }

    @PostMapping("/api/claims/{claimId}/assign")
    public ClaimSummary pickUp(Actor actor, @PathVariable UUID claimId) {
        return ClaimSummary.of(commands.assign(actor, claimId));
    }

    /** Manager-only: move a claim to another handler in the team (e.g. the current one is away). */
    @PostMapping("/api/claims/{claimId}/reassign")
    public ClaimSummary reassign(Actor actor, @PathVariable UUID claimId, @Valid @RequestBody Reassign body) {
        return ClaimSummary.of(commands.reassign(actor, claimId, body.handlerId(), body.reason()));
    }

    @PostMapping("/api/claims/{claimId}/information-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public InformationRequestView requestInformation(Actor actor, @PathVariable UUID claimId,
                                                     @Valid @RequestBody RequestInformation body) {
        return InformationRequestView.of(commands.requestInformation(actor, claimId, body.question()));
    }

    @PutMapping("/api/claims/{claimId}/reserve")
    public ClaimSummary setReserve(Actor actor, @PathVariable UUID claimId, @Valid @RequestBody SetReserve body) {
        return ClaimSummary.of(commands.setReserve(actor, claimId, body.amount(), body.reason()));
    }

    @PostMapping("/api/claims/{claimId}/settle")
    public ClaimSummary settle(Actor actor, @PathVariable UUID claimId, @Valid @RequestBody Settle body) {
        return ClaimSummary.of(commands.settle(actor, claimId, body.assessedLoss(), body.note()));
    }

    @PostMapping("/api/claims/{claimId}/reject")
    public ClaimSummary reject(Actor actor, @PathVariable UUID claimId, @Valid @RequestBody Reject body) {
        return ClaimSummary.of(commands.reject(actor, claimId, body.reasonCode(), body.reason()));
    }
}
