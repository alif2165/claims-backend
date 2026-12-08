package com.chubb.apac.claims;

import com.chubb.apac.claims.notifications.service.NotificationSender;
import com.chubb.apac.claims.policy.service.PolicyCache;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/**
 * End-to-end against real Postgres and Kafka (Testcontainers), deployed as the SG
 * region. Tests use different SG teams/claims so they don't interfere.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "claims.region=SG")
class ClaimsIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:3.9.1");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Autowired
    TestRestTemplate http;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate db;
    @Autowired
    PolicyCache policyCache;
    @Autowired
    StringRedisTemplate redisTemplate;
    @MockitoSpyBean
    NotificationSender notifications;

    @Test
    void claimGoesFromReportToSettlementWithAuditEventsAndNotification() throws Exception {
        String claimant = "it-claimant-" + UUID.randomUUID();
        String handler = "sg-motor-handler-1";
        String policy = givenPolicy(claimant, "MOTOR", "ACCIDENTAL_DAMAGE");

        // Claimant reports what happened; the backend finds their motor policy
        JsonNode reported = call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT",
                reportBody("MOTOR", "ACCIDENTAL_DAMAGE"), HttpStatus.CREATED);
        assertThat(reported.get("policyNumber").asText()).isEqualTo(policy);
        String claimId = reported.get("id").asText();
        String claimNumber = reported.get("claimNumber").asText();
        assertThat(claimNumber).startsWith("CLM-SG-");
        assertThat(reported.get("market").asText()).isEqualTo("SG");
        assertThat(reported.get("lineOfBusiness").asText()).isEqualTo("MOTOR");
        assertThat(reported.get("coverageVerdict").asText()).isEqualTo("COVERED");

        // It is in the team queue; handler picks it up
        JsonNode queue = call(HttpMethod.GET, "/api/handler/queue", handler, "HANDLER", null, HttpStatus.OK);
        assertThat(queue.get("content").findValuesAsText("id")).contains(claimId);
        call(HttpMethod.POST, "/api/claims/" + claimId + "/assign", handler, "HANDLER", null, HttpStatus.OK);

        // "My claims" is paged like the queue
        JsonNode mine = call(HttpMethod.GET, "/api/handler/claims?size=50", handler, "HANDLER", null, HttpStatus.OK);
        assertThat(mine.get("content").findValuesAsText("id")).contains(claimId);
        assertThat(mine.get("page").get("size").asInt()).isEqualTo(50);

        // Staff only see their own team's claims
        call(HttpMethod.GET, "/api/claims/" + claimId, "sg-motor-manager", "MANAGER", null, HttpStatus.OK);
        call(HttpMethod.GET, "/api/claims/" + claimId, "sg-property-handler-1", "HANDLER", null,
                HttpStatus.FORBIDDEN);
        call(HttpMethod.GET, "/api/claims/" + claimId, "sg-property-manager", "MANAGER", null,
                HttpStatus.FORBIDDEN);

        // Information round trip
        JsonNode request = call(HttpMethod.POST, "/api/claims/" + claimId + "/information-requests", handler, "HANDLER",
                Map.of("question", "Police report number?"), HttpStatus.CREATED);
        call(HttpMethod.POST, "/api/claims/" + claimId + "/information-requests/" + request.get("id").asText()
                + "/response", claimant, "CLAIMANT", Map.of("response", "PR-1"), HttpStatus.OK);

        // Reserve, then decision
        call(HttpMethod.PUT, "/api/claims/" + claimId + "/reserve", handler, "HANDLER",
                Map.of("amount", 5000, "reason", "Workshop estimate"), HttpStatus.OK);
        call(HttpMethod.POST, "/api/claims/" + claimId + "/settle", handler, "HANDLER",
                Map.of("assessedLoss", 4700, "note", "Invoice verified"), HttpStatus.OK);

        // Claimant sees the decision but not the internal reserve
        JsonNode view = call(HttpMethod.GET, "/api/claims/" + claimId, claimant, "CLAIMANT", null, HttpStatus.OK);
        assertThat(view.get("status").asText()).isEqualTo("SETTLED");
        assertThat(view.get("decision").get("assessedLoss").decimalValue()).isEqualByComparingTo("4700");
        assertThat(view.get("decision").get("excessApplied").decimalValue()).isEqualByComparingTo("500");
        assertThat(view.get("decision").get("settledAmount").decimalValue()).isEqualByComparingTo("4200");
        assertThat(view.has("currentReserve")).isFalse();
        assertThat(view.get("currency").asText()).isEqualTo("SGD");
        assertThat(view.get("timeline")).hasSize(5);

        // Someone else's claim is invisible
        call(HttpMethod.GET, "/api/claims/" + claimId, "someone-else", "CLAIMANT", null, HttpStatus.NOT_FOUND);

        // Audit trail persisted
        assertThat(db.queryForObject("SELECT count(*) FROM claim_status_history WHERE claim_id = ?::uuid",
                Integer.class, claimId)).isEqualTo(5);

        // Events on Kafka, in order (same key -> same partition)
        assertThat(eventTypesFor(claimId, 7)).containsExactly("ClaimReported", "ClaimAssigned",
                "InformationRequested", "InformationProvided", "ReserveChanged", "ReserveChanged", "ClaimSettled");

        // Notifications module consumed the decision
        verify(notifications, timeout(15_000)).send(eq(claimant), eq(claimNumber), contains("has been settled"));
    }

    @Test
    void onlyOneHandlerWinsAConcurrentPickUp() throws Exception {
        givenPolicy("it-claimant-race", "MOTOR", "THEFT");
        String claimId = call(HttpMethod.POST, "/api/claims", "it-claimant-race", "CLAIMANT",
                reportBody("MOTOR", "THEFT"), HttpStatus.CREATED).get("id").asText();

        CountDownLatch start = new CountDownLatch(1);
        List<Callable<HttpStatus>> pickUps = new ArrayList<>();
        for (String handler : List.of("sg-motor-handler-1", "sg-motor-handler-2")) {
            pickUps.add(() -> {
                start.await();
                return (HttpStatus) exchange(HttpMethod.POST, "/api/claims/" + claimId + "/assign", handler,
                        "HANDLER", null).getStatusCode();
            });
        }
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<HttpStatus>> results = pickUps.stream().map(pool::submit).toList();
            start.countDown();
            List<HttpStatus> statuses = new ArrayList<>();
            for (Future<HttpStatus> f : results) {
                statuses.add(f.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
        }
        assertThat(db.queryForObject("SELECT assigned_handler_id FROM claim WHERE id = ?::uuid", String.class,
                claimId)).startsWith("sg-motor-handler-");
    }

    @Test
    void managerSeesWorkloadAndOutstandingExposure() throws Exception {
        String handler = "sg-property-handler-1";
        String claimant = "it-claimant-property";
        givenPolicy(claimant, "PROPERTY", "FIRE");
        String reservedId = call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT",
                reportBody("PROPERTY", "FIRE"), HttpStatus.CREATED).get("id").asText();
        call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT", reportBody("PROPERTY", "FIRE"),
                HttpStatus.CREATED);
        call(HttpMethod.POST, "/api/claims/" + reservedId + "/assign", handler, "HANDLER", null, HttpStatus.OK);
        call(HttpMethod.PUT, "/api/claims/" + reservedId + "/reserve", handler, "HANDLER",
                Map.of("amount", 12000), HttpStatus.OK);

        JsonNode workload = call(HttpMethod.GET, "/api/teams/SG-PROPERTY/workload", "sg-property-manager", "MANAGER",
                null, HttpStatus.OK);
        assertThat(workload.get("unassigned").asLong()).isEqualTo(1);
        assertThat(workload.get("claimsByStatus").get("IN_REVIEW").asLong()).isEqualTo(1);

        JsonNode exposure = call(HttpMethod.GET, "/api/exposure?groupBy=team", "sg-property-manager", "MANAGER",
                null, HttpStatus.OK);
        JsonNode property = null;
        for (JsonNode line : exposure.get("lines")) {
            if (line.get("group").asText().equals("SG-PROPERTY")) {
                property = line;
            }
        }
        assertThat(property).isNotNull();
        assertThat(property.get("currency").asText()).isEqualTo("SGD");
        assertThat(property.get("openClaims").asLong()).isEqualTo(2);
        assertThat(property.get("totalReserve").decimalValue()).isEqualByComparingTo("12000");
        assertThat(property.get("unreservedClaims").asLong()).isEqualTo(1);

        // A manager cannot read another team's workload
        call(HttpMethod.GET, "/api/teams/SG-MOTOR/workload", "sg-property-manager", "MANAGER", null,
                HttpStatus.FORBIDDEN);
    }

    @Test
    void policyDecidesWhetherAClaimCanBeSettledOrMustBeRejected() throws Exception {
        String claimant = "it-cover-" + UUID.randomUUID().toString().substring(0, 8);
        String handler = "sg-property-handler-2";
        String policy = givenPolicy(claimant, "PROPERTY", "FIRE"); // no FLOOD cover

        // Hard checks at report time: no policy of that line, a peril that can't apply, someone else's
        // policy number, an unknown policy number, a policy number of another line
        call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT", reportBody("MOTOR", "THEFT"),
                HttpStatus.UNPROCESSABLE_ENTITY);
        call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT", reportBody("PROPERTY", "THIRD_PARTY"),
                HttpStatus.UNPROCESSABLE_ENTITY);
        call(HttpMethod.POST, "/api/claims", "someone-else", "CLAIMANT", reportBody("PROPERTY", "FIRE", policy),
                HttpStatus.UNPROCESSABLE_ENTITY);
        call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT", reportBody("PROPERTY", "FIRE", "NO-SUCH"),
                HttpStatus.UNPROCESSABLE_ENTITY);

        // Flood isn't on the policy: the claim is still recorded against it, flagged NOT_COVERED
        JsonNode reported = call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT",
                reportBody("PROPERTY", "FLOOD"), HttpStatus.CREATED);
        assertThat(reported.get("policyNumber").asText()).isEqualTo(policy);
        assertThat(reported.get("coverageVerdict").asText()).isEqualTo("NOT_COVERED");
        String claimId = reported.get("id").asText();
        call(HttpMethod.POST, "/api/claims/" + claimId + "/assign", handler, "HANDLER", null, HttpStatus.OK);

        JsonNode staffView = call(HttpMethod.GET, "/api/claims/" + claimId, handler, "HANDLER", null, HttpStatus.OK);
        assertThat(staffView.get("coverage").get("issues").get(0).asText()).isEqualTo("PERIL_NOT_COVERED");

        // The handler can't pay it, and can't pick a coverage reason the check didn't find
        call(HttpMethod.POST, "/api/claims/" + claimId + "/settle", handler, "HANDLER",
                Map.of("assessedLoss", 6500), HttpStatus.UNPROCESSABLE_ENTITY);
        call(HttpMethod.POST, "/api/claims/" + claimId + "/reject", handler, "HANDLER",
                Map.of("reasonCode", "POLICY_CANCELLED"), HttpStatus.UNPROCESSABLE_ENTITY);
        call(HttpMethod.POST, "/api/claims/" + claimId + "/reject", handler, "HANDLER",
                Map.of("reasonCode", "PERIL_NOT_COVERED"), HttpStatus.OK);

        JsonNode claimantView = call(HttpMethod.GET, "/api/claims/" + claimId, claimant, "CLAIMANT", null,
                HttpStatus.OK);
        assertThat(claimantView.has("coverage")).isFalse();
        assertThat(claimantView.get("decision").get("reasonCode").asText()).isEqualTo("PERIL_NOT_COVERED");
        assertThat(claimantView.get("decision").get("reason").asText())
                .isEqualTo("The policy does not cover this type of loss");

        // The claimant can list their policies and what each covers
        JsonNode mine = call(HttpMethod.GET, "/api/policies/mine", claimant, "CLAIMANT", null, HttpStatus.OK);
        assertThat(mine.findValuesAsText("policyNumber")).containsExactly(policy);
        assertThat(mine.get(0).get("coverages").findValuesAsText("peril")).containsExactly("FIRE");

        // A second property policy that also covers fire: the claimant must say which one
        String second = givenPolicy(claimant, "PROPERTY", "FIRE");
        JsonNode ambiguous = call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT",
                reportBody("PROPERTY", "FIRE"), HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(ambiguous.get("detail").asText()).contains("More than one policy");
        JsonNode chosen = call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT",
                reportBody("PROPERTY", "FIRE", second), HttpStatus.CREATED);
        assertThat(chosen.get("policyNumber").asText()).isEqualTo(second);

        // Close it so it doesn't skew the SG-PROPERTY workload figures in other tests
        String chosenId = chosen.get("id").asText();
        call(HttpMethod.POST, "/api/claims/" + chosenId + "/assign", handler, "HANDLER", null, HttpStatus.OK);
        call(HttpMethod.POST, "/api/claims/" + chosenId + "/reject", handler, "HANDLER",
                Map.of("reasonCode", "OTHER", "reason", "Duplicate test claim"), HttpStatus.OK);
    }

    @Test
    void managerReassignsAStuckClaimAndClaimantCanWithdrawIt() throws Exception {
        String claimant = "it-wd-" + UUID.randomUUID().toString().substring(0, 8);
        givenPolicy(claimant, "MOTOR", "THEFT");
        String claimId = call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT", reportBody("MOTOR", "THEFT"),
                HttpStatus.CREATED).get("id").asText();
        call(HttpMethod.POST, "/api/claims/" + claimId + "/assign", "sg-motor-handler-1", "HANDLER", null,
                HttpStatus.OK);

        // Only a manager of the team can reassign, and only to a handler in the team
        call(HttpMethod.POST, "/api/claims/" + claimId + "/reassign", "sg-motor-handler-2", "HANDLER",
                Map.of("handlerId", "sg-motor-handler-2"), HttpStatus.FORBIDDEN);
        call(HttpMethod.POST, "/api/claims/" + claimId + "/reassign", "sg-property-manager", "MANAGER",
                Map.of("handlerId", "sg-motor-handler-2"), HttpStatus.FORBIDDEN);
        call(HttpMethod.POST, "/api/claims/" + claimId + "/reassign", "sg-motor-manager", "MANAGER",
                Map.of("handlerId", "sg-property-handler-1"), HttpStatus.UNPROCESSABLE_ENTITY);
        JsonNode moved = call(HttpMethod.POST, "/api/claims/" + claimId + "/reassign", "sg-motor-manager", "MANAGER",
                Map.of("handlerId", "sg-motor-handler-2", "reason", "Handler 1 on leave"), HttpStatus.OK);
        assertThat(moved.get("assignedHandlerId").asText()).isEqualTo("sg-motor-handler-2");

        // The new handler can act; the old one can't
        call(HttpMethod.PUT, "/api/claims/" + claimId + "/reserve", "sg-motor-handler-1", "HANDLER",
                Map.of("amount", 1000), HttpStatus.FORBIDDEN);
        call(HttpMethod.PUT, "/api/claims/" + claimId + "/reserve", "sg-motor-handler-2", "HANDLER",
                Map.of("amount", 1000), HttpStatus.OK);

        // Claimant withdraws: terminal, reserve released, claimant told
        JsonNode withdrawn = call(HttpMethod.POST, "/api/claims/" + claimId + "/withdraw", claimant, "CLAIMANT",
                Map.of("reason", "Found the car"), HttpStatus.OK);
        assertThat(withdrawn.get("status").asText()).isEqualTo("WITHDRAWN");
        assertThat(db.queryForObject("SELECT current_reserve FROM claim WHERE id = ?::uuid",
                java.math.BigDecimal.class, claimId)).isEqualByComparingTo("0");
        call(HttpMethod.POST, "/api/claims/" + claimId + "/withdraw", claimant, "CLAIMANT", null,
                HttpStatus.CONFLICT);
        verify(notifications, timeout(15_000)).send(eq(claimant), contains("CLM-SG-"), contains("withdrawn"));
    }

    @Test
    void managerViewsAreOnlyForManagersOfThatTeamInThisRegion() throws Exception {
        for (String path : List.of("/api/teams/SG-MOTOR/workload", "/api/teams/SG-MOTOR/performance")) {
            call(HttpMethod.GET, path, "sg-motor-manager", "MANAGER", null, HttpStatus.OK);
            call(HttpMethod.GET, path, "sg-property-manager", "MANAGER", null, HttpStatus.FORBIDDEN); // other team
            call(HttpMethod.GET, path, "my-motor-manager", "MANAGER", null, HttpStatus.FORBIDDEN);    // other region
            call(HttpMethod.GET, path, "sg-motor-handler-1", "HANDLER", null, HttpStatus.FORBIDDEN);  // not a manager
            call(HttpMethod.GET, path, "cust-1", "CLAIMANT", null, HttpStatus.FORBIDDEN);
            call(HttpMethod.GET, path, "sg-ghost-manager", "MANAGER", null, HttpStatus.FORBIDDEN);    // unknown id
        }
        call(HttpMethod.GET, "/api/exposure", "sg-property-manager", "MANAGER", null, HttpStatus.OK);
        call(HttpMethod.GET, "/api/exposure", "sg-motor-handler-1", "HANDLER", null, HttpStatus.FORBIDDEN);
        call(HttpMethod.GET, "/api/exposure", "cust-1", "CLAIMANT", null, HttpStatus.FORBIDDEN);
        // A handler claiming to be a manager is still refused: the role must match the staff record
        call(HttpMethod.GET, "/api/exposure", "sg-motor-handler-1", "MANAGER", null, HttpStatus.FORBIDDEN);
    }

    @Test
    void databaseDisplaysTimesInTheRegionsLocalTimezone() {
        String setting = db.queryForObject("""
                SELECT array_to_string(setconfig, ',') FROM pg_db_role_setting
                WHERE setdatabase = (SELECT oid FROM pg_database WHERE datname = current_database())
                  AND setrole = 0
                """, String.class);
        assertThat(setting).contains("TimeZone=Asia/Singapore");
    }

    @Test
    void staffFromAnotherRegionCannotUseThisDeployment() throws Exception {
        JsonNode problem = call(HttpMethod.GET, "/api/handler/queue", "hk-motor-handler-1", "HANDLER", null,
                HttpStatus.FORBIDDEN);
        assertThat(problem.get("detail").asText()).contains("belongs to region HK");
        call(HttpMethod.GET, "/api/exposure", "my-property-manager", "MANAGER", null, HttpStatus.FORBIDDEN);
    }

    @Test
    void policiesAreReadThroughTheRedisCache() throws Exception {
        String claimant = "it-cache-" + UUID.randomUUID().toString().substring(0, 8);
        String key = "claims:SG:policies:holder:" + claimant;
        String first = givenPolicy(claimant, "MOTOR", "THEFT");
        assertThat(redisTemplate.hasKey(key)).isFalse();

        // Miss: read from Postgres, then stored in Redis with the TTL
        JsonNode mine = call(HttpMethod.GET, "/api/policies/mine", claimant, "CLAIMANT", null, HttpStatus.OK);
        assertThat(mine.findValuesAsText("policyNumber")).containsExactly(first);
        assertThat(redisTemplate.hasKey(key)).isTrue();
        assertThat(redisTemplate.getExpire(key)).isBetween(1L, Duration.ofMinutes(30).toSeconds());

        // Hit: a policy added behind the cache's back isn't seen, proving Postgres wasn't read
        String second = insertPolicyWithoutEvicting(claimant, "PROPERTY", "FIRE");
        mine = call(HttpMethod.GET, "/api/policies/mine", claimant, "CLAIMANT", null, HttpStatus.OK);
        assertThat(mine.findValuesAsText("policyNumber")).containsExactly(first);
        // The claim report uses the same cached entry
        call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT", reportBody("PROPERTY", "FIRE"),
                HttpStatus.UNPROCESSABLE_ENTITY);

        // After eviction the next read goes to Postgres and sees both
        policyCache.evict(claimant);
        mine = call(HttpMethod.GET, "/api/policies/mine", claimant, "CLAIMANT", null, HttpStatus.OK);
        assertThat(mine.findValuesAsText("policyNumber")).containsExactlyInAnyOrder(first, second);
    }

    @Test
    void redisIsVisibleInHealthButNotInTheProbes() throws Exception {
        JsonNode health = json.readTree(http.getForObject("/actuator/health", String.class));
        assertThat(health.get("status").asText()).isEqualTo("UP");
        assertThat(health.get("components").get("redis").get("status").asText()).isEqualTo("UP");

        JsonNode readiness = json.readTree(http.getForObject("/actuator/health/readiness", String.class));
        assertThat(readiness.get("status").asText()).isEqualTo("UP");
        assertThat(readiness.get("components").has("db")).isTrue();
        assertThat(readiness.get("components").has("redis")).isFalse();

        JsonNode liveness = json.readTree(http.getForObject("/actuator/health/liveness", String.class));
        assertThat(liveness.get("status").asText()).isEqualTo("UP");
        assertThat(liveness.get("components").has("redis")).isFalse();
    }

    // ------------------------------------------------------------------ helpers

    /** No market, currency or policy number in the body: the region and the backend's policy lookup decide them. */
    private Map<String, Object> reportBody(String lob, String peril) {
        return Map.of("lineOfBusiness", lob, "peril", peril,
                "incidentDate", "2026-01-15", "incidentDescription", "Integration test incident",
                "claimant", Map.of("name", "Test Claimant"));
    }

    /** With an explicit policy number (optional; chooses between several matching policies). */
    private Map<String, Object> reportBody(String lob, String peril, String policyNumber) {
        Map<String, Object> body = new java.util.HashMap<>(reportBody(lob, peril));
        body.put("policyNumber", policyNumber);
        return body;
    }

    /** An active SG policy for this claimant covering the given perils (limit 80,000, excess 500). */
    private String givenPolicy(String holder, String lob, String... perils) {
        String number = insertPolicyWithoutEvicting(holder, lob, perils);
        // What a policy-change hook would do: drop the holder's cached policies
        policyCache.evict(holder);
        return number;
    }

    /** Like givenPolicy, but straight into Postgres without evicting the cache (a change made behind its back). */
    private String insertPolicyWithoutEvicting(String holder, String lob, String... perils) {
        UUID id = UUID.randomUUID();
        String number = "IT-" + id.toString().substring(0, 8);
        db.update("INSERT INTO policy (id, policy_number, holder_id, market, line_of_business, status, "
                + "effective_from, effective_to, currency) "
                + "VALUES (?, ?, ?, 'SG', ?, 'ACTIVE', DATE '2026-01-01', DATE '2027-12-31', 'SGD')",
                id, number, holder, lob);
        insertCoverages(id, perils);
        return number;
    }

    private void insertCoverages(UUID policyId, String... perils) {
        for (String peril : perils) {
            db.update("INSERT INTO policy_coverage (id, policy_id, peril, coverage_limit, excess) "
                    + "VALUES (gen_random_uuid(), ?, ?, 80000, 500)", policyId, peril);
        }
    }

    private JsonNode call(HttpMethod method, String path, String actorId, String role, Object body,
                          HttpStatus expected) throws Exception {
        ResponseEntity<String> response = exchange(method, path, actorId, role, body);
        assertThat(response.getStatusCode()).as(method + " " + path + " -> " + response.getBody())
                .isEqualTo(expected);
        return response.getBody() == null ? null : json.readTree(response.getBody());
    }

    private ResponseEntity<String> exchange(HttpMethod method, String path, String actorId, String role,
                                            Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Actor-Id", actorId);
        headers.set("X-Actor-Role", role);
        return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    private List<String> eventTypesFor(String claimId, int expectedCount) throws Exception {
        var props = Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<String> types = new ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(props)) {
            consumer.subscribe(List.of("claims.claim-events"));
            long deadline = System.currentTimeMillis() + 20_000;
            while (types.size() < expectedCount && System.currentTimeMillis() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (record.key().equals(claimId)) {
                        types.add(json.readTree(record.value()).get("eventType").asText());
                    }
                }
            }
        }
        return types;
    }
}
