-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V4 of the store line: the item and what stands beside it.
--
-- The item with its core, its phase, its status, its goal and its body of
-- work, its property core, and its type and schema version; beside it its
-- references, its typed edges, its acceptance criteria with their
-- fulfilment ledger, its addenda, its tags and its places in iterations.
-- Each table on the rules of V1.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- item: what a scope intends to do, one entry of it.
--
-- Addressed by (tenant_id, scope_id, number); that address never moves (V1).
-- The phase is written by the transitions alone. changed_at is the conflict
-- token, written by the service from its clock on every effective change; it
-- has no default.
--
-- The type of an item is a declared item type of its scope (V3), held as a
-- column; an item may carry none, and then carries no control fields. A
-- draft carries its type and no schema version; the item takes the version
-- in force of its type at its submit or at its intake and keeps it, and the
-- version is always one of the item's own type.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item (
    id                      UUID         NOT NULL DEFAULT gen_random_uuid(),
    tenant_id               UUID         NOT NULL,
    scope_id                UUID         NOT NULL,
    number                  BIGINT       NOT NULL,
    title                   TEXT         NOT NULL,
    description             TEXT,
    phase                   TEXT         NOT NULL DEFAULT 'open',
    status_pk               BIGINT       NOT NULL,
    milestone_number        BIGINT,
    workstream_number       BIGINT       NOT NULL,
    item_type_id            BIGINT,
    type_schema_version_id  BIGINT,
    creator                 TEXT,
    contributor             JSONB,
    parent_number           BIGINT,
    priority                TEXT,
    severity                TEXT,
    close_date              TIMESTAMPTZ,
    conflict_token          TEXT         NOT NULL DEFAULT (gen_random_uuid())::text,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    changed_at              TIMESTAMPTZ  NOT NULL,

    CONSTRAINT item_pkey PRIMARY KEY (id),
    CONSTRAINT uq_item_number UNIQUE (tenant_id, scope_id, number),
    CONSTRAINT uq_item_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_item_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT ck_item_contributor_array
        CHECK (contributor IS NULL OR jsonb_typeof(contributor) = 'array'),
    CONSTRAINT ck_item_number CHECK (number > 0),
    CONSTRAINT ck_item_parent_other CHECK (parent_number IS NULL OR parent_number <> number),
    CONSTRAINT ck_item_phase CHECK (phase IN ('draft', 'open', 'in_progress', 'closed')),
    CONSTRAINT ck_item_priority CHECK (priority IN ('high', 'medium', 'low', 'unassigned')),
    CONSTRAINT ck_item_severity
        CHECK (severity IN ('blocker', 'critical', 'major', 'normal', 'minor', 'unassigned')),
    CONSTRAINT ck_item_title CHECK (length(btrim(title)) > 0),
    CONSTRAINT ck_item_title_length CHECK (char_length(title) <= 200),
    -- A draft carries no schema version, and a version stands with its type.
    CONSTRAINT ck_item_draft_unversioned
        CHECK (phase <> 'draft' OR type_schema_version_id IS NULL),
    CONSTRAINT ck_item_version_typed
        CHECK (type_schema_version_id IS NULL OR item_type_id IS NOT NULL),
    CONSTRAINT fk_item_item_parent
        FOREIGN KEY (tenant_id, scope_id, parent_number)
        REFERENCES worklist.item (tenant_id, scope_id, number),
    CONSTRAINT fk_item_item_status
        FOREIGN KEY (tenant_id, status_pk) REFERENCES worklist.item_status (tenant_id, pk),
    CONSTRAINT fk_item_milestone_number
        FOREIGN KEY (tenant_id, scope_id, milestone_number)
        REFERENCES worklist.milestone (tenant_id, scope_id, number),
    CONSTRAINT fk_item_workstream_number
        FOREIGN KEY (tenant_id, scope_id, workstream_number)
        REFERENCES worklist.workstream (tenant_id, scope_id, number),
    CONSTRAINT fk_item_item_type
        FOREIGN KEY (tenant_id, scope_id, item_type_id)
        REFERENCES worklist.item_type (tenant_id, scope_id, id),
    -- The version is one of the item's own type.
    CONSTRAINT fk_item_type_schema_version
        FOREIGN KEY (tenant_id, scope_id, item_type_id, type_schema_version_id)
        REFERENCES worklist.type_schema_version (tenant_id, scope_id, item_type_id, id)
);

CREATE INDEX idx_item_tenant ON worklist.item (tenant_id);
CREATE INDEX idx_item_scope ON worklist.item (tenant_id, scope_id);
CREATE INDEX idx_item_status ON worklist.item (tenant_id, scope_id, status_pk);
CREATE INDEX idx_item_milestone ON worklist.item (tenant_id, scope_id, milestone_number);
CREATE INDEX idx_item_created_order ON worklist.item (tenant_id, scope_id, created_at, number);
CREATE INDEX idx_item_phase ON worklist.item (tenant_id, scope_id, phase);
CREATE INDEX idx_item_item_type ON worklist.item (tenant_id, scope_id, item_type_id);

CREATE TRIGGER item_address_is_immutable BEFORE UPDATE ON worklist.item
    FOR EACH ROW EXECUTE FUNCTION worklist.primary_address_is_immutable();

ALTER TABLE worklist.item ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_tenant_isolation ON worklist.item
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

-- DELETE for discard, which deletes a draft and nothing else.
GRANT SELECT, INSERT, UPDATE, DELETE ON worklist.item TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- item_reference: an ordered list of pointers to things outside the
-- service, never resolved. A reference is cancelled, never deleted or
-- rewritten: the row stays, withdrawn, with when, by whom and why it ended.
-- DELETE for the references of a discarded draft alone.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_reference (
    pk           BIGINT       GENERATED ALWAYS AS IDENTITY,
    tenant_id    UUID         NOT NULL,
    scope_id     UUID         NOT NULL,
    item_number  BIGINT       NOT NULL,
    ordinal      INTEGER      NOT NULL,
    label        TEXT,
    target       TEXT         NOT NULL,
    status       TEXT         NOT NULL DEFAULT 'asserted',
    ended_at     TIMESTAMPTZ,
    ended_by     TEXT,
    end_reason   TEXT,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT item_reference_pkey PRIMARY KEY (pk),
    CONSTRAINT uq_item_reference_tenant_pk UNIQUE (tenant_id, pk),
    CONSTRAINT ck_item_reference_end_reason
        CHECK (end_reason IS NULL OR length(btrim(end_reason)) > 0),
    CONSTRAINT ck_item_reference_ordinal CHECK (ordinal >= 0),
    CONSTRAINT ck_item_reference_status CHECK (status IN ('asserted', 'withdrawn')),
    CONSTRAINT ck_item_reference_target CHECK (length(btrim(target)) > 0),
    CONSTRAINT fk_item_reference_item_number
        FOREIGN KEY (tenant_id, scope_id, item_number)
        REFERENCES worklist.item (tenant_id, scope_id, number)
);

CREATE INDEX idx_item_reference_target ON worklist.item_reference (tenant_id, scope_id, target);
CREATE INDEX idx_item_reference_scope ON worklist.item_reference (tenant_id, scope_id);
-- One living reference per place in an item's list.
CREATE UNIQUE INDEX uq_item_reference_ordinal
    ON worklist.item_reference (tenant_id, scope_id, item_number, ordinal)
    WHERE status <> 'withdrawn';

ALTER TABLE worklist.item_reference ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_reference FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_reference_tenant_isolation ON worklist.item_reference
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON worklist.item_reference TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- item_relation: a typed edge from one item to another of the same scope,
-- one row per (from, to, type). Cancelled like a reference, and asserted
-- again on the same row. DELETE for the edges of a discarded draft alone.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_relation (
    tenant_id         UUID         NOT NULL,
    scope_id          UUID         NOT NULL,
    from_item_number  BIGINT       NOT NULL,
    to_item_number    BIGINT       NOT NULL,
    relation_type_pk  BIGINT       NOT NULL,
    metadata          JSONB        NOT NULL DEFAULT '{}'::jsonb,
    status            TEXT         NOT NULL DEFAULT 'asserted',
    ended_at          TIMESTAMPTZ,
    ended_by          TEXT,
    end_reason        TEXT,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_item_relation
        PRIMARY KEY (tenant_id, scope_id, from_item_number, to_item_number, relation_type_pk),
    CONSTRAINT ck_item_relation_end_reason
        CHECK (end_reason IS NULL OR length(btrim(end_reason)) > 0),
    CONSTRAINT ck_item_relation_metadata_is_an_object CHECK (jsonb_typeof(metadata) = 'object'),
    CONSTRAINT ck_item_relation_not_self CHECK (from_item_number <> to_item_number),
    CONSTRAINT ck_item_relation_status CHECK (status IN ('asserted', 'withdrawn')),
    CONSTRAINT fk_item_relation_item_from
        FOREIGN KEY (tenant_id, scope_id, from_item_number)
        REFERENCES worklist.item (tenant_id, scope_id, number),
    CONSTRAINT fk_item_relation_item_to
        FOREIGN KEY (tenant_id, scope_id, to_item_number)
        REFERENCES worklist.item (tenant_id, scope_id, number),
    CONSTRAINT fk_item_relation_relation_type
        FOREIGN KEY (tenant_id, relation_type_pk)
        REFERENCES worklist.relation_type (tenant_id, pk)
);

CREATE INDEX idx_item_relation_scope ON worklist.item_relation (tenant_id, scope_id);
CREATE INDEX idx_item_relation_target
    ON worklist.item_relation (tenant_id, scope_id, to_item_number);

ALTER TABLE worklist.item_relation ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_relation FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_relation_tenant_isolation ON worklist.item_relation
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON worklist.item_relation TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- item_criterion: an acceptance criterion of an item, numbered from 1 per
-- item. A criterion is withdrawn and keeps its number; DELETE for the
-- criteria of a discarded draft alone.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_criterion (
    pk           BIGINT       GENERATED ALWAYS AS IDENTITY,
    tenant_id    UUID         NOT NULL,
    scope_id     UUID         NOT NULL,
    item_number  BIGINT       NOT NULL,
    number       BIGINT       NOT NULL,
    text         TEXT         NOT NULL,
    status       TEXT         NOT NULL DEFAULT 'asserted',
    created_at   TIMESTAMPTZ  NOT NULL,
    updated_at   TIMESTAMPTZ  NOT NULL,

    CONSTRAINT item_criterion_pkey PRIMARY KEY (pk),
    CONSTRAINT ck_item_criterion_number CHECK (number >= 1),
    CONSTRAINT ck_item_criterion_status CHECK (status IN ('asserted', 'withdrawn')),
    CONSTRAINT ck_item_criterion_text CHECK (length(btrim(text)) > 0),
    CONSTRAINT fk_item_criterion_item
        FOREIGN KEY (tenant_id, scope_id, item_number)
        REFERENCES worklist.item (tenant_id, scope_id, number)
);

CREATE UNIQUE INDEX uq_item_criterion_number
    ON worklist.item_criterion (tenant_id, scope_id, item_number, number);

ALTER TABLE worklist.item_criterion ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_criterion FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_criterion_tenant_isolation ON worklist.item_criterion
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON worklist.item_criterion TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- item_fulfilment: the fulfilment ledger of an item's criteria, per
-- criterion and instance. Append-only by grant: SELECT and INSERT alone.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_fulfilment (
    pk                BIGINT       GENERATED ALWAYS AS IDENTITY,
    tenant_id         UUID         NOT NULL,
    scope_id          UUID         NOT NULL,
    item_number       BIGINT       NOT NULL,
    criterion_number  BIGINT       NOT NULL,
    instance          TEXT         NOT NULL,
    status            TEXT         NOT NULL,
    evidence          TEXT         NOT NULL,
    actor             TEXT         NOT NULL,
    booked_at         TIMESTAMPTZ  NOT NULL,

    CONSTRAINT item_fulfilment_pkey PRIMARY KEY (pk),
    CONSTRAINT ck_item_fulfilment_actor CHECK (length(btrim(actor)) > 0),
    CONSTRAINT ck_item_fulfilment_criterion_number CHECK (criterion_number >= 1),
    CONSTRAINT ck_item_fulfilment_evidence CHECK (length(btrim(evidence)) > 0),
    CONSTRAINT ck_item_fulfilment_instance CHECK (length(btrim(instance)) > 0),
    CONSTRAINT ck_item_fulfilment_status CHECK (status IN ('met', 'not_met', 'not_applicable')),
    CONSTRAINT fk_item_fulfilment_item
        FOREIGN KEY (tenant_id, scope_id, item_number)
        REFERENCES worklist.item (tenant_id, scope_id, number)
);

CREATE INDEX idx_item_fulfilment_item
    ON worklist.item_fulfilment (tenant_id, scope_id, item_number, booked_at, pk);

ALTER TABLE worklist.item_fulfilment ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_fulfilment FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_fulfilment_tenant_isolation ON worklist.item_fulfilment
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.item_fulfilment TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- item_addendum: an append-only text beside the frozen content of an item.
-- SELECT and INSERT alone.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_addendum (
    pk                  BIGINT       GENERATED ALWAYS AS IDENTITY,
    tenant_id           UUID         NOT NULL,
    scope_id            UUID         NOT NULL,
    item_number         BIGINT       NOT NULL,
    text                TEXT         NOT NULL,
    author              TEXT         NOT NULL,
    delegated_identity  TEXT,
    written_at          TIMESTAMPTZ  NOT NULL,

    CONSTRAINT item_addendum_pkey PRIMARY KEY (pk),
    CONSTRAINT ck_item_addendum_author CHECK (length(btrim(author)) > 0),
    CONSTRAINT ck_item_addendum_text CHECK (length(btrim(text)) > 0),
    CONSTRAINT fk_item_addendum_item
        FOREIGN KEY (tenant_id, scope_id, item_number)
        REFERENCES worklist.item (tenant_id, scope_id, number)
);

CREATE INDEX idx_item_addendum_item
    ON worklist.item_addendum (tenant_id, scope_id, item_number, written_at, pk);

ALTER TABLE worklist.item_addendum ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_addendum FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_addendum_tenant_isolation ON worklist.item_addendum
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.item_addendum TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- item_tag: a tag of the platform's vocabulary an item carries, by the
-- platform's identity of the tag. DELETE for tag_detach; the tags of a
-- discarded draft go with it.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_tag (
    tenant_id    UUID         NOT NULL,
    scope_id     UUID         NOT NULL,
    item_number  BIGINT       NOT NULL,
    tag_id       UUID         NOT NULL,
    attached_by  TEXT         NOT NULL,
    attached_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT item_tag_pkey PRIMARY KEY (tenant_id, scope_id, item_number, tag_id),
    CONSTRAINT fk_item_tag_item
        FOREIGN KEY (tenant_id, scope_id, item_number)
        REFERENCES worklist.item (tenant_id, scope_id, number) ON DELETE CASCADE
);

CREATE INDEX idx_item_tag_tag ON worklist.item_tag (tag_id);

ALTER TABLE worklist.item_tag ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_tag FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_tag_tenant_isolation ON worklist.item_tag
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON worklist.item_tag TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- iteration_membership: an item's place in an iteration. At most one active
-- member per iteration. A draft is never planned.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.iteration_membership (
    tenant_id         UUID         NOT NULL,
    scope_id          UUID         NOT NULL,
    iteration_number  BIGINT       NOT NULL,
    item_number       BIGINT       NOT NULL,
    position          INTEGER      NOT NULL,
    status            TEXT         NOT NULL DEFAULT 'todo',
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_iteration_membership
        PRIMARY KEY (tenant_id, scope_id, iteration_number, item_number),
    CONSTRAINT ck_iteration_membership_position CHECK (position >= 0),
    CONSTRAINT ck_iteration_membership_status
        CHECK (status IN ('todo', 'active', 'done', 'dropped')),
    CONSTRAINT fk_iteration_membership_item_number
        FOREIGN KEY (tenant_id, scope_id, item_number)
        REFERENCES worklist.item (tenant_id, scope_id, number),
    CONSTRAINT fk_iteration_membership_iteration_number
        FOREIGN KEY (tenant_id, scope_id, iteration_number)
        REFERENCES worklist.iteration (tenant_id, scope_id, number)
);

CREATE UNIQUE INDEX uq_iteration_membership_active
    ON worklist.iteration_membership (tenant_id, scope_id, iteration_number)
    WHERE status = 'active';
CREATE INDEX idx_iteration_membership_item
    ON worklist.iteration_membership (tenant_id, scope_id, item_number);

ALTER TABLE worklist.iteration_membership ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.iteration_membership FORCE  ROW LEVEL SECURITY;
CREATE POLICY iteration_membership_tenant_isolation ON worklist.iteration_membership
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.iteration_membership TO kumbuka_worklist;
