# Architecture

The claims platform is a **modular monolith**:
- commands and queries go over synchronous REST
- domain events go through a **transactional outbox**, relayed to **Kafka**
- there is **no separate read model**: reports query the operational tables directly, from an isolated module

The reasons behind the main choices, and what each one costs, are in [Design decisions](#design-decisions) at
the end. The phase-by-phase reasoning lives in [`AI_JOURNAL.md`](AI_JOURNAL.md). Run instructions are in the
[`README`](README.md).

## System overview

```mermaid
flowchart LR
    subgraph actors["Demo actors"]
        C(["Claimant"])
        H(["Handler"])
        M(["Manager"])
    end

    subgraph app["claims-platform · Spring Boot · :8080"]
        F["AuthStubFilter<br/>/api/*"]
        subgraph reporting
            R["Exposure · Workload · Performance<br/>manager only · JdbcTemplate SQL"]
        end
        subgraph claim
            CTL["REST controllers<br/>/api/claims · /api/work-queue"]
            SVC["Claim services<br/>@Transactional use cases"]
            SM["ClaimStateMachine<br/>transition table + guards"]
            REC["ClaimEventRecorder"]
        end
        subgraph idempotency["common · idempotency"]
            IS["IdempotencyStore<br/>requires caller's transaction"]
            IC["IdempotencyKeyCleanup<br/>@Scheduled hourly"]
        end
        subgraph outbox
            W["OutboxWriter<br/>requires caller's transaction"]
            RL["OutboxRelay<br/>@Scheduled, 1 s after each run"]
        end
        subgraph notification
            L["ClaimEventListener<br/>logs notify claimant"]
        end
    end

    subgraph PG["PostgreSQL 16 · host :5433 · in compose postgres:5432"]
        T[("domain tables<br/>claim · claim_status_history · reserve_entry<br/>payment · information_request · policy<br/>party · handler · team · document · claim_note")]
        I[("idempotency_key")]
        O[("outbox")]
    end

    K{{"Kafka · host :29092 · in compose kafka:9092<br/>claims.claim-events<br/>key = claimId"}}

    C & H & M -->|"X-User-Id + X-Role"| F
    F --> CTL
    F --> R
    CTL --> SVC
    SVC -->|validates| SM
    SVC -->|"writes rows"| T
    SVC -->|"submission with Idempotency-Key"| IS
    IS -->|"same DB transaction"| I
    IC -->|"deletes keys older than 24 h"| I
    SVC -->|"appends event"| REC
    REC --> W
    W -->|"same DB transaction"| O
    RL -->|"polls · FOR UPDATE SKIP LOCKED"| O
    RL -->|"sends, waits for ack"| K
    K -->|consumes| L
    R -.->|"reads via SQL"| T

    classDef hot stroke:#0a6c86,stroke-width:2px
    class SVC,REC,W,O hot
```

The highlighted nodes are the transactional outbox. A claim change and its event row commit together or not at
all. The relay publishes afterwards on its own schedule, so a Kafka outage delays events but never blocks or
loses a claim update.

### Modules

| Package | Responsibility | Talks to |
|---|---|---|
| `common` | Stub auth (`ActorContext`), RFC 7807 errors, `Clock`, business-day maths, shared enums, idempotency keys (`IdempotencyStore`, `IdempotencyKeyCleanup`) | Used by every module. Idempotency writes the `idempotency_key` table |
| `claim` | Claim lifecycle: REST controllers, services, state machine, JPA entities, event payloads | Postgres (JPA), `outbox` (via `ClaimEventRecorder`) |
| `outbox` | Generic transactional outbox: `OutboxWriter`, `OutboxRelay`. Knows nothing about claims | Postgres `outbox` table, Kafka |
| `notification` | Kafka consumer standing in for claimant notifications | Kafka only |
| `reporting` | Manager reports with hand-written SQL | Postgres via `JdbcTemplate`. Never imports `claim` classes |

Module boundaries are enforced by dependency direction, not by convention:
- `outbox` has no claim imports.
- `reporting` reads tables with its own SQL and never touches claim repositories or entities. It could later
  point at a read replica or a projection without changing the claim module.

## Anatomy of a state change

One `approve` call, end to end. The shaded block is the single database transaction: `approve` is
`@Transactional`, so every read, check and write in it runs inside that block, and a request that fails any
check rolls back and writes nothing. Everything after the response is asynchronous.

```mermaid
sequenceDiagram
    autonumber
    actor H as Handler
    participant F as AuthStubFilter
    participant C as ClaimController
    participant S as ClaimTransitionService
    participant SM as ClaimStateMachine
    participant DB as PostgreSQL
    participant R as OutboxRelay
    participant K as Kafka
    participant L as ClaimEventListener

    H->>F: POST /api/claims/{id}/approve (version)
    F->>C: caller from X-User-Id / X-Role stored in ActorContext
    C->>S: approve(id, request)
    rect rgba(10, 108, 134, 0.12)
        Note over S,DB: one DB transaction · any failure rolls it all back
        S->>DB: load claim
        S->>S: ClaimAccessGuard: assigned handler or manager (else 403)
        S->>S: request version = claim version (else 409 STALE_VERSION)
        S->>DB: load current INDEMNITY reserve and acting handler's authority limit
        S->>SM: transition(UNDER_ASSESSMENT, APPROVE, guards)
        SM-->>S: APPROVED (or 422 with a rule code)
        S->>DB: UPDATE claim SET version + 1 WHERE version unchanged (@Version)
        S->>DB: INSERT claim_status_history
        S->>DB: INSERT outbox (ClaimApproved envelope)
    end
    S-->>C: updated claim
    C-->>H: 200 claim detail

    loop 1 s after each run
        R->>DB: lock unpublished batch (FOR UPDATE SKIP LOCKED)
        R->>K: send envelope, key = claimId
        K-->>R: ack
        R->>DB: UPDATE outbox SET published_at
    end
    K->>L: ClaimApproved envelope
    L->>L: log notify claimant
```

**Guarantees this buys:**
- **Atomicity.** `OutboxWriter.append` uses `Propagation.MANDATORY`, so appending an event outside the business
  transaction throws instead of silently publishing a change that might roll back.
- **Ordering per claim, in the normal case.** The Kafka key is the claim id, so all of one claim's events land
  on one partition, and the relay sends them in `created_at` order. Two situations can reorder them: a failed
  send (later rows in the batch still go out), and several relay instances splitting one claim's events
  across batches. See [Transactional outbox](#2-transactional-outbox) for the fix.
- **At-least-once delivery.** If the relay crashes after the broker acks but before it saves `published_at`, the
  event is sent again. The envelope's `eventId` equals the outbox row id and is stable across resends, so
  consumers can dedupe on it.
- **No double publishing when scaled out.** `SKIP LOCKED` lets several app instances run the relay at once,
  each taking a disjoint batch, so no row is sent twice by two instances. Ordering is the caveat above.
- **Concurrent edits.** Every officer action carries the claim `version`. A stale one is rejected with
  `409 STALE_VERSION` before anything is written.

### Event envelope

Published to `claims.claim-events` unchanged from the outbox row's `payload` column:

```json
{
  "eventId": "8a24c28d-1842-4d03-b99f-928de0df077d",
  "eventType": "ClaimSettled",
  "schemaVersion": 1,
  "occurredAt": "2026-11-25T02:00:12Z",
  "claimId": "b9b50f2d-a499-44d5-a20d-ef5c92a07849",
  "market": "SG",
  "payload": { "paidAmount": "12000.00", "currency": "SGD", "remainingReserve": "0.00" }
}
```

| Event | Payload |
|---|---|
| `ClaimSubmitted` | `claimNumber`, `policyNumber`, `productType`, `sumInsured`, `currency` |
| `ClaimAssigned` | `assignedHandlerId` |
| `InformationRequested` | `informationRequestId`, `question`, `dueAt` |
| `InformationProvided` | `informationRequestId` |
| `ReserveChanged` | `reserveType`, `amount` (resulting value, not a delta), `currency` |
| `ClaimApproved` | `indemnityReserve`, `currency` |
| `ClaimRejected` | `reasonCode` |
| `ClaimSettled` | `paidAmount`, `currency`, `remainingReserve` |
| `ClaimWithdrawn` | `fromStatus` |

Amounts are 2-decimal strings plus a currency, never JSON numbers, so no consumer parses money through a float.
The outbox `headers` column (`eventType`, `market`) is also sent as Kafka record headers, so consumers can
filter without parsing the body.

## Claim lifecycle

```mermaid
stateDiagram-v2
    [*] --> SUBMITTED: claimant submits
    SUBMITTED --> UNDER_ASSESSMENT: assign
    UNDER_ASSESSMENT --> AWAITING_INFO: request info
    AWAITING_INFO --> UNDER_ASSESSMENT: claimant responds
    UNDER_ASSESSMENT --> APPROVED: approve
    APPROVED --> SETTLED: settle
    UNDER_ASSESSMENT --> REJECTED: reject
    SUBMITTED --> WITHDRAWN: claimant withdraws
    UNDER_ASSESSMENT --> WITHDRAWN: claimant withdraws
    AWAITING_INFO --> WITHDRAWN: claimant withdraws
    SETTLED --> [*]
    REJECTED --> [*]
    WITHDRAWN --> [*]
```

`ClaimStateMachine` is plain Java with no Spring dependencies. Its transition table is the single source of
truth, and guards add business rules on top:

| Action | Who | Guard (failure code) |
|---|---|---|
| assign | handler, manager | claim must be `SUBMITTED` (409 `ALREADY_ASSIGNED`) |
| request info | assigned handler, manager | none |
| respond | owning claimant | request must still be OPEN (409 `ALREADY_ANSWERED`). Moves back to `UNDER_ASSESSMENT` once no OPEN requests remain |
| approve | assigned handler, manager | positive indemnity reserve (`RESERVE_REQUIRED`), within `sum insured − excess` (`RESERVE_EXCEEDS_CAP`), within the handler's authority limit unless a manager (`AUTHORITY_LIMIT_EXCEEDED`) |
| settle | assigned handler, manager | amount equals the current indemnity reserve, full and final (`SETTLEMENT_AMOUNT_MISMATCH`) |
| reject | assigned handler, manager | reason code present (`REASON_REQUIRED`) |
| withdraw | owning claimant | officers get 403. Open information requests are cancelled |

Any pair not in the table returns `422 INVALID_TRANSITION`.

## Data model

```mermaid
erDiagram
    party ||--o{ policy : holds
    party ||--o| handler : "is staff"
    team ||--o{ handler : employs
    policy ||--o{ claim : covers
    team ||--o{ claim : "routed to"
    handler ||--o{ claim : "assigned"
    claim ||--o{ claim_status_history : "audit trail"
    claim ||--o{ reserve_entry : "append-only"
    claim ||--o{ payment : "settled by"
    claim ||--o{ information_request : asks
    claim ||--o{ claim_note : has
    claim ||--o{ document : has
```

- **Foreign keys are plain UUID columns**, with no JPA `@ManyToOne`. Every lookup is explicit, and there is no
  lazy loading.
- **Reserves are append-only.** The current reserve is the latest row per `(claim_id, reserve_type)`, so setting
  a reserve never touches the claim row or its `version`.
- **`claim` copies `sum_insured`, `excess` and `currency` from the policy** when the claim is submitted, so later
  policy changes can't alter an open claim's cap.
- **`outbox` sits beside the domain tables**, not linked to them. It's keyed by `aggregate_id`, which keeps the
  outbox module generic.

## Design decisions

Each decision below covers the problem it solves, why this option won over the alternatives, what it costs,
and what would make it worth revisiting.

| # | Decision | In one line |
|---|---|---|
| 1 | Synchronous REST for commands and queries | Every caller needs an immediate yes or no, with a reason |
| 2 | Transactional outbox | A claim change and its event can never disagree |
| 3 | Normalised data model, with a few deliberate copies | Each fact is stored once. Money and audit history stay correct |
| 4 | Explicit state machine | Illegal transitions are impossible, and every rule lives in one tested place |
| 5 | No separate read model | Reports are always fresh, with nothing to keep in sync, at the cost of sharing the write database |
| 6 | Kafka for domain events | Other systems react to claims without the claim service knowing about them |

### 1. Synchronous communication

**Decision.** Clients talk to the platform over plain request/response REST. Inside the monolith, modules call
each other in-process. Only events (decision 6) are asynchronous.

**Why.**
- **Every action in this domain needs an immediate answer.** A claimant submitting needs the claim number, or
  the reason it was refused (`POLICY_NOT_ACTIVE`, `INCIDENT_OUTSIDE_POLICY_PERIOD`). A handler approving needs to
  know right away whether the reserve exceeds their authority limit. Under an asynchronous "202 Accepted" model,
  every one of those rejections would need a callback or a polling endpoint.
- **Optimistic locking depends on it.** The `version` check works because the caller learns at once that someone
  else changed the claim (`409 STALE_VERSION`) and can reload. Over a queue, that conflict would surface long
  after the user had moved on.
- **One deployable means no network between modules.** `claim`, `reporting` and `outbox` call each other as Java
  method calls. That removes timeouts, retries, partial failures and service discovery from the request path.

**Trade-offs.**
- **The caller waits on the database.** If Postgres is slow or down, requests are slow or fail. There is no
  buffer.
- **Load spikes hit the database directly.** A catastrophe event (a typhoon in Hong Kong, say) can multiply
  submissions in hours, and nothing smooths that peak.

**When to revisit.** Bulk or burst intake, such as broker batch uploads or catastrophe surges, is the case for an
asynchronous path: accept the submission into a queue, return `202` with a tracking id, and process it at a
controlled rate. Single interactive actions would stay synchronous.

### 2. Transactional outbox

**Problem: the dual write.** A state change must update Postgres *and* publish to Kafka, and those two systems
can't share a transaction:
- **Publish, then commit:** if the commit then fails (a stale version, a constraint), consumers have already seen
  an event for a change that never happened.
- **Commit, then publish:** if the process crashes between the two, or Kafka is down, the change is saved but
  the event is lost forever. Making the request fail when Kafka is down would instead let a messaging outage
  take the claims platform offline.

**Decision.** The event goes into an `outbox` table *in the same database transaction* as the claim change.
`OutboxRelay` reads unpublished rows every second, sends them to Kafka, and marks them published once the broker
acknowledges. Either both the change and its event are saved, or neither is.

**Why this implementation.**
- **`OutboxWriter` uses `Propagation.MANDATORY`.** Calling it outside an existing transaction throws. The rule
  is enforced by the code, not left to convention.
- **A polling relay instead of change data capture (Debezium).** It needs no extra infrastructure (no Kafka
  Connect, no replication slot), it's about 100 lines that are easy to debug, and a one-second poll on a
  partial index (`WHERE published_at IS NULL`) is negligible at this volume.
- **Rejected alternatives:**
  - Spring's `@TransactionalEventListener(AFTER_COMMIT)` publishes after commit, but it still loses the event
    if the process dies in between.
  - Kafka transactions make Kafka writes atomic with each other, not with Postgres.

**Trade-offs.**
- **Latency.** Events trail the change by up to the poll interval (one second).
- **At-least-once delivery.** If the relay crashes after Kafka acks but before it saves `published_at`, the event
  is sent again. Every consumer must be idempotent. `eventId` is stable across resends for exactly this reason.
- **Ordering is best-effort today.** The relay sends in `created_at` order, but two cases can reorder one claim's
  events:
  1. When a send fails, the relay records the error and continues with the rest of the batch, so a later event
     can go out before the failed one is retried.
  2. With several app instances, `SKIP LOCKED` can split one claim's consecutive events across two instances'
     batches.

  The fix is to stop at the first failure for each `aggregate_id`, and to run a single active relay or assign
  claims to relay instances by hash. With one instance and a healthy broker, which is the deployment here,
  order holds.
- **Table growth.** Published rows are never deleted. A cleanup job, or time-based partitioning, is needed
  before production.
- **No dead-letter path.** A row that keeps failing retries forever. A retry limit with a dead-letter state is
  the next hardening step.

### 3. Normalised data model, with deliberate copies

**Decision.** The schema is normalised:
- parties, policies, claims, status history, reserves, payments and information requests each have their own table
- every fact is stored once
- foreign keys are plain UUID columns

Reserves and status history are **append-only**: a new reserve is a new row, never an update.

**Why normalise.**
- **Claims are about money and auditability.** A reserve stored in two places can disagree, and an updated
  reserve loses what it was before. Append-only `reserve_entry` and `claim_status_history` rows record who
  changed what, when and why. Regulators and claim auditors ask for exactly that trail.
- **The workload is write-heavy and transactional.** Each action touches a few rows of one claim, which a
  normalised schema handles efficiently and safely.
- **Plain UUID foreign keys, not JPA associations.** Each query loads exactly what it names. Lazy-loading
  surprises and accidental N+1 queries can't happen.

**Deliberate copies (denormalisation where it pays).**
- **`claim` copies `sum_insured`, `excess`, `currency`, `market` and `product_type` from the policy at
  submission.** This snapshots the cover that applied when the loss was reported, so a later policy endorsement
  can't change an open claim's reserve cap. It also lets the work-queue index
  `(status, market, team_id, sla_due_at)` serve the queue without joining `policy`.
- **The current reserve is *derived*, not copied onto `claim`.** It's the latest `reserve_entry` per type
  (`DISTINCT ON`). That keeps a single source of truth, and it means setting a reserve doesn't bump the claim's
  `version` or conflict with someone editing the claim.

**Trade-offs.**
- **Reads need joins and subqueries.** For example, the exposure report finds each claim's latest reserve with a
  `LATERAL` subquery. That's fine at this size with the existing indexes, but it scales with table size.
- **Snapshotted policy data can go stale.** That's intentional for cover terms, but a correction to a policy
  (a typo in the sum insured) won't reach claims already submitted against it.

**When to revisit.** Heavy analytical reads are the case for a denormalised, report-shaped projection (see
decision 5), not for denormalising the transactional tables.

### 4. State machine

**Decision.** The claim lifecycle is a transition table in `ClaimStateMachine`: 7 states, 9 legal
`(state, action) → state` edges, plus guards for the business rules on specific actions. It's plain Java, with no
Spring and no I/O.

**Why.**
- **Illegal transitions must be impossible, not just unlikely.** Settling a rejected claim or approving a
  withdrawn one is a financial and regulatory error. With one table, anything not listed is rejected
  (`422 INVALID_TRANSITION`), with no `if` chains scattered across services to forget one in.
- **One source of truth.** Assignment originally duplicated a transition rule in its own service. It was moved
  onto the state machine so the lifecycle has one definition.
- **The business rules sit next to the transitions they govern.** The approve guard checks the reserve cap and
  the authority limit. The reject guard requires a reason. The withdraw guard is claimant-only. Each rule is
  found in one place, with one error code.
- **It's exhaustively testable.** Because it's pure Java, `ClaimStateMachineTest` checks every one of the 49
  `(state, action)` combinations against an independently written expected table, plus every guard: 59 tests
  that run in milliseconds.
- **Hand-rolled instead of Spring Statemachine.** At 7 states and 9 edges, a `Map` that fits on one screen is
  easier to read and review than a framework's configuration, persistence and listener model.

**Trade-offs.**
- **Guards need their inputs passed in.** Services gather the reserve, the cap, the authority limit and the
  actor's role into a `TransitionGuardContext`. That object grows as guards are added.
- **No built-in tooling.** There's no generated diagram or transition history. The `claim_status_history` table
  and the diagram in this file stand in for both.
- **A new state is a deliberate code change**: table, guard, tests. That's intended for a regulated lifecycle,
  but it means product teams can't reconfigure the workflow without a release.

**When to revisit.** Per-market or per-product workflows, such as an extra fraud-review state for Australian
property claims, would justify a configurable, data-driven definition or a workflow engine.

### 5. No separate read model: trade-offs

**Decision.** The work queue and the manager reports query the same tables the transactions write to. There is
no CQRS projection, reporting database or replica.

**Benefits.**
- **Always consistent.** A manager's exposure report reflects a reserve the moment it's saved. With a projection
  built from events, reports trail the truth by the projection's lag, and "why doesn't the report match the
  claim?" becomes a support question.
- **Nothing to build, backfill or repair.** A projection needs its own schema, an event consumer, replay tooling,
  and a plan for when it drifts. None of that exists here, because none of it is needed at this scale.
- **Fewer moving parts.** One database to run, back up and reason about.

**Costs.**
- **Reads compete with writes.** Aggregate report queries use the same CPU, I/O and connection pool as claim
  transactions. A heavy month-end report runs on the database that handlers are writing to.
- **Query cost grows with data.** The exposure and workload queries scan open claims, with a per-claim lateral
  lookup. That's fine for thousands of claims and slow for millions.
- **Reports are coupled to the write schema.** Renaming a claim column can break a report's SQL, and the compiler
  won't catch it because the SQL is a string. `ClaimLifecycleIntegrationTest` runs every report against the real
  schema, so it fails the build instead.
- **No per-report shape.** Every report reshapes normalised rows at query time. It can't read a table designed
  for it.

**How the cost of changing this is kept low.** The `reporting` module never imports claim-module classes. It
uses `JdbcTemplate` and its own SQL. Because of that seam, a later change touches only `ReportingRepository`.
The path, in order:
1. Point it at a **read replica**, which removes read/write contention with no code changes beyond the
   datasource.
2. Then build **projections fed from the Kafka topic**. The events already carry the fields the reports need.

**When to revisit.** When report latency, or the reports' share of database load, starts to show in the claim
endpoints' response times.

### 6. Kafka for domain events

**Decision.** Every state change becomes an event on the `claims.claim-events` topic, keyed by claim id. Today
the only consumer is the notification listener.

**Why a broker at all.**
- **Decoupling.** Claims drive many downstream processes: claimant notifications, payments and finance, fraud
  scoring, reinsurance recoveries, the data warehouse, and regulatory reporting. Without events, the claim
  service would call each of them, and each new one would mean a code change, a new failure mode, and slower
  requests. With events, a new consumer subscribes and the claim service doesn't change.
- **Isolation from failure.** A slow or broken consumer can't slow down or fail a claim transaction. It catches
  up from its last offset.

**Why Kafka over a traditional queue (RabbitMQ, SQS).**
- **It's a durable, replayable log, not a delete-on-read queue.** A consumer added next year can replay the
  claim history from the start, within the retention window, to build its own state. The data warehouse can
  rebuild after a bug.
- **Ordering per claim.** Keying by claim id puts all of one claim's events on one partition, so a consumer sees
  `ClaimApproved` before `ClaimSettled`. (The relay caveat in decision 2 applies.)
- **Consumer groups scale independently.** Notification and finance each read at their own pace from the same
  topic, without fan-out configuration.
- **It's the common event-streaming backbone in insurance and finance**, so it fits what downstream teams usually
  already run.

**Trade-offs.**
- **Operational weight.** Brokers, partitions, retention and monitoring. KRaft mode (no ZooKeeper) reduces this,
  and the compose file runs a single broker with no replication, which is suitable for development only.
- **Overkill for one consumer today.** With only a logging listener, a database table or in-process events would
  do. Kafka is chosen for the consumers a claims platform predictably grows, and the outbox keeps the claim side
  independent of it either way.
- **Schema evolution isn't enforced.** Each envelope carries `schemaVersion`, but there's no schema registry, so
  a breaking payload change won't be caught before consumers see it. Adding Avro or JSON Schema with a registry
  is the step once more than one team consumes the topic.
- **At-least-once delivery means consumers must dedupe**, using `eventId`.
