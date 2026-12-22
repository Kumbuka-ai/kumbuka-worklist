-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V6 of the store line: who declared, defined and activated, and the
-- provenance of an act on an item.
--
-- AN ACT ON A SCHEMA is recorded for every committed `type_declare`,
-- `define` and `activate`: one row of `item_type_act`, in the transaction of
-- the call, with the actor and the call derived by the service from the
-- verified identity and the permission the call was checked for. It carries
-- no field value and no count. A call that is refused, and a `type_declare`
-- of a name the scope declares already, write none.
--
-- AN ACT ON AN ITEM carries, beside its actor and its path, on whose behalf
-- it was made, the permission the call was checked for, and the
-- authentication level of the session it came from.
--
-- A VERSION a provisioning of a scope wrote, and no `define`, is marked
-- `seed`; no call of the service writes the column.
--
-- THE TEMPLATE
--
-- `item_type_act` carries the columns, types and checks of
-- `definition_act` of the store line `db/store` of the dispatch service at
-- 5d46ad476c07309e742517a0f3456540653cdc27, and differs where the worklist
-- differs: it stands on the item type, the owner of the schema, and names the
-- version only where the act has one, which `declare` has not; its sequence
-- counts the acts of a type, and its kinds are the three calls on a schema.
-- The three columns added to `item_act` are those of `act` there, with its
-- check of the authentication level; `seed` is the column of
-- `definition_version` there. `act.sequence` is not carried over: the order of
-- the acts of an item is the order of their `id`, under the lock of the row
-- of the item.
--
-- ADDITIVE. A new table, three nullable columns, one column with a default
-- and one check every existing row satisfies; nothing dropped, renamed or
-- narrowed. The runtime role gets SELECT and INSERT on the new table and
-- nothing on the new columns beyond the table privileges it holds.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- item_type_act: an act on the schema of an item type -- its declaration, a
-- version defined, a version put in force -- appended and never changed.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_type_act (
    id                     BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id              UUID         NOT NULL,
    scope_id               UUID         NOT NULL,

    item_type_id           BIGINT       NOT NULL,
    definition_version_id  BIGINT,
    sequence               INTEGER      NOT NULL,
    kind                   TEXT         NOT NULL,
    actor_subject          TEXT         NOT NULL,
    actor_owner_subject    TEXT,
    permission             TEXT,
    path                   TEXT,
    authentication_level   TEXT,
    at                     TIMESTAMPTZ  NOT NULL,

    CONSTRAINT uq_item_type_act_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_item_type_act_item_type_sequence
        UNIQUE (tenant_id, scope_id, item_type_id, sequence),
    CONSTRAINT ck_item_type_act_sequence CHECK (sequence >= 1),
    CONSTRAINT ck_item_type_act_kind CHECK (kind IN ('declare', 'define', 'activate')),
    -- A declaration names no version; a definition and an activation name one.
    CONSTRAINT ck_item_type_act_version
        CHECK ((kind = 'declare') = (definition_version_id IS NULL)),
    CONSTRAINT ck_item_type_act_path CHECK (path IN ('interface', 'console')),
    CONSTRAINT ck_item_type_act_authentication_level
        CHECK (authentication_level IS NULL OR path = 'console'),
    CONSTRAINT ck_item_type_act_actor_subject CHECK (length(btrim(actor_subject)) > 0),
    CONSTRAINT fk_item_type_act_item_type
        FOREIGN KEY (tenant_id, scope_id, item_type_id)
        REFERENCES worklist.item_type (tenant_id, scope_id, id),
    -- The version belongs to the item type of the act.
    CONSTRAINT fk_item_type_act_type_schema_version
        FOREIGN KEY (tenant_id, scope_id, item_type_id, definition_version_id)
        REFERENCES worklist.type_schema_version (tenant_id, scope_id, item_type_id, id)
);

ALTER TABLE worklist.item_type_act ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_type_act FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_type_act_tenant_isolation ON worklist.item_type_act
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.item_type_act TO kumbuka_worklist;

COMMENT ON TABLE worklist.item_type_act IS
    'An act that declares an item type, defines a version of its schema or puts one in force, appended and never changed.';
COMMENT ON COLUMN worklist.item_type_act.definition_version_id IS
    'The version the act defined or put in force; empty for a declaration.';
COMMENT ON COLUMN worklist.item_type_act.sequence IS
    'The place of the act among the acts of its item type, from 1.';
COMMENT ON COLUMN worklist.item_type_act.actor_owner_subject IS
    'The person the acting identity belongs to; empty where the person acted directly.';
COMMENT ON COLUMN worklist.item_type_act.permission IS
    'The permission the call was checked for.';
COMMENT ON COLUMN worklist.item_type_act.authentication_level IS
    'The authentication level of the session the call came from, on the console path alone.';

-- ---------------------------------------------------------------------------
-- item_act: on whose behalf, by which permission, at which authentication
-- level. Empty on the acts written before this migration.
-- ---------------------------------------------------------------------------
ALTER TABLE worklist.item_act
    ADD COLUMN actor_owner_subject   TEXT,
    ADD COLUMN permission            TEXT,
    ADD COLUMN authentication_level  TEXT,
    ADD CONSTRAINT ck_item_act_authentication_level
        CHECK (authentication_level IS NULL OR path = 'console');

COMMENT ON COLUMN worklist.item_act.actor_owner_subject IS
    'The person the acting identity belongs to; empty where the person acted directly.';
COMMENT ON COLUMN worklist.item_act.permission IS
    'The permission the call was checked for.';
COMMENT ON COLUMN worklist.item_act.authentication_level IS
    'The authentication level of the session the call came from, on the console path alone.';

-- ---------------------------------------------------------------------------
-- type_schema_version: a version a provisioning of a scope wrote is marked
-- seed; no call writes the column.
-- ---------------------------------------------------------------------------
ALTER TABLE worklist.type_schema_version
    ADD COLUMN seed BOOLEAN NOT NULL DEFAULT false;

COMMENT ON COLUMN worklist.type_schema_version.seed IS
    'Whether a provisioning of the scope wrote the version, rather than a define.';
