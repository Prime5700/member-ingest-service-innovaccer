-- Service schema. Every table except tenants carries tenant_id.
CREATE TABLE tenants (
    id          UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    name        TEXT        NOT NULL UNIQUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE api_keys (
    id          BIGSERIAL   PRIMARY KEY,
    tenant_id   UUID        NOT NULL REFERENCES tenants (id),
    key_hash    TEXT        NOT NULL UNIQUE,          -- hex SHA-256 of the raw key
    role        TEXT        NOT NULL CHECK (role IN ('ingest', 'reader', 'admin')),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at  TIMESTAMPTZ
);
CREATE INDEX api_keys_tenant_idx ON api_keys (tenant_id);

CREATE TABLE ingest_runs (
    id           UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id    UUID        NOT NULL REFERENCES tenants (id),
    kind         TEXT        NOT NULL CHECK (kind IN ('members', 'claims')),
    source       TEXT        NOT NULL,
    file_hash    TEXT        NOT NULL,
    status       TEXT        NOT NULL CHECK (status IN ('running', 'succeeded', 'failed')),
    received     INT         NOT NULL DEFAULT 0,
    inserted     INT         NOT NULL DEFAULT 0,
    unchanged    INT         NOT NULL DEFAULT 0,
    merged       INT         NOT NULL DEFAULT 0,
    rejected     INT         NOT NULL DEFAULT 0,
    error_code   TEXT,                                -- never contains PHI
    started_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at  TIMESTAMPTZ
);
CREATE INDEX ingest_runs_tenant_started_idx ON ingest_runs (tenant_id, started_at DESC);

-- Raw source rows. Payloads are never overwritten; identical content seen in a later
-- snapshot only raises snapshot_date.
CREATE TABLE source_records (
    id            BIGSERIAL   PRIMARY KEY,
    tenant_id     UUID        NOT NULL REFERENCES tenants (id),
    source        TEXT        NOT NULL,
    mbr_id        TEXT        NOT NULL,
    content_hash  TEXT        NOT NULL,
    payload       JSONB       NOT NULL,
    snapshot_date DATE        NOT NULL,
    golden_id     UUID,
    match_reason  TEXT,
    first_run_id  UUID        NOT NULL REFERENCES ingest_runs (id),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, source, mbr_id, content_hash)
);
CREATE INDEX source_records_mbr_idx ON source_records (tenant_id, mbr_id);
CREATE INDEX source_records_golden_idx ON source_records (tenant_id, golden_id);

-- Rebuilt from source_records and claims on every ingest; never patched.
CREATE TABLE golden_members (
    golden_id             UUID        PRIMARY KEY,
    tenant_id             UUID        NOT NULL REFERENCES tenants (id),
    -- match fields (normalised)
    first_name_key        TEXT        NOT NULL,       -- canonical first name after nickname map
    last_name_key         TEXT        NOT NULL,
    birth_year            INT         NOT NULL,
    phone_key             TEXT        NOT NULL,
    -- served fields
    care_manager          TEXT,
    care_manager_key      TEXT,
    risk_tier             INT,
    gaps                  JSONB       NOT NULL DEFAULT '[]'::jsonb,
    last_contact_at       TIMESTAMPTZ,
    last_contact_outcome  TEXT,
    outreach_consent      TEXT,
    deceased_date         DATE,
    contactable           BOOLEAN     NOT NULL,
    contact_block_reason  TEXT,
    flags                 JSONB       NOT NULL DEFAULT '[]'::jsonb,
    conflicts             JSONB       NOT NULL DEFAULT '[]'::jsonb,
    rebuilt_at            TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX golden_members_tenant_cm_idx ON golden_members (tenant_id, care_manager_key);

CREATE TABLE claims (
    id             BIGSERIAL   PRIMARY KEY,
    tenant_id      UUID        NOT NULL REFERENCES tenants (id),
    source         TEXT        NOT NULL,
    mbr_id         TEXT        NOT NULL,
    code           TEXT        NOT NULL,
    service_date   DATE        NOT NULL,
    received_date  DATE,
    note           TEXT        NOT NULL CHECK (note IN ('closes_gap', 'informational')),
    first_run_id   UUID        NOT NULL REFERENCES ingest_runs (id),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, mbr_id, code, service_date)
);

-- Reason is a fixed code plus field name; never PHI.
CREATE TABLE rejects (
    id            BIGSERIAL   PRIMARY KEY,
    tenant_id     UUID        NOT NULL REFERENCES tenants (id),
    run_id        UUID        NOT NULL REFERENCES ingest_runs (id),
    record_index  INT         NOT NULL,
    reason        TEXT        NOT NULL
);
CREATE INDEX rejects_run_idx ON rejects (tenant_id, run_id);
