package com.chubb.claims;

import static org.assertj.core.api.Assertions.assertThat;

import com.chubb.claims.common.idempotency.IdempotencyKeyCleanup;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.sql.Timestamp;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * End-to-end against real Postgres + Kafka (Testcontainers). Flyway runs for real, so the
 * seeded claimant / policy / handlers are used as-is - the test submits new claims against
 * them exactly like the manual curl walkthroughs. The Kafka leg is proven by an independent
 * KafkaConsumer reading the topic, not by re-reading the outbox table.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ClaimLifecycleIntegrationTest {

    private static final String CLAIMANT_1 = "40000000-0000-0000-0000-000000000001";
    private static final String CLAIMANT_2 = "40000000-0000-0000-0000-000000000002";
    private static final String HANDLER_H1 = "10000000-0000-0000-0000-000000000001";
    private static final String HANDLER_H1_RECORD = "30000000-0000-0000-0000-000000000001";
    private static final String MANAGER = "10000000-0000-0000-0000-000000000005";
    private static final String POLICY = "SG-POL-0001";
    private static final Duration ASYNC_TIMEOUT = Duration.ofSeconds(30);

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16");
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.0");

    static {
        // Started once for the whole JVM (not per class) and reaped by Testcontainers' Ryuk.
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("claims.outbox.relay.poll-interval-ms", () -> "200");
    }

    /**
     * Pinned inside the seeded policy's period (SG-POL-0001 ends 2026-12-31) so the test
     * doesn't start failing when wall-clock time passes it, and ticking one second per read
     * so status-history / outbox rows have a strict, assertable order.
     */
    @TestConfiguration
    static class TestClockConfig {
        @Bean
        @Primary
        Clock testClock() {
            return new TickingClock(Instant.parse("2026-11-25T02:00:00Z"));
        }
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private IdempotencyKeyCleanup idempotencyKeyCleanup;

    @Autowired
    private Clock clock;

    @Value("${claims.outbox.topic}")
    private String topic;

    @Test
    void happyPathFromSubmissionToSettlementPublishesEveryEventToKafka() throws Exception {
        // 1. submit
        ResponseEntity<JsonNode> submitted = call(HttpMethod.POST, "/api/claims", CLAIMANT_1, "CLAIMANT",
                Map.of("policyNumber", POLICY, "incidentDate", "2026-11-24",
                        "lossDescription", "Side-swiped while parked.", "lossLocation", "Bukit Timah"));
        assertThat(submitted.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String claimId = submitted.getBody().get("id").asText();
        String claimNumber = submitted.getBody().get("claimNumber").asText();

        // 2. appears in the SUBMITTED work queue
        ResponseEntity<JsonNode> queue = call(HttpMethod.GET, "/api/work-queue?status=SUBMITTED&size=100",
                HANDLER_H1, "HANDLER", null);
        assertThat(queue.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(queue.getBody().get("content").findValuesAsText("id")).contains(claimId);

        // 3. assign
        JsonNode claim = expectOk(call(HttpMethod.POST, "/api/claims/" + claimId + "/assign", HANDLER_H1, "HANDLER",
                Map.of("version", 0)));
        assertThat(claim.get("status").asText()).isEqualTo("UNDER_ASSESSMENT");
        assertThat(claim.get("assignedHandlerId").asText()).isEqualTo(HANDLER_H1_RECORD);

        // 4. request info
        claim = expectOk(call(HttpMethod.POST, "/api/claims/" + claimId + "/request-info", HANDLER_H1, "HANDLER",
                Map.of("question", "Please upload photos of the damage.", "version", claim.get("version").asLong())));
        assertThat(claim.get("status").asText()).isEqualTo("AWAITING_INFO");
        JsonNode infoRequests = expectOk(call(HttpMethod.GET, "/api/claims/" + claimId + "/information-requests",
                CLAIMANT_1, "CLAIMANT", null));
        String requestId = infoRequests.get(0).get("id").asText();

        // 5. claimant responds -> auto-transition back
        claim = expectOk(call(HttpMethod.POST, "/api/claims/" + claimId + "/information-requests/" + requestId
                + "/response", CLAIMANT_1, "CLAIMANT", Map.of("responseText", "Photos uploaded.")));
        assertThat(claim.get("status").asText()).isEqualTo("UNDER_ASSESSMENT");

        // 6. reserve within cap (49,500) and within H1's authority limit (20,000)
        expectOk(call(HttpMethod.PUT, "/api/claims/" + claimId + "/reserves", HANDLER_H1, "HANDLER",
                Map.of("reserveType", "INDEMNITY", "amount", "12000.00", "reason", "Repair quote.")));

        // 7. approve
        claim = expectOk(call(HttpMethod.POST, "/api/claims/" + claimId + "/approve", HANDLER_H1, "HANDLER",
                Map.of("version", claim.get("version").asLong())));
        assertThat(claim.get("status").asText()).isEqualTo("APPROVED");

        // 8. settle (full and final)
        claim = expectOk(call(HttpMethod.POST, "/api/claims/" + claimId + "/settle", HANDLER_H1, "HANDLER",
                Map.of("amount", "12000.00", "reference", "PAY-IT-0001", "version", claim.get("version").asLong())));
        assertThat(claim.get("status").asText()).isEqualTo("SETTLED");

        // --- claim row: one version bump per claim-row change (assign, request-info,
        // respond, approve, settle). Setting a reserve never touches the claim row.
        Map<String, Object> row = jdbc.queryForMap("SELECT status, version FROM claim WHERE id = ?::uuid", claimId);
        assertThat(row.get("status")).isEqualTo("SETTLED");
        assertThat(((Number) row.get("version")).longValue()).isEqualTo(5L);

        // --- status history: initial submission row + 5 transitions, in order
        List<String> history = jdbc.queryForList("SELECT COALESCE(from_status, '-') || '>' || to_status "
                + "FROM claim_status_history WHERE claim_id = ?::uuid ORDER BY occurred_at", String.class, claimId);
        assertThat(history).containsExactly("->SUBMITTED", "SUBMITTED>UNDER_ASSESSMENT",
                "UNDER_ASSESSMENT>AWAITING_INFO", "AWAITING_INFO>UNDER_ASSESSMENT",
                "UNDER_ASSESSMENT>APPROVED", "APPROVED>SETTLED");

        // --- payment recorded, indemnity reserve zeroed
        assertThat(jdbc.queryForObject("SELECT amount::text FROM payment WHERE claim_id = ?::uuid", String.class,
                claimId)).isEqualTo("12000.00");
        assertThat(jdbc.queryForObject("SELECT amount::text FROM reserve_entry WHERE claim_id = ?::uuid "
                + "AND reserve_type = 'INDEMNITY' ORDER BY set_at DESC LIMIT 1", String.class, claimId)).isEqualTo("0.00");

        // --- outbox: every event written, in order, and every one published by the relay
        assertThat(jdbc.queryForList("SELECT event_type FROM outbox WHERE aggregate_id = ?::uuid ORDER BY created_at",
                String.class, claimId)).containsExactly("ClaimSubmitted", "ClaimAssigned", "InformationRequested",
                "InformationProvided", "ReserveChanged", "ClaimApproved", "ClaimSettled");
        awaitTrue("all outbox rows published", () -> jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox WHERE aggregate_id = ?::uuid AND published_at IS NULL",
                Integer.class, claimId) == 0);

        // --- Kafka: real consumed messages carry the full envelope
        Map<String, JsonNode> consumed = consumeEnvelopes(claimId, List.of("ClaimSubmitted", "ClaimSettled"));

        JsonNode submittedEvent = consumed.get("ClaimSubmitted");
        String submittedOutboxId = jdbc.queryForObject("SELECT id::text FROM outbox WHERE aggregate_id = ?::uuid "
                + "AND event_type = 'ClaimSubmitted'", String.class, claimId);
        assertThat(submittedEvent.get("eventId").asText()).isEqualTo(submittedOutboxId);
        assertThat(submittedEvent.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(submittedEvent.get("market").asText()).isEqualTo("SG");
        assertThat(submittedEvent.has("occurredAt")).isTrue();
        assertThat(submittedEvent.at("/payload/claimNumber").asText()).isEqualTo(claimNumber);
        assertThat(submittedEvent.at("/payload/policyNumber").asText()).isEqualTo(POLICY);
        assertThat(submittedEvent.at("/payload/productType").asText()).isEqualTo("MOTOR");
        assertThat(submittedEvent.at("/payload/sumInsured").asText()).isEqualTo("50000.00");
        assertThat(submittedEvent.at("/payload/currency").asText()).isEqualTo("SGD");

        JsonNode settledEvent = consumed.get("ClaimSettled");
        assertThat(settledEvent.at("/payload/paidAmount").asText()).isEqualTo("12000.00");
        assertThat(settledEvent.at("/payload/currency").asText()).isEqualTo("SGD");
        assertThat(settledEvent.at("/payload/remainingReserve").asText()).isEqualTo("0.00");
    }

    @Test
    void rejectAndWithdrawPathsAndTheirGuards() {
        // Reject: requires a reason code, stores "CODE: note" on the history row.
        String rejectedId = submitClaim();
        JsonNode claim = expectOk(call(HttpMethod.POST, "/api/claims/" + rejectedId + "/assign", HANDLER_H1,
                "HANDLER", Map.of("version", 0)));
        long version = claim.get("version").asLong();

        ResponseEntity<JsonNode> noReason = call(HttpMethod.POST, "/api/claims/" + rejectedId + "/reject", HANDLER_H1,
                "HANDLER", Map.of("version", version));
        assertThat(noReason.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(noReason.getBody().get("code").asText()).isEqualTo("REASON_REQUIRED");

        claim = expectOk(call(HttpMethod.POST, "/api/claims/" + rejectedId + "/reject", HANDLER_H1, "HANDLER",
                Map.of("reasonCode", "EXCL_WEAR_AND_TEAR", "note", "Pre-existing damage.", "version", version)));
        assertThat(claim.get("status").asText()).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT reason FROM claim_status_history WHERE claim_id = ?::uuid "
                + "AND to_status = 'REJECTED'", String.class, rejectedId))
                .isEqualTo("EXCL_WEAR_AND_TEAR: Pre-existing damage.");

        // Withdraw: officers get 403, another claimant gets 404, the owner succeeds.
        String withdrawnId = submitClaim();
        ResponseEntity<JsonNode> byOfficer = call(HttpMethod.POST, "/api/claims/" + withdrawnId + "/withdraw",
                HANDLER_H1, "HANDLER", Map.of("version", 0));
        assertThat(byOfficer.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ResponseEntity<JsonNode> byOtherClaimant = call(HttpMethod.POST, "/api/claims/" + withdrawnId + "/withdraw",
                CLAIMANT_2, "CLAIMANT", Map.of("version", 0));
        assertThat(byOtherClaimant.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        claim = expectOk(call(HttpMethod.POST, "/api/claims/" + withdrawnId + "/withdraw", CLAIMANT_1, "CLAIMANT",
                Map.of("reason", "Settled privately.", "version", 0)));
        assertThat(claim.get("status").asText()).isEqualTo("WITHDRAWN");

        assertThat(jdbc.queryForObject("SELECT payload #>> '{payload,fromStatus}' FROM outbox "
                + "WHERE aggregate_id = ?::uuid AND event_type = 'ClaimWithdrawn'", String.class, withdrawnId))
                .isEqualTo("SUBMITTED");
    }

    @Test
    void settlementMustEqualTheIndemnityReserve() {
        String claimId = submitClaim();
        JsonNode claim = expectOk(call(HttpMethod.POST, "/api/claims/" + claimId + "/assign", HANDLER_H1, "HANDLER",
                Map.of("version", 0)));
        expectOk(call(HttpMethod.PUT, "/api/claims/" + claimId + "/reserves", HANDLER_H1, "HANDLER",
                Map.of("reserveType", "INDEMNITY", "amount", "5000.00")));
        claim = expectOk(call(HttpMethod.POST, "/api/claims/" + claimId + "/approve", HANDLER_H1, "HANDLER",
                Map.of("version", claim.get("version").asLong())));

        ResponseEntity<JsonNode> partial = call(HttpMethod.POST, "/api/claims/" + claimId + "/settle", HANDLER_H1,
                "HANDLER", Map.of("amount", "4000.00", "version", claim.get("version").asLong()));
        assertThat(partial.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(partial.getBody().get("code").asText()).isEqualTo("SETTLEMENT_AMOUNT_MISMATCH");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment WHERE claim_id = ?::uuid", Integer.class, claimId))
                .isZero();
    }

    @Test
    void reportsAreManagerOnlyAndReflectSeedData() {
        assertThat(call(HttpMethod.GET, "/api/reports/exposure", HANDLER_H1, "HANDLER", null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, "/api/reports/workload", CLAIMANT_1, "CLAIMANT", null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // Seeded HK open claims: C3 (AWAITING_INFO, no reserve) + C4 (APPROVED, 80,000 indemnity).
        JsonNode exposure = expectOk(call(HttpMethod.GET, "/api/reports/exposure?market=HK", MANAGER, "MANAGER", null));
        assertThat(exposure).hasSize(1);
        assertThat(exposure.get(0).get("currency").asText()).isEqualTo("HKD");
        assertThat(exposure.get(0).get("openCount").asLong()).isEqualTo(2);
        assertThat(exposure.get(0).get("openReserve").decimalValue()).isEqualByComparingTo("80000.00");
        assertThat(exposure.get(0).get("outstanding").decimalValue()).isEqualByComparingTo("80000.00");

        // HK team: Benny Wong holds C3 and C4, both past their SLA due date.
        JsonNode workload = expectOk(call(HttpMethod.GET,
                "/api/reports/workload?teamId=20000000-0000-0000-0000-000000000002", MANAGER, "MANAGER", null));
        assertThat(workload).hasSize(1);
        assertThat(workload.get(0).get("handlerName").asText()).isEqualTo("Benny Wong");
        assertThat(workload.get(0).at("/openByStatus/AWAITING_INFO").asLong()).isEqualTo(1);
        assertThat(workload.get(0).at("/openByStatus/APPROVED").asLong()).isEqualTo(1);
        assertThat(workload.get(0).get("slaBreaches").asLong()).isEqualTo(2);

        // AU team closed C5 (settled, 18 days after report) and C6 (rejected, 8 days after report).
        JsonNode performance = expectOk(call(HttpMethod.GET, "/api/reports/performance?teamId="
                + "20000000-0000-0000-0000-000000000003&from=2026-07-01&to=2026-08-31", MANAGER, "MANAGER", null));
        assertThat(performance.get("closedCount").asLong()).isEqualTo(2);
        assertThat(performance.get("approvedCount").asLong()).isEqualTo(1);
        assertThat(performance.get("rejectedCount").asLong()).isEqualTo(1);
        assertThat(performance.get("approveRejectRatio").asDouble()).isEqualTo(1.0);
        assertThat(performance.get("avgCycleDays").asDouble()).isBetween(13.0, 13.1);
    }

    @Test
    void retryWithTheSameIdempotencyKeyReplaysTheOriginalSubmission() {
        String key = "it-" + UUID.randomUUID();
        Map<String, Object> body = submitBody(POLICY, "Idempotent retry " + key);

        ResponseEntity<JsonNode> first = submitWithKey(CLAIMANT_1, key, body);
        ResponseEntity<JsonNode> retry = submitWithKey(CLAIMANT_1, key, body);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(retry.getBody()).isEqualTo(first.getBody());
        assertThat(retry.getHeaders().getLocation()).isEqualTo(first.getHeaders().getLocation());
        assertThat(first.getHeaders().containsKey("Idempotent-Replayed")).isFalse();
        assertThat(retry.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");

        // One claim, one history row, one event: the retry did no work.
        String claimId = first.getBody().get("id").asText();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM claim WHERE loss_description = ?", Integer.class,
                body.get("lossDescription"))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM claim_status_history WHERE claim_id = ?::uuid",
                Integer.class, claimId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE aggregate_id = ?::uuid", Integer.class,
                claimId)).isEqualTo(1);

        // Same key, different request: refused rather than replaying the wrong claim.
        ResponseEntity<JsonNode> reused = submitWithKey(CLAIMANT_1, key, submitBody(POLICY, "Something else"));
        assertThat(reused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(reused.getBody().get("code").asText()).isEqualTo("IDEMPOTENCY_KEY_REUSED");

        // Same key from a different claimant: keys are scoped per caller, so it's a new claim.
        ResponseEntity<JsonNode> otherClaimant = submitWithKey(CLAIMANT_2, key,
                submitBody("SG-POL-0003", "Other claimant " + key));
        assertThat(otherClaimant.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(otherClaimant.getBody().get("id").asText()).isNotEqualTo(claimId);
        assertThat(otherClaimant.getHeaders().containsKey("Idempotent-Replayed")).isFalse();
    }

    @Test
    void failedSubmissionDoesNotUseUpTheIdempotencyKey() {
        String key = "it-" + UUID.randomUUID();

        // Incident after the policy ends (2026-12-31): rejected, and the key row rolls back with it.
        Map<String, Object> invalid = new HashMap<>(submitBody(POLICY, "Fixed on retry " + key));
        invalid.put("incidentDate", "2027-01-15");
        ResponseEntity<JsonNode> rejected = submitWithKey(CLAIMANT_1, key, invalid);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_key WHERE key = ?", Integer.class, key))
                .isZero();

        // The corrected request with the same key goes through as a fresh submission.
        ResponseEntity<JsonNode> accepted = submitWithKey(CLAIMANT_1, key, submitBody(POLICY, "Fixed on retry " + key));
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(accepted.getHeaders().containsKey("Idempotent-Replayed")).isFalse();

        ResponseEntity<JsonNode> tooLong = submitWithKey(CLAIMANT_1, "k".repeat(101), submitBody(POLICY, "Long key"));
        assertThat(tooLong.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(tooLong.getBody().get("code").asText()).isEqualTo("INVALID_IDEMPOTENCY_KEY");
    }

    @Test
    void concurrentRetriesWithTheSameIdempotencyKeyCreateOneClaim() throws Exception {
        String key = "it-" + UUID.randomUUID();
        Map<String, Object> body = submitBody(POLICY, "Concurrent retry " + key);
        int attempts = 4;

        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Callable<ResponseEntity<JsonNode>> attempt = () -> {
                start.await();
                return submitWithKey(CLAIMANT_1, key, body);
            };
            List<Future<ResponseEntity<JsonNode>>> futures = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                futures.add(pool.submit(attempt));
            }
            start.countDown();

            List<String> claimIds = new ArrayList<>();
            int replayed = 0;
            for (Future<ResponseEntity<JsonNode>> future : futures) {
                ResponseEntity<JsonNode> response = future.get(30, TimeUnit.SECONDS);
                assertThat(response.getStatusCode()).as("response body: %s", response.getBody())
                        .isEqualTo(HttpStatus.CREATED);
                claimIds.add(response.getBody().get("id").asText());
                if ("true".equals(response.getHeaders().getFirst("Idempotent-Replayed"))) {
                    replayed++;
                }
            }

            assertThat(claimIds).containsOnly(claimIds.get(0));
            assertThat(replayed).isEqualTo(attempts - 1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM claim WHERE loss_description = ?", Integer.class,
                    body.get("lossDescription"))).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void cleanupDeletesIdempotencyKeysOlderThan24Hours() {
        UUID claimant = UUID.fromString(CLAIMANT_1);
        String expiredKey = "it-expired-" + UUID.randomUUID();
        String liveKey = "it-live-" + UUID.randomUUID();
        Instant now = clock.instant();
        String insert = "INSERT INTO idempotency_key (user_id, key, request_hash, response_status, response_body, "
                + "created_at) VALUES (?, ?, 'hash', 201, '{}'::jsonb, ?)";
        jdbc.update(insert, claimant, expiredKey, Timestamp.from(now.minus(Duration.ofHours(25))));
        jdbc.update(insert, claimant, liveKey, Timestamp.from(now.minus(Duration.ofHours(23))));

        assertThat(idempotencyKeyCleanup.purgeExpired()).isGreaterThanOrEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_key WHERE key = ?", Integer.class,
                expiredKey)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_key WHERE key = ?", Integer.class,
                liveKey)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- helpers

    private String submitClaim() {
        ResponseEntity<JsonNode> response = call(HttpMethod.POST, "/api/claims", CLAIMANT_1, "CLAIMANT",
                Map.of("policyNumber", POLICY, "incidentDate", "2026-11-24", "lossDescription", "Minor dent."));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("id").asText();
    }

    private static Map<String, Object> submitBody(String policyNumber, String lossDescription) {
        return Map.of("policyNumber", policyNumber, "incidentDate", "2026-11-24", "lossDescription", lossDescription);
    }

    private ResponseEntity<JsonNode> submitWithKey(String claimantId, String idempotencyKey, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", claimantId);
        headers.set("X-Role", "CLAIMANT");
        headers.set("Idempotency-Key", idempotencyKey);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange("/api/claims", HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> call(HttpMethod method, String path, String userId, String role, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", userId);
        headers.set("X-Role", role);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private static JsonNode expectOk(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode()).as("response body: %s", response.getBody()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private Map<String, JsonNode> consumeEnvelopes(String claimId, List<String> wantedTypes) throws Exception {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        Map<String, JsonNode> found = new HashMap<>();
        List<String> seenKeys = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            Instant deadline = Instant.now().plus(ASYNC_TIMEOUT);
            while (!found.keySet().containsAll(wantedTypes) && Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    seenKeys.add(record.key());
                    JsonNode envelope = objectMapper.readTree(record.value());
                    if (claimId.equals(record.key()) && claimId.equals(envelope.get("claimId").asText())) {
                        found.put(envelope.get("eventType").asText(), envelope);
                    }
                }
            }
        }
        assertThat(found.keySet()).as("consumed event types (record keys seen: %s)", seenKeys).containsAll(wantedTypes);
        return found;
    }

    private static void awaitTrue(String description, BooleanSupplier condition) throws InterruptedException {
        Instant deadline = Instant.now().plus(ASYNC_TIMEOUT);
        while (!condition.getAsBoolean()) {
            assertThat(Instant.now()).as("timed out waiting for: " + description).isBefore(deadline);
            Thread.sleep(200);
        }
    }

    /** Advances one second on every read, starting from a fixed instant. */
    static final class TickingClock extends Clock {
        private final Instant start;
        private final AtomicLong ticks = new AtomicLong();

        TickingClock(Instant start) {
            this.start = start;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return start.plusSeconds(ticks.getAndIncrement());
        }
    }
}
