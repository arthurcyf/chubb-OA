# AI Working Journal

This journal tracks, phase by phase, what I accepted from the AI-generated plan as-is, what I
challenged or pushed back on, and what I overrode. The full implementation plan (DDL, package
list, phased commit breakdown, test plan, risks) was produced by Claude in plan mode before any
code was written.

## Planning session (before Phase 0)

**Accepted as-is:** the architecture, tech stack, package structure, data model, state machine,
API surface, and event design exactly as I specified them — the plan only filled gaps and flagged
disagreements, it didn't redesign anything.

**Challenged by the AI, and I agreed:**
- 3 teams (one per seeded market: SG, HK, AU) instead of the "2 teams" I originally wrote. The
  `team` table has a single `market` column, so 2 teams covering 3 markets would need an extra
  routing/mapping layer for no real benefit. Going with 3.
- No `Money` wrapper class — plain `BigDecimal amount` + `String currency` fields everywhere.
  Matches my own "no clever abstractions" instruction.
- Reporting module uses hand-written SQL via `JdbcTemplate`, not JPA entities or claim-module
  repositories — enforces the "never call claims-module internals" rule structurally rather than
  by convention.
- Idempotency key gets a minimal implementation (store + replay, no hash-mismatch handling) and is
  the first thing to cut if time runs out — it's in the schema but not in the priority list, so
  full implementation would be scope creep.

**Decisions the AI made where I'd left the spec implicit (noted, not disputed):**
- Optimistic lock version travels as a `version` field in the request body, not `If-Match`.
- SLA due date = `reported_at + 10 business days` flat, no priority/product tiering.
- Priority defaults to `STANDARD`; no endpoint changes it in this scope.
- Settlement is full-and-final only — settle amount must equal the current indemnity reserve
  exactly, not merely be ≤ it.
- Reserve cap (`<= sum_insured - excess`) enforced whenever a reserve is set; authority-limit
  check enforced only at `approve`.
- Current reserve = latest `reserve_entry` row per `(claim_id, reserve_type)`, via `DISTINCT ON`.
- `document.storage_key` is a server-generated placeholder string (no real storage backend).
- Claim number uses one global sequence, not a per-market/product/year-reset counter.
- Seed data ships as Flyway migrations (`V2`/`V3`), not a dev-profile seeder, for determinism
  across IDE and `docker compose up`.

Full reasoning for each of the above lives in the plan file; this journal records the decision,
not the full argument.

---

_Entries below are appended at the end of each implementation phase, per the plan._

## Phase 0 — project skeleton (commits 254fd91 .. 3b9dc03)

**Accepted as-is:** Java 21 / Spring Boot 3.3.4 / Maven stack, package-by-module layout,
the full V1 DDL from the plan (applied verbatim, one table/index at a time, verified
against the running compose Postgres after every change), and the docker-compose
topology (postgres + single-broker KRaft kafka + app).

**Decisions made during implementation (not pre-specified in the plan, so recording them
here):**
- **No `@ManyToOne`/`@OneToMany` JPA associations** — every foreign key is a plain `UUID`
  field (e.g. `Claim.policyId`, not `Claim.policy`). Avoids lazy-loading/proxy surprises
  and keeps every query's scope explicit; the cost is callers doing their own lookups via
  the related repository when they need the parent row.
- **Lombok** (`@Getter`/`@Setter`/`@NoArgsConstructor` only, never `@Data`) on entities to
  cut getter/setter boilerplate across 11 entities. Not used on DTOs — those stay plain
  records.
- **`currency CHAR(3)` needed `@JdbcTypeCode(SqlTypes.CHAR)`** on the Java field, not just
  `columnDefinition`. Hibernate's schema validator derives the *expected* JDBC type from
  the annotation, not from the DB — `columnDefinition = "CHAR(3)"` alone still expected
  VARCHAR and failed validation against Postgres's actual `bpchar`. Worth remembering for
  review: this is a genuine Hibernate quirk, not a design choice.
- **`created_at`/`updated_at` are stamped in Java** (`@PrePersist`/`@PreUpdate` on a small
  `Auditable` mapped superclass), not by a DB trigger — there's no trigger layer anywhere
  else in this schema, so one trigger just for timestamps would be an inconsistent extra
  mechanism to explain.
- Seeded Postgres on host port 5433 instead of 5432 - a pre-existing local Postgres
  instance (unrelated to this project) already held 5432 on this machine. Purely a local
  dev-environment accommodation; noted here in case review environment differs.

**Verification performed, not just assumed:** every migration and every entity was
checked against a real, running compose-hosted Postgres (`ddl-auto=validate`), including
a full clean-slate `docker compose down -v && docker compose up -d --build` to confirm a
fresh checkout boots unattended with seed data present.

## Phase 1 — submit, queue, assign (commits 2aba8f1 .. 919d1fd)

**Accepted as-is:** the endpoint shapes and status codes from the plan (404/409/422/403),
the `version`-in-body optimistic-locking approach, and the claimant-view-hides-reserves/
internal-notes rule.

**Deferred, per the plan's own prioritization:** the idempotency key on `POST /claims`
was the explicitly-flagged "cut first" item and nothing downstream depends on it, so it's
skipped for now in favor of Phase 2 (state machine + the rest of the transition
endpoints), which is higher-value with the time remaining. Revisit only if Phases 2-6 land
with time to spare.

**Decisions made during implementation:**
- **A claimant requesting another claimant's claim by id gets 404, not 403** - standard
  non-enumeration practice (don't confirm a resource exists to someone who can't see it).
- **`reserves` is `null` (not `[]`) in the claimant's JSON view** when they're not allowed
  to see it, so "hidden" and "empty" are visibly different states to API consumers.
- **Work queue filtering uses one JPQL query with null-means-"don't-filter" predicates**,
  not a `Specification` - four optional filters didn't justify a dynamic-query
  abstraction. Sort is hardcoded to `sla_due_at` ascending; not client-selectable, since
  the brief specifies the sort rather than offering a choice.
- **Assign duplicates one transition rule that `ClaimStateMachine` will also encode in
  Phase 2** (`SUBMITTED -> UNDER_ASSESSMENT`), flagged in `ClaimAssignmentService`'s class
  doc to be refactored onto the state machine once it exists, so there's a single source
  of truth for every transition rather than two.

**Verification performed:** every endpoint was exercised against the live compose stack
for both its happy path and every documented failure path (wrong policyholder, unknown
policy, expired policy, incident outside policy period, incident in the future, wrong
role, missing fields, cross-claimant access, already-assigned, stale version) - not just
unit-tested in isolation.

## Phase 2 completion — reject, settle, withdraw

**Gap found when picking up `SPECS_REMAINING_PHASES.md`:** the spec described Phase 2 as
done, but only request-info / respond / reserve / approve had been built. The state
machine and `TransitionGuardContext` already encoded reject/settle/withdraw, so the
endpoints were added on top of them before starting Phase 3, which needs their events.

**Decisions made during implementation:**
- **Reject reason lives on the status-history row** as `"CODE: note"`, the same shape
  as the seeded rejected claim, so no new column is needed. `reasonCode` is deliberately *not*
  `@NotBlank` on the DTO, so the state machine's REJECT guard remains the single owner of
  that rule (422 `REASON_REQUIRED`, not a 400).
- **Settle** must equal the current indemnity reserve exactly (422
  `SETTLEMENT_AMOUNT_MISMATCH`). It writes a `payment` row and appends a zero INDEMNITY
  reserve entry (again matching the seeded settled claim), which is what makes the exposure
  report's "current reserve = outstanding" true.
- **Withdraw**: another claimant's claim reads as 404 (same non-enumeration rule as the
  detail endpoint), and officers get 403 from the state-machine guard. Any OPEN information
  requests are set to CANCELLED, since nobody will answer them on a withdrawn claim.

## Phase 3 — outbox, Kafka relay, notification

**Accepted as-is:** the envelope shape, the per-event payload fields, `FOR UPDATE SKIP
LOCKED` batching, blocking on the send future for the broker ack, and at-least-once semantics.

**Deviations from the spec, and why:**
- **`ClaimEventRecorder` sits between the services and `OutboxWriter`.** The spec had
  every service inject `OutboxWriter` and pass aggregate type/id/market each time. A
  ten-line claim-module adapter removes that repetition, and `outbox` stays fully generic.
- **Event payloads are one sealed interface of records** (`ClaimEvent`), and the event type
  is the record's simple name, so the type string and the payload class can't drift apart.
- **`OutboxWriter.append` is `@Transactional(propagation = MANDATORY)`.** The spec said
  "no transaction annotation, must run in the caller's transaction". MANDATORY enforces
  that instead of leaving it as a convention.
- **The relay opens its transaction with `TransactionTemplate`**, not `@Transactional`
  on the `@Scheduled` method. This removes any doubt about whether the scheduler invokes
  through the proxy, since the row locks must span the whole batch. The send also has a
  10s timeout, so a dead broker can't hold row locks indefinitely.
- **The `headers` jsonb column is populated** (`eventType`, `market`) and published as
  Kafka record headers, so consumers can filter without parsing the body.
- **`InformationProvided` is emitted on every response**, even when other OPEN requests
  keep the claim in AWAITING_INFO. The information was provided either way.

## Phase 4 — reporting

**Accepted as-is:** manager-only checks, `JdbcTemplate` with hand-written SQL, and the exposure
and workload queries (two workload queries merged in Java).

**Deviations from the spec, and why:**
- **Performance cycle time = terminal status-history `occurred_at` minus `reported_at`**,
  not `updated_at - created_at`. Seeded claims get `created_at`/`updated_at` from the
  migration's `now()`, so the spec's formula reports roughly 0 days for every seeded closed claim.
  `updated_at` would also silently move if a terminal claim row were ever touched again.
  The history row is the actual, immutable closing moment.
- **`openByStatus` is keyed by `String`, not `ClaimStatus`.** This keeps the reporting module
  free of any compile-time dependency on claim-module types.
- **Workload uses `COUNT(c.id)`, not `COUNT(*)`.** With the LEFT JOIN, `COUNT(*)` would
  report 1 open claim for a handler who has none.
- **Optional filters use `CAST(:p AS type) IS NULL`.** Postgres can't infer the type
  of a bare null bind parameter, so the spec's `:market IS NULL` fails at runtime.
- **The performance window is optional, with inclusive dates** that default to the last 30
  days. The effective window is echoed in the response.

## Phase 5 — integration test

`ClaimLifecycleIntegrationTest` (Testcontainers Postgres 16 + `apache/kafka:3.8.0`, the
same images as compose) covers the full happy path plus reject/withdraw guards,
settlement mismatch, and reports against seed data.

- **Version after the happy path is 5, not 6** as the spec guessed. Setting a reserve
  never touches the claim row. History has 6 rows (submission + 5 transitions), as recounted.
- **A ticking test `Clock`** (fixed start of 2026-11-25, +1s per read) replaces the system
  clock. The seeded policy expires 2026-12-31, so a real clock would make the test fail from
  January. A fixed clock would give every history/outbox row the same timestamp and
  make the ordering assertions meaningless.
- The Kafka leg is proven by an independent `KafkaConsumer` (unique group id) that reads
  the topic and checks the full `ClaimSubmitted` / `ClaimSettled` envelopes, including that
  `eventId` equals the outbox row id.

**Verification performed:** `mvn test` passes 78/78. The `requests.http` flow was also
replayed with curl against a fresh `docker compose up --build` stack. Every status
and error code matched, all outbox rows were published, and the notification listener
logged each event in order.

## Phase 6 — README and requests.http

`requests.http` uses VS Code REST Client named-request chaining (`{{assign.response.body.$.version}}`),
so it runs top-to-bottom with no edits. IntelliJ's HTTP client uses a different
response-handler syntax for chaining, so this file targets VS Code only.
