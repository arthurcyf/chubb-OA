# APAC Claims Platform (take-home)

Backend for submitting, assessing, reserving, approving and settling motor/property
insurance claims across APAC markets. Java 21, Spring Boot 3.3, Postgres 16, Kafka 3.8.

## 1. Run it

### Everything in Docker

```bash
docker compose up --build
```

- API: `http://localhost:8080/api/...`
- Swagger UI: http://localhost:8080/swagger-ui/index.html
- Health: http://localhost:8080/actuator/health

Flyway applies the schema and seed data (teams, handlers, claimants, policies and seven
sample claims in every status) on first boot. Reset with `docker compose down -v`.

Auth is stubbed: every `/api/*` call needs `X-User-Id` (a seeded party UUID) and `X-Role`
(`CLAIMANT`, `HANDLER` or `MANAGER`). [`requests.http`](requests.http) is a complete
top-to-bottom walkthrough (happy path, error shapes and reports) for the VS Code
[REST Client](https://marketplace.visualstudio.com/items?itemName=humao.rest-client)
extension. It runs against a freshly booted stack with no manual edits.

| Seeded actor | Party id | Notes |
|---|---|---|
| Rachel Koh (claimant) | `40000000-0000-0000-0000-000000000001` | holds `SG-POL-0001` (SGD 50k / 500 excess) |
| Alice Tan (SG handler) | `10000000-0000-0000-0000-000000000001` | authority limit SGD 20,000 |
| Benny Wong (HK handler) | `10000000-0000-0000-0000-000000000002` | authority limit HKD 300,000 |
| Marcus Lee (SG manager) | `10000000-0000-0000-0000-000000000005` | can approve above handler limits, sees reports |

### App from the IDE, infrastructure in Docker

```bash
docker compose up -d postgres kafka
mvn spring-boot:run          # or run ClaimsPlatformApplication from the IDE
```

`application.yml` already targets the compose-hosted services on the host
(`localhost:5433` for Postgres, since 5432 was taken on the dev machine, and
`localhost:29092` for Kafka's host listener).

### Tests

```bash
mvn test
```

Unit tests cover the state machine (every status × action pair), submission and reserve
rules, and the claimant/officer view mapping. `ClaimLifecycleIntegrationTest` boots the full
app against Testcontainers Postgres + Kafka (Docker must be running). It drives the whole
lifecycle over HTTP, then asserts the DB rows, the outbox bookkeeping, and the envelopes
actually consumed from Kafka.

## 2. Architecture

A **modular monolith**: synchronous REST for commands and queries, a **transactional
outbox** relayed to **Kafka** for domain events, and **no separate read model** (reports
query the OLTP tables directly through an isolated module).

See [`ARCHITECTURE.md`](ARCHITECTURE.md) for the full picture: a sequence diagram of one state change,
the event catalogue, transition guards, the data model, and the reasoning behind each design decision.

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

The highlighted nodes are the transactional outbox: a claim change and its event row commit
together or not at all, and the relay publishes afterwards on its own schedule, so a Kafka
outage delays events but never blocks or loses a claim update. Delivery is at-least-once;
consumers dedupe on `eventId`.

### Claim lifecycle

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

Guards on top of the transition table: **approve** needs a positive indemnity reserve within
`sum insured − excess` and within the handler's authority limit (a manager can override);
**settle** must pay exactly the current reserve; **reject** needs a reason code. Every officer
action also checks the claim's `version`, so a stale edit returns `409 STALE_VERSION`.

### Packages

| Package | Purpose |
|---|---|
| `claim.web` | REST controllers and the claimant/officer view mapper |
| `claim.service` | Use cases: submission, assignment, transitions, reserves, queries, work queue |
| `claim.statemachine` | The transition table and guards. Pure Java, no Spring |
| `claim.event` | Event payload records and the claim-to-outbox adapter |
| `claim.entity` / `repository` / `dto` / `enums` | JPA entities (plain UUID FKs), Spring Data repos, request/response records |
| `outbox` | Generic transactional outbox: entity, writer, and Kafka relay. Knows nothing about claims |
| `notification` | Kafka consumer standing in for claimant notifications (logs) |
| `reporting` | Manager reports via hand-written SQL on `JdbcTemplate`. Never touches claim-module classes |
| `common` | Stub auth, RFC 7807 error handling, clock, business-day maths, shared enums |

### Endpoints

| Method | Path | Who |
|---|---|---|
| `POST` | `/api/claims` (optional `Idempotency-Key` header) | claimant |
| `GET` | `/api/claims?mine=true` | claimant (own claims) |
| `GET` | `/api/claims/{id}` | claimant (own), officers |
| `GET` | `/api/work-queue?status=&market=&productType=&assigned=me\|unassigned` | officers |
| `POST` | `/api/claims/{id}/assign` | officers (self-assign) |
| `POST` | `/api/claims/{id}/request-info` | assigned handler / manager |
| `GET` | `/api/claims/{id}/information-requests` | claimant (own), officers |
| `POST` | `/api/claims/{id}/information-requests/{reqId}/response` | claimant |
| `PUT` | `/api/claims/{id}/reserves` | assigned handler / manager |
| `POST` | `/api/claims/{id}/approve` · `/reject` · `/settle` | assigned handler / manager |
| `POST` | `/api/claims/{id}/withdraw` | claimant |
| `GET` | `/api/reports/exposure` · `/workload` · `/performance` | manager |

Claim submission accepts an optional `Idempotency-Key` header (1 to 100 characters, scoped to the
caller). Retrying with the same key and body returns the original `201` with
`Idempotent-Replayed: true` instead of creating a second claim. The same key with a different body
returns `422 IDEMPOTENCY_KEY_REUSED`. A failed submission doesn't keep the key, so the client can fix
the request and retry with it. Keys are kept for 24 hours (`claims.idempotency.retention`); an hourly
job deletes older ones, after which the same key counts as a new request.

Errors are `application/problem+json` with a machine-readable `code`: 400 validation,
401 missing auth headers, 403 wrong role/ownership, 404 not found (also used for another
claimant's claim), 409 `STALE_VERSION` / `ALREADY_ASSIGNED`, and 422 for business rules
(`INVALID_TRANSITION`, `RESERVE_EXCEEDS_CAP`, `AUTHORITY_LIMIT_EXCEEDED`,
`SETTLEMENT_AMOUNT_MISMATCH`, `REASON_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`, ...).

### Events

Every state change appends one event to `outbox` in the same transaction. Each event
travels in this envelope, published unchanged with the claim id as the Kafka key, so
events stay ordered per claim:

```json
{ "eventId": "…", "eventType": "ClaimSettled", "schemaVersion": 1, "occurredAt": "…",
  "claimId": "…", "market": "SG",
  "payload": { "paidAmount": "12000.00", "currency": "SGD", "remainingReserve": "0.00" } }
```

Event types: `ClaimSubmitted`, `ClaimAssigned`, `InformationRequested`,
`InformationProvided`, `ReserveChanged`, `ClaimApproved`, `ClaimRejected`, `ClaimSettled`,
`ClaimWithdrawn`. Amounts are 2dp strings plus a currency. Delivery is at-least-once, so
consumers dedupe on `eventId`.
