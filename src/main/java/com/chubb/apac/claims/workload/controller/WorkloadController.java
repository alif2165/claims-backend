package com.chubb.apac.claims.workload.controller;

import com.chubb.apac.claims.common.Actor;
import com.chubb.apac.claims.workload.dto.WorkloadViews.Exposure;
import com.chubb.apac.claims.workload.dto.WorkloadViews.TeamPerformance;
import com.chubb.apac.claims.workload.dto.WorkloadViews.TeamWorkload;
import com.chubb.apac.claims.workload.service.WorkloadQueryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** Manager endpoints: team workload, team performance, outstanding liability exposure. */
@RestController
public class WorkloadController {

    private final WorkloadQueryService queries;
    private final Clock clock;

    public WorkloadController(WorkloadQueryService queries, Clock clock) {
        this.queries = queries;
        this.clock = clock;
    }

    @GetMapping("/api/teams/{teamId}/workload")
    public TeamWorkload workload(Actor actor, @PathVariable String teamId) {
        return queries.teamWorkload(actor, teamId);
    }

    /** Defaults to the last 30 days. */
    @GetMapping("/api/teams/{teamId}/performance")
    public TeamPerformance performance(Actor actor, @PathVariable String teamId,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        Instant end = to != null ? to : clock.instant();
        Instant start = from != null ? from : end.minus(Duration.ofDays(30));
        return queries.teamPerformance(actor, teamId, start, end);
    }

    @GetMapping("/api/exposure")
    public Exposure exposure(Actor actor, @RequestParam(defaultValue = "market") String groupBy) {
        return queries.exposure(actor, groupBy);
    }
}
