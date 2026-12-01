# APAC Claims Platform (take-home)

Backend for submitting, assessing, reserving, approving and settling motor/property
insurance claims across APAC markets. Java 21, Spring Boot 3.3, Postgres 16, Kafka 3.8.

## 1. Run it

### Prerequisites

- **Docker** (Docker Desktop or equivalent) for Postgres, Kafka and the app container
- **Java 21** and **Maven 3.9+**, only if you run the app or the tests outside Docker
- **curl** and [**jq**](https://jqlang.github.io/jq/) for the demo in section 2 (`brew install jq`)

The stack uses host ports **8080** (API), **5433** (Postgres) and **29092** (Kafka), so they
must be free.

### Everything in Docker

```bash
docker compose up --build -d     # build the app image and start Postgres, Kafka and the app
docker compose logs -f app       # optional: follow the app's logs (Ctrl+C to stop following)
```

It's ready when the health check returns `UP`:

```bash
curl -s http://localhost:8080/actuator/health
# {"status":"UP","groups":["liveness","readiness"]}
```

- API: `http://localhost:8080/api/...`
- Swagger UI: http://localhost:8080/swagger-ui/index.html
- Health: http://localhost:8080/actuator/health

Flyway applies the schema and seed data (teams, handlers, claimants, policies and seven
sample claims in every status) on first boot.

| To... | Run |
|---|---|
| Stop everything, keep the data | `docker compose down` |
| Stop and wipe the database (fresh seed data on next start) | `docker compose down -v` |
| Rebuild the app after a code change | `docker compose up --build -d app` |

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

The seeded policies end on 2026-12-31. After that date, new submissions against them are
rejected with `POLICY_NOT_ACTIVE`, and the seed data's policy dates need moving forward.

### App from the IDE, infrastructure in Docker

```bash
docker compose up -d postgres kafka
mvn spring-boot:run          # or run ClaimsPlatformApplication from the IDE
```

`application.yml` already targets the compose-hosted services on the host
(`localhost:5433` for Postgres, since 5432 was taken on the dev machine, and
`localhost:29092` for Kafka's host listener). If the `app` container is also running,
stop it first (`docker compose stop app`), because both want port 8080.

### Tests

```bash
mvn test
```

Unit tests cover the state machine (every status × action pair), submission and reserve
rules, and the claimant/officer view mapping. `ClaimLifecycleIntegrationTest` boots the full
app against Testcontainers Postgres + Kafka (Docker must be running). It drives the whole
lifecycle over HTTP, then asserts the DB rows, the outbox bookkeeping, and the envelopes
actually consumed from Kafka.

## 2. Demo: follow one request (a handler approves a claim)

This walks one claim from submission to approval, then follows the approval through every
part of the system: the HTTP response, the database, the outbox, Kafka, and the
notification consumer. Start the stack first (section 1). All commands run from the
repository root, in **one terminal session**, because later steps reuse shell variables.

```mermaid
sequenceDiagram
    autonumber
    actor H as Handler
    participant API as Claims API
    participant DB as PostgreSQL
    participant R as OutboxRelay
    participant K as Kafka
    participant L as ClaimEventListener

    H->>API: POST /api/claims/{id}/approve (version)
    API->>DB: UPDATE claim + INSERT history + INSERT outbox (one transaction)
    API-->>H: 200 APPROVED
    R->>DB: poll unpublished outbox rows (every 1 s)
    R->>K: publish ClaimApproved, key = claimId
    K->>L: deliver event
    L->>L: log "notify claimant"
```

### Step 0: set up shell variables

```bash
BASE=http://localhost:8080
CLAIMANT=40000000-0000-0000-0000-000000000001   # Rachel Koh
HANDLER=10000000-0000-0000-0000-000000000001    # Alice Tan, authority limit SGD 20,000
```

### Step 1: the claimant submits a claim

```bash
CLAIM_ID=$(curl -s -X POST $BASE/api/claims \
  -H "X-User-Id: $CLAIMANT" -H "X-Role: CLAIMANT" -H "Content-Type: application/json" \
  -d '{"policyNumber":"SG-POL-0001","incidentDate":"2026-11-20",
       "lossDescription":"Rear bumper damaged by a reversing van.","lossLocation":"Orchard Road, Singapore"}' \
  | jq -r .id)
echo $CLAIM_ID
```

The claim starts as `SUBMITTED` at `version` 0. `ClaimSubmissionService` checks that the
policy is active and belongs to the caller, and writes the claim, a status-history row and a
`ClaimSubmitted` outbox row in one transaction.

### Step 2: the handler assigns the claim to themself

```bash
curl -s -X POST $BASE/api/claims/$CLAIM_ID/assign \
  -H "X-User-Id: $HANDLER" -H "X-Role: HANDLER" -H "Content-Type: application/json" \
  -d '{"version":0}' | jq '{status, version, assignedHandlerId}'
```

```json
{ "status": "UNDER_ASSESSMENT", "version": 1, "assignedHandlerId": "30000000-0000-0000-0000-000000000001" }
```

Every officer action sends the `version` it last saw. Changing the claim row bumps the
version to 1.

### Step 3: the handler sets the indemnity reserve

Approval requires a positive reserve, so the handler sets aside SGD 12,000. That's within the
policy's cap (50,000 sum insured − 500 excess) and within Alice's 20,000 authority limit.

```bash
curl -s -X PUT $BASE/api/claims/$CLAIM_ID/reserves \
  -H "X-User-Id: $HANDLER" -H "X-Role: HANDLER" -H "Content-Type: application/json" \
  -d '{"reserveType":"INDEMNITY","amount":12000.00,"reason":"Workshop quote received."}' \
  | jq '{status, version, reserves}'
```

The `version` stays at **1**. Reserves are append-only rows in `reserve_entry`, so setting
one never touches the claim row.

### Step 4: the handler approves

```bash
curl -s -X POST $BASE/api/claims/$CLAIM_ID/approve \
  -H "X-User-Id: $HANDLER" -H "X-Role: HANDLER" -H "Content-Type: application/json" \
  -d '{"version":1}' | jq '{status, version}'
```

```json
{ "status": "APPROVED", "version": 2 }
```

What happened inside that one request:

1. **`AuthStubFilter`** read the `X-User-Id` / `X-Role` headers and stored the caller in
   `ActorContext`.
2. **`ClaimController.approve`** passed the request to `ClaimTransitionService.approve`.
3. **`ClaimAccessGuard`** checked that Alice is the handler assigned to this claim.
4. **The version check** confirmed that `1` is still the claim's current version.
5. **`ClaimStateMachine`** confirmed that `UNDER_ASSESSMENT → APPROVE` is a legal transition,
   then ran the approve guards: the reserve is positive, within the cap, and within Alice's
   authority limit.
6. **In one database transaction**, the service updated the claim (status `APPROVED`,
   version 2), inserted a `claim_status_history` row, and inserted a `ClaimApproved` row
   into `outbox` through `ClaimEventRecorder` → `OutboxWriter`.
7. **`ClaimViewMapper`** built the JSON response.

Kafka isn't involved yet. The event is only a row in the `outbox` table at this point.

### Step 5: see the guards reject bad requests

A stale version (another user changed the claim since you loaded it):

```bash
curl -s -X POST $BASE/api/claims/$CLAIM_ID/approve \
  -H "X-User-Id: $HANDLER" -H "X-Role: HANDLER" -H "Content-Type: application/json" \
  -d '{"version":0}' | jq '{status, code}'
# { "status": 409, "code": "STALE_VERSION" }
```

Approving a claim that's already approved (not in the state machine's transition table):

```bash
curl -s -X POST $BASE/api/claims/$CLAIM_ID/approve \
  -H "X-User-Id: $HANDLER" -H "X-Role: HANDLER" -H "Content-Type: application/json" \
  -d '{"version":2}' | jq '{status, code}'
# { "status": 422, "code": "INVALID_TRANSITION" }
```

For the authority-limit rule (a handler can't approve above SGD 20,000, but a manager can),
see steps 17 to 19 in [`requests.http`](requests.http).

### Step 6: follow the approval into the database

```bash
docker compose exec -T postgres psql -U claims -d claims \
  -c "SELECT status, version FROM claim WHERE id = '$CLAIM_ID';" \
  -c "SELECT from_status, to_status, occurred_at FROM claim_status_history WHERE claim_id = '$CLAIM_ID' ORDER BY occurred_at;" \
  -c "SELECT event_type, published_at IS NOT NULL AS published FROM outbox WHERE aggregate_id = '$CLAIM_ID' ORDER BY created_at;"
```

```text
  status  | version
----------+---------
 APPROVED |       2

   from_status    |    to_status
------------------+------------------
                  | SUBMITTED
 SUBMITTED        | UNDER_ASSESSMENT
 UNDER_ASSESSMENT | APPROVED

   event_type   | published
----------------+-----------
 ClaimSubmitted | t
 ClaimAssigned  | t
 ReserveChanged | t
 ClaimApproved  | t
```

- The **status history** is the audit trail, one row per transition.
- The **outbox** has one row per event. `published = t` means `OutboxRelay` (which polls every
  second) has sent the row to Kafka and Kafka acknowledged it. If you query within a second of
  approving, rows may still show `f`. Run the query again a moment later and they flip to `t`.
  That gap is the outbox at work: the API responded before Kafka was involved at all.
- The rejected requests from step 5 left no rows behind.

### Step 7: see the event on Kafka

```bash
docker compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic claims.claim-events \
  --from-beginning --property print.key=true --timeout-ms 8000 2>/dev/null \
  | grep "$CLAIM_ID" | grep ClaimApproved
```

```text
<claim id>	{"market": "SG", "claimId": "<claim id>", "eventId": "...", "payload": {"currency": "SGD", "indemnityReserve": "12000.00"}, "eventType": "ClaimApproved", "occurredAt": "...", "schemaVersion": 1}
```

The text before the tab is the Kafka **key**, which is the claim ID. All of one claim's
events share a key, so Kafka keeps them in order. The `eventId` matches the outbox row's ID,
which lets consumers spot duplicates.

### Step 8: see the consumer react

```bash
docker compose logs app | grep "$CLAIM_ID" | grep notify
```

```text
... ClaimEventListener : notify claimant of claim <claim id>: ClaimSubmitted (eventId ...)
... ClaimEventListener : notify claimant of claim <claim id>: ClaimAssigned (eventId ...)
... ClaimEventListener : notify claimant of claim <claim id>: ReserveChanged (eventId ...)
... ClaimEventListener : notify claimant of claim <claim id>: ClaimApproved (eventId ...)
```

`ClaimEventListener` stands in for a real notification service (email, SMS). It runs in the
same app but receives events only through Kafka, exactly as a separate service would.

### Optional: finish the lifecycle

Settle the claim. The amount must equal the current indemnity reserve (full and final):

```bash
curl -s -X POST $BASE/api/claims/$CLAIM_ID/settle \
  -H "X-User-Id: $HANDLER" -H "X-Role: HANDLER" -H "Content-Type: application/json" \
  -d '{"amount":12000.00,"reference":"PAY-SG-DEMO-0001","version":2}' | jq '{status, version}'
# { "status": "SETTLED", "version": 3 }
```

## 3. Architecture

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
