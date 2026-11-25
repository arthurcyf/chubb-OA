# Architecture

The claims platform is a **modular monolith**:
- commands and queries go over synchronous REST
- domain events go through a **transactional outbox**, relayed to **Kafka**
- there is **no separate read model**: reports query the operational tables directly, from an isolated module

Design reasoning for each decision lives in [`AI_JOURNAL.md`](AI_JOURNAL.md). Run instructions are in the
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
        subgraph outbox
            W["OutboxWriter<br/>requires caller's transaction"]
            RL["OutboxRelay<br/>@Scheduled every 1 s"]
        end
        subgraph notification
            L["ClaimEventListener<br/>logs notify claimant"]
        end
    end

    subgraph PG["PostgreSQL 16 · :5433"]
        T[("claim · claim_status_history<br/>reserve_entry · payment<br/>information_request")]
        O[("outbox")]
    end

    K{{"Kafka · :29092<br/>claims.claim-events<br/>key = claimId"}}

    C & H & M -->|"X-User-Id + X-Role"| F
    F --> CTL
    F --> R
    CTL --> SVC
    SVC -->|validates| SM
    SVC -->|"writes rows"| T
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
| `common` | Stub auth (`ActorContext`), RFC 7807 errors, `Clock`, business-day maths, shared enums | Used by every module |
| `claim` | Claim lifecycle: REST controllers, services, state machine, JPA entities, event payloads | Postgres (JPA), `outbox` (via `ClaimEventRecorder`) |
| `outbox` | Generic transactional outbox: `OutboxWriter`, `OutboxRelay`. Knows nothing about claims | Postgres `outbox` table, Kafka |
| `notification` | Kafka consumer standing in for claimant notifications | Kafka only |
| `reporting` | Manager reports with hand-written SQL | Postgres via `JdbcTemplate`. Never imports `claim` classes |

Module boundaries are enforced by dependency direction, not by convention:
- `outbox` has no claim imports.
- `reporting` reads tables with its own SQL and never touches claim repositories or entities. It could later
  point at a read replica or a projection without changing the claim module.

## Anatomy of a state change

One `approve` call, end to end. The shaded block is the single database transaction. Everything after the
response is asynchronous.

```mermaid
sequenceDiagram
    autonumber
    actor H as Handler
    participant F as AuthStubFilter
    participant S as ClaimTransitionService
    participant SM as ClaimStateMachine
    participant DB as PostgreSQL
    participant R as OutboxRelay
    participant K as Kafka
    participant L as ClaimEventListener

    H->>F: POST /api/claims/{id}/approve (version)
    F->>S: approve(id, request) with actor set
    S->>DB: load claim and current INDEMNITY reserve
    S->>SM: transition(UNDER_ASSESSMENT, APPROVE, guards)
    SM-->>S: APPROVED (or 422 with a rule code)
    rect rgba(10, 108, 134, 0.12)
        Note over S,DB: one DB transaction
        S->>DB: UPDATE claim (version + 1)
        S->>DB: INSERT claim_status_history
        S->>DB: INSERT outbox (ClaimApproved envelope)
    end
    S-->>H: 200 claim detail

    loop every 1 s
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
- **Ordering per claim.** The Kafka key is the claim id, so all of one claim's events land on one partition in
  order.
- **At-least-once delivery.** If the relay crashes after the broker acks but before it saves `published_at`, the
  event is sent again. The envelope's `eventId` equals the outbox row id and is stable across resends, so
  consumers can dedupe on it.
- **Safe scaling.** `SKIP LOCKED` lets several app instances run the relay at once, each taking a disjoint
  batch.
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

## Deployment

```mermaid
flowchart LR
    host["Host machine<br/>browser · curl · IDE"]
    subgraph compose["docker compose"]
        app["app<br/>eclipse-temurin:21-jre<br/>:8080"]
        pg[("postgres:16<br/>host :5433 → 5432")]
        kafka{{"apache/kafka:3.8.0 · KRaft<br/>kafka:9092 inside compose<br/>localhost:29092 from host"}}
    end
    host -->|"HTTP :8080"| app
    app -->|"postgres:5432"| pg
    app -->|"kafka:9092"| kafka
    host -.->|"IDE run: localhost:5433"| pg
    host -.->|"IDE run: localhost:29092"| kafka
```

- **Inside compose**, the app uses the `docker` profile and reaches the other services by service name.
- **From the IDE**, `application.yml` targets the host-mapped ports instead. Postgres sits on 5433 because 5432
  was already taken on the development machine.
- **Kafka** runs a single KRaft broker with topic auto-creation on, so `claims.claim-events` needs no
  provisioning.
- **Flyway** applies the schema and seed data on startup.
