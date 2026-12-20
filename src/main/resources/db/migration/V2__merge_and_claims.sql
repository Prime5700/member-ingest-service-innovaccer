-- Slice 2: matching support, merge overrides, and a per-source claims key.
-- V1 may already be applied on Neon, so every change lives here, never in V1.

-- Hash of the normalised (last name, birth year, phone) of this version. Records can
-- only auto-merge inside one block, so a rebuild only needs the blocks an ingest touched.
-- Hashed so the index holds no readable name or phone.
ALTER TABLE source_records ADD COLUMN block_key TEXT NOT NULL;
CREATE INDEX source_records_block_idx ON source_records (tenant_id, block_key);

-- mbr_id is per source, so two claim feeds may reuse an id: source joins the key.
ALTER TABLE claims DROP CONSTRAINT claims_tenant_id_mbr_id_code_service_date_key;
ALTER TABLE claims ADD CONSTRAINT claims_tenant_source_mbr_code_date_key
    UNIQUE (tenant_id, source, mbr_id, code, service_date);
CREATE INDEX claims_mbr_idx ON claims (tenant_id, mbr_id);

-- Manual corrections that survive every rebuild: 'merge' forces two source records into
-- one golden record, 'split' keeps them apart. Pairs are stored with (a) < (b).
-- Removing a row (or setting revoked_at) and rebuilding undoes the correction.
CREATE TABLE merge_overrides (
    id          BIGSERIAL   PRIMARY KEY,
    tenant_id   UUID        NOT NULL REFERENCES tenants (id),
    action      TEXT        NOT NULL CHECK (action IN ('merge', 'split')),
    source_a    TEXT        NOT NULL,
    mbr_id_a    TEXT        NOT NULL,
    source_b    TEXT        NOT NULL,
    mbr_id_b    TEXT        NOT NULL,
    note        TEXT,                                 -- reviewer note; never PHI
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at  TIMESTAMPTZ,
    CHECK ((mbr_id_a, source_a) < (mbr_id_b, source_b))
);
CREATE INDEX merge_overrides_a_idx ON merge_overrides (tenant_id, mbr_id_a);
CREATE INDEX merge_overrides_b_idx ON merge_overrides (tenant_id, mbr_id_b);
