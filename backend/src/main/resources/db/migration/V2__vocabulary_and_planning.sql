-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V2 of the store line: what a scope declares, and its planning layer.
--
-- The views of a scope and their number spaces, the statuses with their
-- predicates and phase, the relation types, the optional properties a scope
-- uses, the workstreams, milestones and iterations, the settings of a scope,
-- the column preferences of an actor and the ledger of spent idempotency
-- keys. Each table on the rules of V1.
--
-- A key onto item, iteration, milestone or workstream targets (tenant_id,
-- scope_id, number) from the row's own scope; every other key between the
-- tables of wave B targets (tenant_id, pk). A uuid survives only as the id of
-- a primary object and as tenant_id and scope_id.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- selector: the declared head of an address, one per view of a scope. The
-- token is the view's name; its address never moves (V1).
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.selector (
    pk          BIGINT       GENERATED ALWAYS AS IDENTITY,
    tenant_id   UUID         NOT NULL,
    scope_id    UUID         NOT NULL,
    token       TEXT         NOT NULL,
    status      TEXT         NOT NULL DEFAULT 'declared',
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT selector_pkey PRIMARY KEY (pk),
    CONSTRAINT uq_selector_tenant_pk UNIQUE (tenant_id, pk),
    CONSTRAINT uq_selector_token UNIQUE (tenant_id, scope_id, token),
    CONSTRAINT ck_selector_status CHECK (status IN ('declared', 'withdrawn')),
    CONSTRAINT ck_selector_token CHECK (token ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$')
);

CREATE INDEX idx_selector_scope ON worklist.selector (tenant_id, scope_id);

CREATE TRIGGER selector_address_is_immutable
    BEFORE UPDATE ON worklist.selector
    FOR EACH ROW EXECUTE FUNCTION worklist.selector_address_is_immutable();

ALTER TABLE worklist.selector ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.selector FORCE  ROW LEVEL SECURITY;
CREATE POLICY selector_tenant_isolation ON worklist.selector
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.selector TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- number_space: the high-water mark of the numbers of one view of a scope. A
-- number once handed out is never handed out again, a discarded draft's
-- included; the mark never moves back.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.number_space (
    pk               BIGINT       GENERATED ALWAYS AS IDENTITY,
    tenant_id        UUID         NOT NULL,
    scope_id         UUID         NOT NULL,
    selector_pk      BIGINT       NOT NULL,
    view             TEXT         NOT NULL,
    high_water_mark  BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT number_space_pkey PRIMARY KEY (pk),
    CONSTRAINT uq_number_space_tenant_pk UNIQUE (tenant_id, pk),
    CONSTRAINT ck_number_space_mark CHECK (high_water_mark >= 0),
    CONSTRAINT ck_number_space_view
        CHECK (view IN ('item', 'iteration', 'milestone', 'workstream')),
    CONSTRAINT fk_number_space_selector_pk
        FOREIGN KEY (tenant_id, selector_pk) REFERENCES worklist.selector (tenant_id, pk)
);

CREATE UNIQUE INDEX uq_number_space_selector
    ON worklist.number_space (tenant_id, scope_id, selector_pk);
CREATE UNIQUE INDEX uq_number_space_view
    ON worklist.number_space (tenant_id, scope_id, view);

CREATE TRIGGER number_space_fills_view_and_selector
    BEFORE INSERT ON worklist.number_space
    FOR EACH ROW EXECUTE FUNCTION worklist.number_space_fills_view_and_selector();

ALTER TABLE worklist.number_space ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.number_space FORCE  ROW LEVEL SECURITY;
CREATE POLICY number_space_tenant_isolation ON worklist.number_space
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.number_space TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- item_status: a status word a scope declares, with its predicates. The phase
-- a status is bound to is generated from its predicates: closed to closed,
-- in_progress to in_progress, every other to open; a status is never both.
-- A used status is withdrawn, never retyped.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_status (
    pk           BIGINT       GENERATED ALWAYS AS IDENTITY,
    tenant_id    UUID         NOT NULL,
    scope_id     UUID         NOT NULL,
    name         TEXT         NOT NULL,
    description  TEXT,
    rank         INTEGER      NOT NULL DEFAULT 0,
    actionable   BOOLEAN      NOT NULL,
    in_progress  BOOLEAN      NOT NULL,
    closed       BOOLEAN      NOT NULL,
    successful   BOOLEAN      NOT NULL DEFAULT false,
    reviewed     BOOLEAN      NOT NULL DEFAULT false,
    approved     BOOLEAN      NOT NULL DEFAULT false,
    verified     BOOLEAN      NOT NULL DEFAULT false,
    phase        TEXT         NOT NULL GENERATED ALWAYS AS (
        CASE
            WHEN closed      THEN 'closed'
            WHEN in_progress THEN 'in_progress'
            ELSE 'open'
        END) STORED,
    status       TEXT         NOT NULL DEFAULT 'declared',
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT item_status_pkey PRIMARY KEY (pk),
    CONSTRAINT uq_item_status_tenant_pk UNIQUE (tenant_id, pk),
    CONSTRAINT ck_item_status_name CHECK (length(btrim(name)) > 0),
    CONSTRAINT ck_item_status_status CHECK (status IN ('declared', 'withdrawn')),
    CONSTRAINT ck_item_status_terminal_or_running CHECK (NOT (closed AND in_progress))
);

CREATE INDEX idx_item_status_scope ON worklist.item_status (tenant_id, scope_id);

ALTER TABLE worklist.item_status ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_status FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_status_tenant_isolation ON worklist.item_status
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.item_status TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- relation_type: a type of edge between two items a scope declares. Only
-- duplicate_of carries a target status, the status the item it closes takes.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.relation_type (
    pk                BIGINT       GENERATED ALWAYS AS IDENTITY,
    tenant_id         UUID         NOT NULL,
    scope_id          UUID         NOT NULL,
    name              TEXT         NOT NULL,
    description       TEXT,
    rank              INTEGER      NOT NULL DEFAULT 0,
    blocks            BOOLEAN      NOT NULL DEFAULT false,
    target_status_pk  BIGINT,
    status            TEXT         NOT NULL DEFAULT 'declared',
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT relation_type_pkey PRIMARY KEY (pk),
    CONSTRAINT uq_relation_type_tenant_pk UNIQUE (tenant_id, pk),
    CONSTRAINT ck_relation_type_name CHECK (length(btrim(name)) > 0),
    CONSTRAINT ck_relation_type_status CHECK (status IN ('declared', 'withdrawn')),
    CONSTRAINT ck_relation_type_target_duplicate_of
        CHECK (target_status_pk IS NULL OR name = 'duplicate_of'),
    CONSTRAINT fk_relation_type_item_status_target
        FOREIGN KEY (tenant_id, target_status_pk)
        REFERENCES worklist.item_status (tenant_id, pk)
);

CREATE INDEX idx_relation_type_scope ON worklist.relation_type (tenant_id, scope_id);

ALTER TABLE worklist.relation_type ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.relation_type FORCE  ROW LEVEL SECURITY;
CREATE POLICY relation_type_tenant_isolation ON worklist.relation_type
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.relation_type TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- scope_usage: an optional predicate or property a scope declares it uses.
-- No verb takes a usage back.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.scope_usage (
    tenant_id   UUID         NOT NULL,
    scope_id    UUID         NOT NULL,
    name        TEXT         NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT scope_usage_pkey PRIMARY KEY (tenant_id, scope_id, name),
    CONSTRAINT ck_scope_usage_name
        CHECK (name IN ('reviewed', 'approved', 'verified', 'priority', 'severity'))
);

ALTER TABLE worklist.scope_usage ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.scope_usage FORCE  ROW LEVEL SECURITY;
CREATE POLICY scope_usage_tenant_isolation ON worklist.scope_usage
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.scope_usage TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- workstream: a body of work of a scope, the fourth view. One default per
-- scope, the intake landing of every item that names none. updated_at is the
-- conflict token and is written by the service from its clock; it has no
-- default.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.workstream (
    id              UUID         NOT NULL DEFAULT gen_random_uuid(),
    tenant_id       UUID         NOT NULL,
    scope_id        UUID         NOT NULL,
    number          BIGINT       NOT NULL,
    token           TEXT         NOT NULL,
    description     TEXT         NOT NULL,
    status          TEXT         NOT NULL DEFAULT 'declared',
    is_default      BOOLEAN      NOT NULL DEFAULT false,
    conflict_token  TEXT         NOT NULL DEFAULT (gen_random_uuid())::text,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL,

    CONSTRAINT workstream_pkey PRIMARY KEY (id),
    CONSTRAINT uq_workstream_number UNIQUE (tenant_id, scope_id, number),
    CONSTRAINT uq_workstream_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_workstream_token UNIQUE (tenant_id, scope_id, token),
    CONSTRAINT ck_workstream_number CHECK (number > 0),
    CONSTRAINT ck_workstream_status CHECK (status IN ('declared', 'withdrawn')),
    CONSTRAINT ck_workstream_token CHECK (token ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$')
);

CREATE UNIQUE INDEX uq_workstream_default_per_scope
    ON worklist.workstream (tenant_id, scope_id) WHERE is_default = true;
CREATE INDEX idx_workstream_scope ON worklist.workstream (tenant_id, scope_id);
CREATE INDEX idx_workstream_created_order
    ON worklist.workstream (tenant_id, scope_id, created_at, number);

CREATE TRIGGER workstream_address_is_immutable BEFORE UPDATE ON worklist.workstream
    FOR EACH ROW EXECUTE FUNCTION worklist.primary_address_is_immutable();

ALTER TABLE worklist.workstream ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.workstream FORCE  ROW LEVEL SECURITY;
CREATE POLICY workstream_tenant_isolation ON worklist.workstream
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.workstream TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- milestone: the goal axis of a scope, and the three marker rows, which carry
-- no goal. At most one milestone of a scope is active. A milestone belongs to
-- no workstream. updated_at is the conflict token, written by the service.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.milestone (
    id              UUID         NOT NULL DEFAULT gen_random_uuid(),
    tenant_id       UUID         NOT NULL,
    scope_id        UUID         NOT NULL,
    number          BIGINT       NOT NULL,
    title           TEXT         NOT NULL,
    kind            TEXT         NOT NULL DEFAULT 'milestone',
    status          TEXT         NOT NULL DEFAULT 'planned',
    vision          TEXT,
    mission         TEXT,
    rank            INTEGER      NOT NULL DEFAULT 0,
    conflict_token  TEXT         NOT NULL DEFAULT (gen_random_uuid())::text,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL,

    CONSTRAINT milestone_pkey PRIMARY KEY (id),
    CONSTRAINT uq_milestone_number UNIQUE (tenant_id, scope_id, number),
    CONSTRAINT uq_milestone_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT ck_milestone_kind
        CHECK (kind IN ('milestone', 'not_assessed', 'off_path', 'no_vision')),
    CONSTRAINT ck_milestone_marker_carries_no_goal
        CHECK (kind = 'milestone' OR (vision IS NULL AND mission IS NULL)),
    CONSTRAINT ck_milestone_mission_length
        CHECK (mission IS NULL OR char_length(mission) <= 1500),
    CONSTRAINT ck_milestone_number CHECK (number > 0),
    CONSTRAINT ck_milestone_status CHECK (status IN ('planned', 'active', 'closed')),
    CONSTRAINT ck_milestone_title CHECK (length(btrim(title)) > 0),
    CONSTRAINT ck_milestone_title_length CHECK (char_length(title) <= 200),
    CONSTRAINT ck_milestone_vision_length
        CHECK (vision IS NULL OR char_length(vision) <= 200)
);

CREATE UNIQUE INDEX uq_milestone_active
    ON worklist.milestone (tenant_id, scope_id) WHERE status = 'active';
CREATE INDEX idx_milestone_scope ON worklist.milestone (tenant_id, scope_id);
CREATE INDEX idx_milestone_created_order
    ON worklist.milestone (tenant_id, scope_id, created_at, number);
CREATE INDEX idx_milestone_rank_order
    ON worklist.milestone (tenant_id, scope_id, rank, number);

CREATE TRIGGER milestone_address_is_immutable BEFORE UPDATE ON worklist.milestone
    FOR EACH ROW EXECUTE FUNCTION worklist.primary_address_is_immutable();

ALTER TABLE worklist.milestone ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.milestone FORCE  ROW LEVEL SECURITY;
CREATE POLICY milestone_tenant_isolation ON worklist.milestone
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.milestone TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- iteration: the time axis of a scope. updated_at is the conflict token,
-- written by the service.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.iteration (
    id              UUID         NOT NULL DEFAULT gen_random_uuid(),
    tenant_id       UUID         NOT NULL,
    scope_id        UUID         NOT NULL,
    number          BIGINT       NOT NULL,
    title           TEXT         NOT NULL,
    motto           TEXT         NOT NULL,
    description     TEXT         NOT NULL,
    rank            INTEGER      NOT NULL DEFAULT 0,
    closed_at       TIMESTAMPTZ,
    conflict_token  TEXT         NOT NULL DEFAULT (gen_random_uuid())::text,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL,

    CONSTRAINT iteration_pkey PRIMARY KEY (id),
    CONSTRAINT uq_iteration_number UNIQUE (tenant_id, scope_id, number),
    CONSTRAINT uq_iteration_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT ck_iteration_description CHECK (length(btrim(description)) > 0),
    CONSTRAINT ck_iteration_motto CHECK (length(btrim(motto)) > 0),
    CONSTRAINT ck_iteration_number CHECK (number > 0),
    CONSTRAINT ck_iteration_title CHECK (length(btrim(title)) > 0),
    CONSTRAINT ck_iteration_title_length CHECK (char_length(title) <= 200)
);

CREATE INDEX idx_iteration_scope ON worklist.iteration (tenant_id, scope_id);
CREATE INDEX idx_iteration_created_order
    ON worklist.iteration (tenant_id, scope_id, created_at, number);
CREATE INDEX idx_iteration_rank_order
    ON worklist.iteration (tenant_id, scope_id, rank, number);

CREATE TRIGGER iteration_address_is_immutable BEFORE UPDATE ON worklist.iteration
    FOR EACH ROW EXECUTE FUNCTION worklist.primary_address_is_immutable();

ALTER TABLE worklist.iteration ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.iteration FORCE  ROW LEVEL SECURITY;
CREATE POLICY iteration_tenant_isolation ON worklist.iteration
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.iteration TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- scope_setting: what a scope decides about its planning, one row per scope.
-- updated_at is the conflict token, written by the service.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.scope_setting (
    tenant_id                       UUID         NOT NULL,
    scope_id                        UUID         NOT NULL,
    max_planned_iterations          INTEGER      NOT NULL DEFAULT 100,
    warn_planned_iterations         INTEGER      NOT NULL DEFAULT 100,
    max_memberships_per_iteration   INTEGER      NOT NULL DEFAULT 1000,
    warn_memberships_per_iteration  INTEGER      NOT NULL DEFAULT 1000,
    default_columns                 TEXT[]       NOT NULL DEFAULT '{}'::text[],
    current_iteration_number        BIGINT,
    conflict_token                  TEXT         NOT NULL DEFAULT (gen_random_uuid())::text,
    created_at                      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                      TIMESTAMPTZ  NOT NULL,

    CONSTRAINT pk_scope_setting PRIMARY KEY (tenant_id, scope_id),
    CONSTRAINT ck_scope_setting_cardinality
        CHECK (max_planned_iterations > 0 AND warn_planned_iterations > 0
               AND max_memberships_per_iteration > 0 AND warn_memberships_per_iteration > 0),
    CONSTRAINT fk_scope_setting_iteration_number
        FOREIGN KEY (tenant_id, scope_id, current_iteration_number)
        REFERENCES worklist.iteration (tenant_id, scope_id, number)
);

ALTER TABLE worklist.scope_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.scope_setting FORCE  ROW LEVEL SECURITY;
CREATE POLICY scope_setting_tenant_isolation ON worklist.scope_setting
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.scope_setting TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- view_preference: the columns one actor chose for the listing of a scope.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.view_preference (
    tenant_id   UUID         NOT NULL,
    scope_id    UUID         NOT NULL,
    actor       TEXT         NOT NULL,
    columns     TEXT[]       NOT NULL DEFAULT '{}'::text[],
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_view_preference PRIMARY KEY (tenant_id, scope_id, actor),
    CONSTRAINT ck_view_preference_actor CHECK (length(btrim(actor)) > 0)
);

ALTER TABLE worklist.view_preference ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.view_preference FORCE  ROW LEVEL SECURITY;
CREATE POLICY view_preference_tenant_isolation ON worklist.view_preference
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.view_preference TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- idempotency_key: the ledger of spent idempotency keys of create. A key is
-- the caller's: one row per tenant, scope, caller and key, the caller held as
-- the SHA-256 of its subject in hexadecimal, so that the ledger tells two
-- callers apart and names neither. NULLS NOT DISTINCT keeps a row without a
-- caller as unique per key as one with. No DELETE: an expired key is written
-- over.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.idempotency_key (
    id               BIGINT       GENERATED ALWAYS AS IDENTITY,
    tenant_id        UUID         NOT NULL,
    scope_id         UUID         NOT NULL,
    idempotency_key  TEXT         NOT NULL,
    caller_digest    TEXT,
    call_name        TEXT         NOT NULL,
    argument_digest  TEXT         NOT NULL,
    produced_view    TEXT         NOT NULL,
    produced_number  BIGINT       NOT NULL,
    first_seen_at    TIMESTAMPTZ  NOT NULL,

    CONSTRAINT idempotency_key_pkey PRIMARY KEY (id),
    CONSTRAINT uq_idempotency_key_per_caller
        UNIQUE NULLS NOT DISTINCT (tenant_id, scope_id, caller_digest, idempotency_key),
    CONSTRAINT ck_idempotency_key_number CHECK (produced_number > 0),
    CONSTRAINT ck_idempotency_key_view
        CHECK (produced_view IN ('item', 'iteration', 'milestone'))
);

ALTER TABLE worklist.idempotency_key ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.idempotency_key FORCE  ROW LEVEL SECURITY;
CREATE POLICY idempotency_key_tenant_isolation ON worklist.idempotency_key
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE ON worklist.idempotency_key TO kumbuka_worklist;
