package com.chubb.apac.claims.workload.service;

import com.chubb.apac.claims.claims.domain.ClaimStatus;
import com.chubb.apac.claims.common.Actor;
import com.chubb.apac.claims.common.Role;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import com.chubb.apac.claims.common.error.ForbiddenException;
import com.chubb.apac.claims.reference.configuration.ClaimsProperties;
import com.chubb.apac.claims.reference.domain.StaffMember;
import com.chubb.apac.claims.reference.service.StaffDirectory;
import com.chubb.apac.claims.workload.dto.WorkloadViews.Exposure;
import com.chubb.apac.claims.workload.dto.WorkloadViews.ExposureLine;
import com.chubb.apac.claims.workload.dto.WorkloadViews.HandlerPerformance;
import com.chubb.apac.claims.workload.dto.WorkloadViews.HandlerWorkload;
import com.chubb.apac.claims.workload.dto.WorkloadViews.TeamPerformance;
import com.chubb.apac.claims.workload.dto.WorkloadViews.TeamWorkload;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Manager read side: aggregates straight off the claims tables in SQL (agreed
 * option Q3b). Strongly consistent, no extra moving parts; the cost is that this
 * module is coupled to the claims schema, and heavy dashboards would load the
 * write DB. Next step at scale: a Kafka-fed projection or a read replica.
 */
@Service
@Transactional(readOnly = true)
public class WorkloadQueryService {

    /** Whitelist: user input never reaches the SQL text, only these column names. */
    private static final Map<String, String> GROUP_BY_COLUMNS = Map.of(
            "market", "market",
            "lineOfBusiness", "line_of_business",
            "team", "team_id");

    private static final List<String> OPEN_STATUSES = ClaimStatus.openStatuses().stream().map(Enum::name).toList();

    private final NamedParameterJdbcTemplate jdbc;
    private final StaffDirectory staff;
    private final ClaimsProperties properties;
    private final Clock clock;

    public WorkloadQueryService(NamedParameterJdbcTemplate jdbc, StaffDirectory staff, ClaimsProperties properties,
                                Clock clock) {
        this.jdbc = jdbc;
        this.staff = staff;
        this.properties = properties;
        this.clock = clock;
    }

    public TeamWorkload teamWorkload(Actor actor, String teamId) {
        requireManagerOf(actor, teamId);
        var params = new MapSqlParameterSource("teamId", teamId).addValue("open", OPEN_STATUSES);

        Map<String, Long> byStatus = new LinkedHashMap<>();
        jdbc.query("""
                SELECT status, count(*) AS n FROM claim
                WHERE team_id = :teamId GROUP BY status ORDER BY status
                """, params, rs -> {
            byStatus.put(rs.getString("status"), rs.getLong("n"));
        });

        Timestamp oldest = jdbc.queryForObject("""
                SELECT min(reported_at) FROM claim WHERE team_id = :teamId AND status = 'SUBMITTED'
                """, params, Timestamp.class);

        List<HandlerWorkload> handlers = jdbc.query("""
                SELECT s.id, s.name,
                       count(c.id) FILTER (WHERE c.status = 'IN_REVIEW')            AS in_review,
                       count(c.id) FILTER (WHERE c.status = 'AWAITING_INFORMATION') AS awaiting
                FROM staff_member s
                LEFT JOIN claim c ON c.assigned_handler_id = s.id AND c.status IN (:open)
                WHERE s.team_id = :teamId AND s.role = 'HANDLER'
                GROUP BY s.id, s.name ORDER BY s.id
                """, params, (rs, i) -> new HandlerWorkload(rs.getString("id"), rs.getString("name"),
                rs.getLong("in_review"), rs.getLong("awaiting")));

        return new TeamWorkload(teamId, byStatus, byStatus.getOrDefault("SUBMITTED", 0L),
                oldest == null ? null : oldest.toInstant(), handlers);
    }

    public TeamPerformance teamPerformance(Actor actor, String teamId, Instant from, Instant to) {
        requireManagerOf(actor, teamId);
        if (!from.isBefore(to)) {
            throw new BusinessRuleException("'from' must be before 'to'");
        }
        var params = new MapSqlParameterSource("teamId", teamId)
                .addValue("from", Timestamp.from(from))
                .addValue("to", Timestamp.from(to));

        List<HandlerPerformance> handlers = jdbc.query("""
                SELECT s.id, s.name,
                       count(c.id) FILTER (WHERE c.status = 'SETTLED')  AS settled,
                       count(c.id) FILTER (WHERE c.status = 'REJECTED') AS rejected,
                       round(avg(extract(EPOCH FROM c.decided_at - c.reported_at)) / 3600, 2)::float8 AS avg_report_to_decision,
                       round(avg(extract(EPOCH FROM c.decided_at - c.assigned_at)) / 3600, 2)::float8 AS avg_pickup_to_decision
                FROM staff_member s
                LEFT JOIN claim c ON c.assigned_handler_id = s.id
                                 AND c.status IN ('SETTLED', 'REJECTED')
                                 AND c.decided_at >= :from AND c.decided_at < :to
                WHERE s.team_id = :teamId AND s.role = 'HANDLER'
                GROUP BY s.id, s.name ORDER BY s.id
                """, params, (rs, i) -> new HandlerPerformance(rs.getString("id"), rs.getString("name"),
                rs.getLong("settled"), rs.getLong("rejected"),
                rs.getObject("avg_report_to_decision", Double.class),
                rs.getObject("avg_pickup_to_decision", Double.class)));

        return new TeamPerformance(teamId, from, to, handlers);
    }

    /** Region-wide outstanding liability (this deployment's region): sum of reserves on open claims. */
    public Exposure exposure(Actor actor, String groupBy) {
        requireManager(actor);
        String column = GROUP_BY_COLUMNS.get(groupBy);
        if (column == null) {
            throw new BusinessRuleException("groupBy must be one of " + GROUP_BY_COLUMNS.keySet());
        }
        List<ExposureLine> lines = jdbc.query("""
                SELECT %s AS grp, currency,
                       count(*)                                     AS open_claims,
                       sum(current_reserve)                         AS total_reserve,
                       count(*) FILTER (WHERE current_reserve = 0)  AS unreserved
                FROM claim
                WHERE status IN (:open) AND market = :region
                GROUP BY %s, currency ORDER BY grp, currency
                """.formatted(column, column),
                new MapSqlParameterSource("open", OPEN_STATUSES).addValue("region", properties.region()),
                (rs, i) -> new ExposureLine(rs.getString("grp"), rs.getString("currency"), rs.getLong("open_claims"),
                        rs.getBigDecimal("total_reserve"), rs.getLong("unreserved")));
        return new Exposure(groupBy, clock.instant(), lines);
    }

    private StaffMember requireManager(Actor actor) {
        return staff.require(actor, Role.MANAGER);
    }

    /** Managers see their own team's workload and performance. */
    private void requireManagerOf(Actor actor, String teamId) {
        StaffMember manager = requireManager(actor);
        if (!manager.getTeamId().equals(teamId)) {
            throw new ForbiddenException("Manager " + actor.id() + " does not manage team " + teamId);
        }
    }
}
