# Specs for remaining phases

> **Status: implemented.** Phases 3-6 (plus the reject/settle/withdraw endpoints that
> Phase 2 had not actually shipped) are now built and tested. Where the implementation
> deliberately departs from this spec, the reason is in `AI_JOURNAL.md` under the matching
> phase. Kept as the original design record.

Phases 0-2 (skeleton, submit/queue/assign, state machine + all claim transitions +
reserves) are implemented, tested, and verified against the running stack — see git log
and `AI_JOURNAL.md`. This document specifies the remaining phases in enough detail to
implement them directly, written against the actual code that exists today (not the
original pre-implementation plan, which guessed at some class shapes that turned out
differently - e.g. `ClaimAccessGuard` didn't exist yet when the plan was written).

If time runs out, this file **is** the design-decisions deliverable for whatever wasn't
built — read it alongside `AI_JOURNAL.md` for the reasoning behind each choice below.

---

## Phase 3 — Outbox, Kafka, notification (Priority 4)

### `outbox` module

**`OutboxEvent` entity** (table `outbox`, already created by `V1__initial_schema.sql`):

```java
@Entity @Table(name = "outbox")
class OutboxEvent {
    @Id @GeneratedValue UUID id;
    String aggregateType;      // "Claim"
    UUID aggregateId;          // claim id
    String eventType;          // "ClaimSubmitted", "ClaimApproved", ...
    int schemaVersion;         // 1
    String topic;              // "claims.claim-events"
    String payload;            // @JdbcTypeCode(SqlTypes.JSON) - the FULL envelope, see below
    String headers;            // @JdbcTypeCode(SqlTypes.JSON) - nullable, Kafka headers (e.g. market)
    Instant occurredAt;
    Instant createdAt;         // DB default now(), set once
    Instant publishedAt;       // null until the relay publishes it
    int attempts;
    String lastError;
}
```

Use `@JdbcTypeCode(SqlTypes.JSON)` on `payload`/`headers` (same lesson as the `currency`
`CHAR(3)` columns in Phase 0 — Hibernate needs the type hint, not just `columnDefinition`,
to validate against Postgres `jsonb`).

**Envelope shape** — `payload` stores the *entire* envelope as one JSON blob, not just the
business fields, so the relay publishes it to Kafka completely unchanged:

```java
record EventEnvelope<T>(UUID eventId, String eventType, int schemaVersion, Instant occurredAt,
                         UUID claimId, Market market, T payload) {}
```

`eventId` = the outbox row's own `id` (reused, not a second UUID) so the outbox row and
the published message always carry the same identity.

**Per-event payload records** (`claim/event/` package — domain-specific, so they live in
the `claim` module, not `outbox`, keeping `outbox` itself generic and reusable):

| Event | Payload fields (amounts are `String` + `currency`, per the brief) |
|---|---|
| `ClaimSubmitted` | `claimNumber`, `policyNumber`, `productType`, `sumInsured`, `currency` |
| `ClaimAssigned` | `assignedHandlerId` |
| `InformationRequested` | `informationRequestId`, `question`, `dueAt` |
| `InformationProvided` | `informationRequestId` |
| `ReserveChanged` | `reserveType`, `amount`, `currency` (**the resulting value**, not a delta) |
| `ClaimApproved` | `indemnityReserve`, `currency` |
| `ClaimRejected` | `reasonCode` |
| `ClaimSettled` | `paidAmount`, `currency`, `remainingReserve` (always `"0.00"`) |
| `ClaimWithdrawn` | `fromStatus` |

**`OutboxWriter`** (`outbox` package, `@Component`, no transaction annotation of its own —
it must run inside the *caller's* transaction):

```java
public OutboxEvent append(String aggregateType, UUID aggregateId, String eventType,
                           Market market, Object payload) { ... }
```

Builds the envelope (`eventId` = a freshly generated UUID used as both the entity's `@Id`
and the envelope's `eventId`), serializes it with the injected `ObjectMapper`, saves via
`OutboxRepository`. Every transition service (`ClaimSubmissionService`,
`ClaimAssignmentService`, `ClaimTransitionService`'s six methods, `ReserveService`) gets
`OutboxWriter` injected and calls `append(...)` as the last step inside its existing
`@Transactional` method — same transaction as the claim/reserve/history write, which is
the whole point of the outbox pattern.

**`OutboxRepository`**:

```java
@Query(value = "SELECT * FROM outbox WHERE published_at IS NULL "
        + "ORDER BY created_at LIMIT :batchSize FOR UPDATE SKIP LOCKED", nativeQuery = true)
List<OutboxEvent> lockNextBatch(@Param("batchSize") int batchSize);
```

**`OutboxRelay`** (`@Component`, `@Scheduled(fixedDelayString = "${claims.outbox.relay.poll-interval-ms}")`):

```java
@Transactional
public void publishPending() {
    List<OutboxEvent> batch = outboxRepository.lockNextBatch(batchSize); // reads claims.outbox.relay.batch-size
    for (OutboxEvent event : batch) {
        try {
            kafkaTemplate.send(event.getTopic(), event.getAggregateId().toString(), event.getPayload()).get();
            event.setPublishedAt(clock.instant());
        } catch (Exception e) {
            event.setAttempts(event.getAttempts() + 1);
            event.setLastError(e.getMessage());
        }
        outboxRepository.save(event);
    }
}
```

`.get()` on the `CompletableFuture` is the "wait for the ack" the brief asks for — blocking
inside a scheduled method is fine here since this isn't a request thread. At-least-once:
a crash between `send()` succeeding and `publishedAt` being saved re-sends on the next
tick; downstream consumers (the notification listener) must tolerate duplicates, which
logging trivially does.

Both `application.yml` and `application-docker.yml` already define
`claims.outbox.topic=claims.claim-events` and the relay's poll interval/batch size from
Phase 0 — no new config needed, just `@Value` injection into `OutboxRelay`.

### `notification` module

```java
@Component
public class ClaimEventListener {
    @KafkaListener(topics = "${claims.outbox.topic}", groupId = "claims-notification")
    public void onEvent(String rawEnvelope) {
        // parse just eventType + claimId out of the envelope (ObjectMapper.readTree is enough -
        // no need to deserialize into every specific payload type for a log line)
        log.info("notify claimant {}: {}", claimId, eventType);
    }
}
```

Kafka topic auto-creation is already on (`KAFKA_AUTO_CREATE_TOPICS_ENABLE: "true"` in
`docker-compose.yml`), so no topic provisioning code is needed.

---

## Phase 4 — Reporting (Priority 5)

Manager-only (403 for CLAIMANT and HANDLER) - a simple `ActorContext.current().role() !=
Role.MANAGER` check in each service method, same pattern as every other role check so far.

`reporting/` stays structurally isolated from `claim/`: its repositories are plain
`JdbcTemplate` + hand-written SQL, never `@Query` on a claim-module repository and never a
claim entity - this is what makes "no separate read model, but still splittable later"
actually true rather than aspirational.

### `GET /api/reports/exposure?market=&productType=`

Per currency: open count, current indemnity reserve, paid, outstanding.

```sql
SELECT
    c.currency,
    COUNT(*)                                            AS open_count,
    COALESCE(SUM(cur_reserve.amount), 0)                AS open_reserve,
    COALESCE(paid.total_paid, 0)                        AS paid
FROM claim c
LEFT JOIN LATERAL (
    SELECT amount FROM reserve_entry re
    WHERE re.claim_id = c.id AND re.reserve_type = 'INDEMNITY'
    ORDER BY re.set_at DESC LIMIT 1
) cur_reserve ON true
LEFT JOIN (
    SELECT claim_id, SUM(amount) AS total_paid FROM payment GROUP BY claim_id
) paid ON paid.claim_id = c.id
WHERE c.status NOT IN ('SETTLED', 'REJECTED', 'WITHDRAWN')
  AND (:market IS NULL OR c.market = :market)
  AND (:productType IS NULL OR c.product_type = :productType)
GROUP BY c.currency
```

`outstanding` is computed in Java as `open_reserve` (settlement already zeroes the
indemnity reserve per the full-and-final settlement design, so the current reserve *is*
the outstanding liability - no need to subtract paid-to-date from it for open claims,
which never have a payment row anyway under this design).

### `GET /api/reports/workload?teamId=`

Per handler: open claims by status, SLA breaches.

```sql
SELECT h.id AS handler_id, p.name AS handler_name, c.status, COUNT(*) AS count
FROM handler h
JOIN party p ON p.id = h.party_id
LEFT JOIN claim c ON c.assigned_handler_id = h.id
    AND c.status NOT IN ('SETTLED', 'REJECTED', 'WITHDRAWN')
WHERE h.role = 'HANDLER' AND (:teamId IS NULL OR h.team_id = :teamId)
GROUP BY h.id, p.name, c.status
```

```sql
SELECT assigned_handler_id, COUNT(*) AS breaches
FROM claim
WHERE sla_due_at < now() AND status NOT IN ('SETTLED', 'REJECTED', 'WITHDRAWN')
  AND (:teamId IS NULL OR team_id = :teamId)
GROUP BY assigned_handler_id
```

Merge the two result sets per handler in Java (group the status-count rows into a
`Map<ClaimStatus, Long>`, then attach the matching breach count) rather than one bigger SQL
query - keeps each query legible on its own.

### `GET /api/reports/performance?teamId=&from=&to=`

```sql
SELECT
    COUNT(*) AS closed_count,
    AVG(EXTRACT(EPOCH FROM (c.updated_at - c.created_at)) / 86400.0) AS avg_cycle_days,
    COUNT(*) FILTER (WHERE c.status = 'SETTLED') AS approved_count,
    COUNT(*) FILTER (WHERE c.status = 'REJECTED') AS rejected_count
FROM claim c
WHERE c.status IN ('SETTLED', 'REJECTED')
  AND c.updated_at BETWEEN :from AND :to
  AND (:teamId IS NULL OR c.team_id = :teamId)
```

Cycle time = `updated_at - created_at`. There's no dedicated `closed_at` column, but for a
terminal claim `updated_at` *is* the moment it became terminal (the `Auditable`
`@PreUpdate` stamps it on every change, including the last one) - using it avoids adding a
column for a value that's already there under another name. Approve/reject ratio is
computed in Java as `approvedCount / max(1, rejectedCount)` to avoid a division-by-zero
edge case in SQL.

### Response DTOs (`reporting/dto/`)

```java
record ExposureReportRow(String currency, long openCount, BigDecimal openReserve, BigDecimal paid, BigDecimal outstanding) {}
record WorkloadReportRow(UUID handlerId, String handlerName, Map<ClaimStatus, Long> openByStatus, long slaBreaches) {}
record PerformanceReportRow(long closedCount, double avgCycleDays, long approvedCount, long rejectedCount, double approveRejectRatio) {}
```

---

## Phase 5 — Integration test (Priority 6)

One `@SpringBootTest(webEnvironment = RANDOM_PORT)` class, Testcontainers Postgres *and*
Kafka, `@DynamicPropertySource` pointing `spring.datasource.url` /
`spring.kafka.bootstrap-servers` at the containers. Flyway runs for real against the
Testcontainers Postgres on context startup, so all seed data (claimant 1, policy
`SG-POL-0001`, teams, handlers) is already there - the test submits a *new* claim against
that seeded policy rather than inserting its own fixtures, mirroring every manual curl
walkthrough already run against the dev stack in this session.

**Happy path, driven through `TestRestTemplate`/`WebTestClient` exactly like the curl
commands used throughout Phases 1-2:**

1. `POST /api/claims` as claimant 1 against `SG-POL-0001` → 201, capture `id`.
2. `GET /api/work-queue?status=SUBMITTED` as handler H1 → the new claim appears.
3. `POST /api/claims/{id}/assign` as H1 with `version=0` → `UNDER_ASSESSMENT`.
4. `POST /api/claims/{id}/request-info` as H1 → `AWAITING_INFO`, capture the
   information-request id from the response/`GET .../information-requests`.
5. `POST /api/claims/{id}/information-requests/{reqId}/response` as claimant 1 →
   auto-transitions back to `UNDER_ASSESSMENT`.
6. `PUT /api/claims/{id}/reserves` as H1, `INDEMNITY` within cap and within H1's authority
   limit.
7. `POST /api/claims/{id}/approve` as H1 → `APPROVED`.
8. `POST /api/claims/{id}/settle` as H1 → `SETTLED`, payment recorded.

**Assertions:**

- Final claim row: `status = SETTLED`, `version = 6` (one bump per transition above).
- `claim_status_history` has exactly 6 rows (`null→SUBMITTED` is NOT written by this flow
  since submission's initial row and the 5 transitions above = 6 total; recount against
  the actual code before asserting an exact number) in the right from/to order.
- Every `outbox` row for this claim's `aggregate_id` has `published_at IS NOT NULL` -
  proves the relay actually ran, not just that rows were written.
- At least one *real* consumed Kafka message (a test-only `@KafkaListener` or a manually
  constructed `KafkaConsumer` subscribed to `claims.claim-events`, not a re-read of the
  outbox table) matches the envelope shape for `ClaimSubmitted` and `ClaimSettled`
  specifically - this is the part that actually proves the Kafka leg works, as opposed to
  just the DB-side outbox bookkeeping.

---

## Phase 6 — README and `requests.http`

### README sections

1. **Run it** - `docker compose up --build`, then Swagger UI at `/swagger-ui/index.html`;
   separately, how to run the app from an IDE against compose-hosted Postgres/Kafka
   (`application.yml` already targets `localhost:5433` / `localhost:29092` for exactly
   this).
2. **Architecture** - modular monolith, sync REST + transactional outbox + Kafka, no
   separate read model; package-by-module layout with a one-line purpose per package.
3. **Key design decisions** - pointer to `AI_JOURNAL.md` rather than duplicating it; a
   short list of the ones most likely to come up in review (3 teams not 2, plain UUID FKs
   instead of `@ManyToOne`, full-and-final-only settlement, global claim-number sequence,
   `@JdbcTypeCode` quirk, reserve cap applying to INDEMNITY only).
4. **Out of scope** - real auth, file storage, real notifications, FX conversion, a policy
   service, a separate read model, CDC, a schema registry, per-market SLA/holiday
   calendars, idempotency key (if it never got built - see `AI_JOURNAL.md` for why).
5. **What's next** - this file's contents, summarized to a few bullets per phase.

### `requests.http`

A single `.http` file (IntelliJ/VS Code REST Client syntax) that is the *literal* curl
walkthrough already exercised by hand throughout this session, turned into a reproducible
script: submit → appears in queue → assign → request-info → respond → set reserve →
approve → settle, plus one or two of the rejection paths (wrong role, stale version,
authority limit) so a reviewer can see the error shapes without reading the test code.
Uses `{{claimId}}`-style chained variables so the whole file runs top-to-bottom against a
freshly booted `docker compose up` stack with no manual edits.
