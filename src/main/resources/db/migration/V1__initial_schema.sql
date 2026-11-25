CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ===== party =====
CREATE TABLE party (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    type       VARCHAR(10) NOT NULL CHECK (type IN ('CLAIMANT','STAFF')),
    name       VARCHAR(200) NOT NULL,
    email      VARCHAR(200) NOT NULL,
    phone      VARCHAR(50),
    market     VARCHAR(2) NOT NULL CHECK (market IN ('SG','HK','MY','TH','AU','PH')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- ===== team =====
CREATE TABLE team (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    market     VARCHAR(2) NOT NULL CHECK (market IN ('SG','HK','MY','TH','AU','PH')),
    name       VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- ===== handler =====
CREATE TABLE handler (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    party_id        UUID NOT NULL REFERENCES party(id),
    team_id         UUID NOT NULL REFERENCES team(id),
    role            VARCHAR(10) NOT NULL CHECK (role IN ('HANDLER','MANAGER')),
    authority_limit NUMERIC(18,2) NOT NULL,
    currency        CHAR(3) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX idx_handler_party ON handler (party_id);
CREATE INDEX idx_handler_team ON handler (team_id);

-- ===== policy =====
CREATE TABLE policy (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    policy_number   VARCHAR(50) NOT NULL UNIQUE,
    holder_party_id UUID NOT NULL REFERENCES party(id),
    market          VARCHAR(2) NOT NULL CHECK (market IN ('SG','HK','MY','TH','AU','PH')),
    product_type    VARCHAR(10) NOT NULL CHECK (product_type IN ('MOTOR','PROPERTY')),
    sum_insured     NUMERIC(18,2) NOT NULL,
    excess          NUMERIC(18,2) NOT NULL,
    currency        CHAR(3) NOT NULL,
    start_date      DATE NOT NULL,
    end_date        DATE NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_policy_holder ON policy (holder_party_id);

-- ===== claim =====
CREATE SEQUENCE claim_number_seq START 1;

CREATE TABLE claim (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    claim_number        VARCHAR(30) NOT NULL UNIQUE,
    policy_id           UUID NOT NULL REFERENCES policy(id),
    claimant_id         UUID NOT NULL REFERENCES party(id),
    market              VARCHAR(2) NOT NULL CHECK (market IN ('SG','HK','MY','TH','AU','PH')),
    product_type        VARCHAR(10) NOT NULL CHECK (product_type IN ('MOTOR','PROPERTY')),
    sum_insured         NUMERIC(18,2) NOT NULL,
    excess              NUMERIC(18,2) NOT NULL,
    currency            CHAR(3) NOT NULL,
    status              VARCHAR(20) NOT NULL CHECK (status IN
        ('SUBMITTED','UNDER_ASSESSMENT','AWAITING_INFO','APPROVED','SETTLED','REJECTED','WITHDRAWN')),
    incident_date       DATE NOT NULL,
    reported_at         TIMESTAMPTZ NOT NULL,
    loss_description    TEXT NOT NULL,
    loss_location       VARCHAR(200),
    assigned_handler_id UUID REFERENCES handler(id),
    team_id             UUID NOT NULL REFERENCES team(id),
    priority            VARCHAR(10) NOT NULL DEFAULT 'STANDARD' CHECK (priority IN ('STANDARD','HIGH')),
    sla_due_at          TIMESTAMPTZ NOT NULL,
    version             BIGINT NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_claim_queue ON claim (status, market, team_id, sla_due_at);
CREATE INDEX idx_claim_handler_status ON claim (assigned_handler_id, status);
CREATE INDEX idx_claim_unassigned_submitted ON claim (sla_due_at)
    WHERE status = 'SUBMITTED' AND assigned_handler_id IS NULL;
CREATE INDEX idx_claim_policy ON claim (policy_id);
CREATE INDEX idx_claim_claimant ON claim (claimant_id);

-- ===== claim_status_history (append-only) =====
CREATE TABLE claim_status_history (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    claim_id    UUID NOT NULL REFERENCES claim(id),
    from_status VARCHAR(20),
    to_status   VARCHAR(20) NOT NULL,
    actor_id    UUID REFERENCES party(id),
    reason      VARCHAR(500),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_claim_status_history_claim ON claim_status_history (claim_id);

-- ===== reserve_entry (append-only; current = latest per type) =====
CREATE TABLE reserve_entry (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    claim_id     UUID NOT NULL REFERENCES claim(id),
    reserve_type VARCHAR(10) NOT NULL CHECK (reserve_type IN ('INDEMNITY','EXPENSE')),
    amount       NUMERIC(18,2) NOT NULL CHECK (amount >= 0),
    currency     CHAR(3) NOT NULL,
    set_by       UUID NOT NULL REFERENCES party(id),
    reason       VARCHAR(500),
    set_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_reserve_entry_claim ON reserve_entry (claim_id);

-- ===== payment =====
CREATE TABLE payment (
    id        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    claim_id  UUID NOT NULL REFERENCES claim(id),
    amount    NUMERIC(18,2) NOT NULL CHECK (amount > 0),
    currency  CHAR(3) NOT NULL,
    reference VARCHAR(100),
    paid_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_payment_claim ON payment (claim_id);

-- ===== information_request =====
CREATE TABLE information_request (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    claim_id      UUID NOT NULL REFERENCES claim(id),
    requested_by  UUID NOT NULL REFERENCES party(id),
    question      TEXT NOT NULL,
    due_at        TIMESTAMPTZ,
    status        VARCHAR(10) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','ANSWERED','CANCELLED')),
    response_text TEXT,
    responded_at  TIMESTAMPTZ,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_information_request_claim ON information_request (claim_id);

-- ===== document (metadata only) =====
CREATE TABLE document (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    claim_id                UUID NOT NULL REFERENCES claim(id),
    information_request_id UUID REFERENCES information_request(id),
    filename                VARCHAR(255) NOT NULL,
    content_type            VARCHAR(100) NOT NULL,
    storage_key              VARCHAR(255) NOT NULL,
    uploaded_by              UUID NOT NULL REFERENCES party(id),
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_document_claim ON document (claim_id);

-- ===== claim_note =====
CREATE TABLE claim_note (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    claim_id   UUID NOT NULL REFERENCES claim(id),
    author_id  UUID NOT NULL REFERENCES party(id),
    body       TEXT NOT NULL,
    internal   BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_claim_note_claim ON claim_note (claim_id);

-- ===== outbox =====
CREATE TABLE outbox (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_type VARCHAR(50) NOT NULL,
    aggregate_id   UUID NOT NULL,
    event_type     VARCHAR(50) NOT NULL,
    schema_version INT NOT NULL DEFAULT 1,
    topic          VARCHAR(100) NOT NULL,
    payload        JSONB NOT NULL,
    headers        JSONB,
    occurred_at    TIMESTAMPTZ NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at   TIMESTAMPTZ,
    attempts       INT NOT NULL DEFAULT 0,
    last_error     TEXT
);
CREATE INDEX idx_outbox_unpublished ON outbox (created_at) WHERE published_at IS NULL;

-- ===== idempotency_key =====
CREATE TABLE idempotency_key (
    key             VARCHAR(100) PRIMARY KEY,
    request_hash    VARCHAR(64) NOT NULL,
    response_status INT,
    response_body   JSONB,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
