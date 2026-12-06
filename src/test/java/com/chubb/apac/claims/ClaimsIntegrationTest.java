package com.chubb.apac.claims;

import com.chubb.apac.claims.notifications.NotificationSender;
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
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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

    @Autowired
    TestRestTemplate http;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate db;
    @MockitoSpyBean
    NotificationSender notifications;

    @Test
    void claimGoesFromReportToSettlementWithAuditEventsAndNotification() throws Exception {
        String claimant = "it-claimant-" + UUID.randomUUID();
        String handler = "sg-motor-handler-1";

        // Claimant reports
        JsonNode reported = call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT", reportBody("MOTOR"),
                HttpStatus.CREATED);
        String claimId = reported.get("id").asText();
        String claimNumber = reported.get("claimNumber").asText();
        assertThat(claimNumber).startsWith("CLM-SG-");
        assertThat(reported.get("market").asText()).isEqualTo("SG");

        // It is in the team queue; handler picks it up
        JsonNode queue = call(HttpMethod.GET, "/api/handler/queue", handler, "HANDLER", null, HttpStatus.OK);
        assertThat(queue.get("content").findValuesAsText("id")).contains(claimId);
        call(HttpMethod.POST, "/api/claims/" + claimId + "/assign", handler, "HANDLER", null, HttpStatus.OK);

        // Information round trip
        JsonNode request = call(HttpMethod.POST, "/api/claims/" + claimId + "/information-requests", handler, "HANDLER",
                Map.of("question", "Police report number?"), HttpStatus.CREATED);
        call(HttpMethod.POST, "/api/claims/" + claimId + "/information-requests/" + request.get("id").asText()
                + "/response", claimant, "CLAIMANT", Map.of("response", "PR-1"), HttpStatus.OK);

        // Reserve, then decision
        call(HttpMethod.PUT, "/api/claims/" + claimId + "/reserve", handler, "HANDLER",
                Map.of("amount", 5000, "reason", "Workshop estimate"), HttpStatus.OK);
        call(HttpMethod.POST, "/api/claims/" + claimId + "/settle", handler, "HANDLER",
                Map.of("amount", 4200, "note", "Invoice verified"), HttpStatus.OK);

        // Claimant sees the decision but not the internal reserve
        JsonNode view = call(HttpMethod.GET, "/api/claims/" + claimId, claimant, "CLAIMANT", null, HttpStatus.OK);
        assertThat(view.get("status").asText()).isEqualTo("SETTLED");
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
        String claimId = call(HttpMethod.POST, "/api/claims", "it-claimant-race", "CLAIMANT",
                reportBody("MOTOR"), HttpStatus.CREATED).get("id").asText();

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
        String reservedId = call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT",
                reportBody("PROPERTY"), HttpStatus.CREATED).get("id").asText();
        call(HttpMethod.POST, "/api/claims", claimant, "CLAIMANT", reportBody("PROPERTY"),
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

    // ------------------------------------------------------------------ helpers

    /** No market or currency in the body: the deployment's region decides both. */
    private Map<String, Object> reportBody(String lob) {
        return Map.of("policyNumber", "POL-IT-1", "lineOfBusiness", lob,
                "incidentDate", "2026-01-15", "incidentDescription", "Integration test incident",
                "claimant", Map.of("name", "Test Claimant"));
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
