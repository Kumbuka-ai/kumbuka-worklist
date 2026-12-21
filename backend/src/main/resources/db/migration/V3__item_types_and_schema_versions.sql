-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V3 of the store line: item types and the versions of their schemas.
--
-- An item type is declared vocabulary of a scope and the owner of a schema;
-- the schema comes in versions, each declaring its control fields, their
-- enumerations and the marks `many` and `required`, and exactly one version
-- of a type is in force. A version declares no activities, no start or
-- result contracts and no outcome labels.
--
-- THE TEMPLATE
--
-- `control_field`, `enumeration` and `enumeration_value` carry the names,
-- columns, types, checks and keys of the store line `db/store` of the
-- dispatch service at 5d46ad476c07309e742517a0f3456540653cdc27 after its V11,
-- the structure of a record included (`parent_field_id`), and differ only
-- where the worklist differs: `control_field` carries one more column,
-- `required`, because the worklist declares a required field in the schema
-- of its type where the dispatch service declares it in a contract;
-- `item_type` stands for `selector` and `type_schema_version` for
-- `definition_version`, as the owners of a schema. The keys of these tables
-- follow the template, (tenant_id, scope_id, id), and a foreign key names its
-- table and the table it references.
--
-- Every table here takes SELECT and INSERT and nothing else, except the
-- three columns of `type_schema_version` that `activate` moves and the one
-- column of `item_type` whose grant lets `define` and `activate` lock the row
-- of their type.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- item_type: a type of item a scope declares, by its name. Declared by its
-- own call and never minted by `define` or by use; not withdrawn.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_type (
    id          BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   UUID         NOT NULL,
    scope_id    UUID         NOT NULL,

    name        TEXT         NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL,

    CONSTRAINT uq_item_type_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_item_type_name UNIQUE (tenant_id, scope_id, name),
    CONSTRAINT ck_item_type_name
        CHECK (length(btrim(name)) > 0 AND char_length(name) <= 200)
);

ALTER TABLE worklist.item_type ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_type FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_type_tenant_isolation ON worklist.item_type
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.item_type TO kumbuka_worklist;
-- `define` and `activate` of one type are serialized by a lock on the row of
-- the type (SELECT ... FOR UPDATE), as the dispatch service serializes them on
-- the row of its selector. PostgreSQL takes that lock only for a role holding
-- UPDATE of at least one column of the table, and the service changes no column
-- of a type. The grant is of `created_at`, which the service maps as not
-- updatable and never writes; it is there for the lock alone.
GRANT UPDATE (created_at) ON worklist.item_type TO kumbuka_worklist;

COMMENT ON TABLE worklist.item_type IS
    'A type of item a scope declares, the owner of a schema in versions.';

-- ---------------------------------------------------------------------------
-- type_schema_version: one version of the schema of an item type, numbered
-- from 1 per type. A draft enters force once, through `activate`, which
-- takes the version in force before it out of force at the same instant; at
-- most one version of a type is active.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.type_schema_version (
    id             BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id      UUID         NOT NULL,
    scope_id       UUID         NOT NULL,

    item_type_id   BIGINT       NOT NULL,
    version        INTEGER      NOT NULL,
    state          TEXT         NOT NULL,
    activated_at   TIMESTAMPTZ,
    left_force_at  TIMESTAMPTZ,
    created_at     TIMESTAMPTZ  NOT NULL,

    CONSTRAINT uq_type_schema_version_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_type_schema_version_item_type_id
        UNIQUE (tenant_id, scope_id, item_type_id, id),
    CONSTRAINT uq_type_schema_version_item_type_version
        UNIQUE (tenant_id, scope_id, item_type_id, version),
    CONSTRAINT ck_type_schema_version_state CHECK (state IN ('draft', 'active', 'retired')),
    CONSTRAINT ck_type_schema_version_version CHECK (version >= 1),
    CONSTRAINT fk_type_schema_version_item_type
        FOREIGN KEY (tenant_id, scope_id, item_type_id)
        REFERENCES worklist.item_type (tenant_id, scope_id, id)
);

CREATE UNIQUE INDEX uq_type_schema_version_active
    ON worklist.type_schema_version (tenant_id, scope_id, item_type_id)
    WHERE state = 'active';

ALTER TABLE worklist.type_schema_version ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.type_schema_version FORCE  ROW LEVEL SECURITY;
CREATE POLICY type_schema_version_tenant_isolation ON worklist.type_schema_version
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.type_schema_version TO kumbuka_worklist;
GRANT UPDATE (state, activated_at, left_force_at)
    ON worklist.type_schema_version TO kumbuka_worklist;

COMMENT ON TABLE worklist.type_schema_version IS
    'A version of the schema of an item type; one version of a type is in force.';
COMMENT ON COLUMN worklist.type_schema_version.activated_at IS
    'When the version was put in force; empty while it is a draft.';
COMMENT ON COLUMN worklist.type_schema_version.left_force_at IS
    'When the version left force, as a later version of its type came into force.';

-- ---------------------------------------------------------------------------
-- enumeration: a named list of values a version declares for its choice
-- fields. UNIQUE (…, definition_version_id, id) is the target of the key by
-- which a control field takes only an enumeration of its own version.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.enumeration (
    id                     BIGINT  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id              UUID    NOT NULL,
    scope_id               UUID    NOT NULL,

    definition_version_id  BIGINT  NOT NULL,
    name                   TEXT    NOT NULL,

    CONSTRAINT uq_enumeration_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_enumeration_version_name
        UNIQUE (tenant_id, scope_id, definition_version_id, name),
    CONSTRAINT uq_enumeration_version_id
        UNIQUE (tenant_id, scope_id, definition_version_id, id),
    CONSTRAINT ck_enumeration_name CHECK (name ~ '^[a-z][a-z0-9_]{0,62}$'),
    CONSTRAINT fk_enumeration_type_schema_version
        FOREIGN KEY (tenant_id, scope_id, definition_version_id)
        REFERENCES worklist.type_schema_version (tenant_id, scope_id, id)
);

ALTER TABLE worklist.enumeration ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.enumeration FORCE  ROW LEVEL SECURITY;
CREATE POLICY enumeration_tenant_isolation ON worklist.enumeration
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.enumeration TO kumbuka_worklist;

COMMENT ON TABLE worklist.enumeration IS
    'A named enumeration a schema version declares, from which its choice fields take their values.';

-- ---------------------------------------------------------------------------
-- enumeration_value: one value of an enumeration, by its text and place.
-- UNIQUE (…, enumeration_id, id) is the target of the key by which a choice
-- names only a value of its field's enumeration.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.enumeration_value (
    id              BIGINT   GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id       UUID     NOT NULL,
    scope_id        UUID     NOT NULL,

    enumeration_id  BIGINT   NOT NULL,
    value           TEXT     NOT NULL,
    ordinal         INTEGER  NOT NULL,

    CONSTRAINT uq_enumeration_value_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_enumeration_value_value UNIQUE (tenant_id, scope_id, enumeration_id, value),
    CONSTRAINT uq_enumeration_value_ordinal
        UNIQUE (tenant_id, scope_id, enumeration_id, ordinal),
    CONSTRAINT uq_enumeration_value_enumeration_id
        UNIQUE (tenant_id, scope_id, enumeration_id, id),
    CONSTRAINT ck_enumeration_value_value CHECK (char_length(value) BETWEEN 1 AND 200),
    CONSTRAINT ck_enumeration_value_ordinal CHECK (ordinal >= 1),
    CONSTRAINT fk_enumeration_value_enumeration
        FOREIGN KEY (tenant_id, scope_id, enumeration_id)
        REFERENCES worklist.enumeration (tenant_id, scope_id, id)
);

ALTER TABLE worklist.enumeration_value ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.enumeration_value FORCE  ROW LEVEL SECURITY;
CREATE POLICY enumeration_value_tenant_isolation ON worklist.enumeration_value
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.enumeration_value TO kumbuka_worklist;

COMMENT ON TABLE worklist.enumeration_value IS
    'A value of an enumeration, by its text and its place in the list.';

-- ---------------------------------------------------------------------------
-- control_field: a field the schema of a version declares, with its name and
-- type, the marks many and required, and, for a member of a record, the
-- field it is a member of. Its type and its enumeration stand in unique
-- tuples with its id, so that a field value can carry both into its keys.
--
-- The check of the type admits the whole catalogue, the enterprise types
-- record and versioned_ref included: the store carries the structure, and
-- the community build refuses those types at `define` and at every write.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.control_field (
    id                     BIGINT   GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id              UUID     NOT NULL,
    scope_id               UUID     NOT NULL,

    definition_version_id  BIGINT   NOT NULL,
    name                   TEXT     NOT NULL,
    type                   TEXT     NOT NULL,
    enumeration_id         BIGINT,
    many                   BOOLEAN  NOT NULL DEFAULT false,
    parent_field_id        BIGINT,
    required               BOOLEAN  NOT NULL DEFAULT false,

    CONSTRAINT uq_control_field_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_control_field_version_id
        UNIQUE (tenant_id, scope_id, definition_version_id, id),
    CONSTRAINT uq_control_field_id_type UNIQUE (tenant_id, scope_id, id, type),
    CONSTRAINT uq_control_field_id_enumeration
        UNIQUE (tenant_id, scope_id, id, enumeration_id),
    -- The name is later an identifier in expressions.
    CONSTRAINT ck_control_field_name CHECK (name ~ '^[a-z][a-z0-9_]{0,62}$'),
    CONSTRAINT ck_control_field_type
        CHECK (type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref', 'secret_ref',
                        'record', 'versioned_ref')),
    CONSTRAINT ck_control_field_enumeration
        CHECK ((type = 'choice') = (enumeration_id IS NOT NULL)),
    CONSTRAINT ck_control_field_parent_before
        CHECK (parent_field_id IS NULL OR parent_field_id < id),
    CONSTRAINT fk_control_field_type_schema_version
        FOREIGN KEY (tenant_id, scope_id, definition_version_id)
        REFERENCES worklist.type_schema_version (tenant_id, scope_id, id),
    -- The enumeration belongs to the same version.
    CONSTRAINT fk_control_field_enumeration
        FOREIGN KEY (tenant_id, scope_id, definition_version_id, enumeration_id)
        REFERENCES worklist.enumeration (tenant_id, scope_id, definition_version_id, id),
    -- A member belongs to a record of the same version, declared before it.
    CONSTRAINT fk_control_field_control_field_parent
        FOREIGN KEY (tenant_id, scope_id, definition_version_id, parent_field_id)
        REFERENCES worklist.control_field (tenant_id, scope_id, definition_version_id, id)
);

-- A name once per version among the fields of one parent, the top included.
CREATE UNIQUE INDEX uq_control_field_version_parent_name
    ON worklist.control_field
       (tenant_id, scope_id, definition_version_id, COALESCE(parent_field_id, 0), name);

ALTER TABLE worklist.control_field ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.control_field FORCE  ROW LEVEL SECURITY;
CREATE POLICY control_field_tenant_isolation ON worklist.control_field
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.control_field TO kumbuka_worklist;

COMMENT ON TABLE worklist.control_field IS
    'A control field the schema of a version declares, with its name, type, enumeration and marks.';
COMMENT ON COLUMN worklist.control_field.many IS
    'Whether the field holds an ordered list of values of its type rather than one value.';
COMMENT ON COLUMN worklist.control_field.parent_field_id IS
    'The record this field is a member of, a field of the same version declared before it; empty at the top.';
COMMENT ON COLUMN worklist.control_field.required IS
    'Whether an item of the version carries a value of the field from its first act on.';
