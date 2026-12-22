-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V10 of the store line: lists, the field type secret_ref, and the marks of
-- activation of a definition version.
--
-- The store of step S1 of REA-0026 (D1, D2, D3, D4, D6, D17, annex A1). No
-- statement of the service names anything added here: S2 writes and reads
-- lists, S4 defines and activates versions, S5 filters by membership.
--
-- ADDITIVE ONLY, as every migration of this line from V6 on, in the reading
-- of REA-0026 D2: one column with a default, two nullable columns without
-- one, three checks widened by dropping and adding them in this migration,
-- three tables, their indexes, policies and grants, one column grant. No
-- drop of a column or a table, no rename, no narrowing constraint, no
-- trigger, no JSON, and nothing of V1 to V9 changed. N-1 compatible as held
-- by the author: the image before this one names none of the new columns and
-- tables in a statement, so it writes the rows it wrote before; a control
-- field it inserts takes many = false, a version it inserts carries no mark,
-- and every row it wrote satisfies the widened checks as it did the old ones.
--
-- 1. control_field.many, BOOLEAN NOT NULL DEFAULT false (D1): a field marked
--    many holds an ordered list. Every field the store holds comes out of the
--    ALTER unmarked, as a single value, which it is.
--
-- 2. THE TYPE secret_ref (D1, DEC-0060/C1, C8): ck_control_field_type and
--    ck_field_value_value_type are each dropped and added again under their
--    name with the types of V9 in their order and secret_ref last, as V9
--    section 1 did. ck_field_value_typed_value takes the branch of
--    secret_ref, whose value is a name held in text_value like a ref: without
--    that branch its CASE answers NULL for a secret_ref, a CHECK passes on
--    NULL, and the store would take a secret_ref with no value at all (the
--    trap V9 section 2 names). Three widened checks, not two as REA-0026
--    section 4 counts them; each new set contains the old one (D2). No part
--    of the service resolves a secret_ref.
--
-- 3. field_list (D3, DEC-0060/C4): one row per act and field marked many,
--    also for an empty list, so that an empty list differs from a field never
--    written. Unique on act and field; bound to its act and, by type, to its
--    field, as field_value binds them.
--
-- 4. field_list_element (D3, DEC-0060/C2, C7): one row per element. Its
--    columns, checks and keys are those of field_value, with these
--    deviations, each one D3 asks for:
--      - field_list_id in place of act_id: an element hangs on its list, and
--        the key binds it to the list together with its control field, so
--        an element names the field of its list and no other;
--      - ordinal, from 0, unique in its list among the elements of one parent
--        by an index on an expression that folds a missing parent to 0, a
--        value no identity takes (D2: no NULLS NOT DISTINCT, so nothing above
--        PostgreSQL 16 is needed);
--      - parent_element_id, nullable, set only by the enterprise part, bound
--        to an element of the same list and never to the element itself;
--      - no unique key on (act, field): a list holds many elements;
--      - partial unique indexes refuse a repeated choice and a repeated ref
--        among the elements without a parent (DEC-0060/C2). The ref index
--        stands on the SHA-256 digest of text_value (REA-0026 D19), not on
--        text_value as annex A1 writes it: a ref holds up to 4096 characters
--        like any text_value, and a btree entry takes at most 2704 bytes, so
--        an index on the column itself refuses a long ref with 54000
--        (measured on PostgreSQL 16.4) that field_value takes. Equal refs
--        have equal digests, so a repeated ref is refused as A1 asks; SHA-256
--        and not md5, because md5 collides on purpose and the index would
--        then refuse two different refs. See THE DIGEST below.
--    The element carries no salt and no commitment (D3, DEC-0056/C27): they
--    stand on field_list and come with the migration of the audit hooks.
--
-- 5. instance_field_member (D4, DEC-0056/C10): one row per instance, field and
--    element of the list in force, with the typed value and the copies
--    selector_id, instance_number and field_name that instance_field_value
--    carries since V7, here NOT NULL, since every writer writes them with the
--    row. It carries value_type, bound with its field by type as field_value
--    binds it, so that each index below can stand on the rows of its own
--    type. Replaced as a set by the act that puts a value in force: SELECT,
--    INSERT and DELETE, never UPDATE. One index per type whose value can
--    carry a question of membership, on (tenant, scope, selector, field
--    name, value, instance number), each partial on its type -- all seven of
--    the catalogue:
--      - boolean, number, date: the value column of the type;
--      - choice: choice_value_id, the value a membership names;
--      - text, ref, secret_ref: the SHA-256 digest of text_value (THE
--        DIGEST below). A text holds up to 4096 characters, more than a
--        btree entry takes (the reason V4 put no index on
--        instance_field_value.text_value); an entry on the column itself
--        would refuse the member of a long text. A question of membership
--        asks for equality, which the digest answers together with the value
--        it re-checks.
--    The indexes are named idx_instance_field_member_<type>: annex A1 writes
--    ix_, and the name rule of the store line (C18.3, MigrationNamingTest)
--    takes idx_ for an index.
--
-- THE DIGEST of a value in text_value is
--     sha256(replace(text_value, '\', '\\')::bytea),
-- SHA-256 over the bytes of the text in the encoding of the database. The
-- form is chosen by what PostgreSQL 16 takes in an index expression, measured
-- on 16.4:
--   - sha256(convert_to(text_value, 'UTF8')) is refused (42P17): convert_to
--     is STABLE, and an index expression takes IMMUTABLE functions only;
--   - sha256(text_value::bytea) is taken, but the cast reads the text as the
--     input syntax of bytea: a text with a single backslash is refused
--     (22P02), and the text \x41 gives the digest of the text A;
--   - doubling every backslash first makes that input syntax take each
--     character as it stands: replace and the cast are IMMUTABLE, every text
--     is taken, and the digest equals sha256(convert_to(text_value, 'UTF8'))
--     in a UTF8 database. The doubled backslash reads as two backslashes
--     only under standard_conforming_strings, the default since PostgreSQL
--     9.1, under which this line runs.
--
-- 6. definition_version.activated_at and left_force_at (D6, D17), TIMESTAMPTZ,
--    nullable, without a default. A version is in force when it carries
--    activated_at and no left_force_at. Without a mark the version is NOT YET
--    MARKED, a state that is neither in force nor out of force. The fill below
--    is one convergent statement, run under the tenant TenantMigrationCallback
--    binds: every version without activated_at takes it; every version without
--    left_force_at below the highest version of its selector takes it. It
--    names no tenant: it reaches the bound tenant through app.tenant_id under
--    forced row level security, and the versions of every other tenant keep
--    both marks empty, not yet marked. It runs unchanged under the runtime
--    role kumbuka_dispatch with the grants of A1 (SELECT on the table, UPDATE
--    of the two columns), and a second run changes no row. Step S4 runs the
--    same statement under the tenant of a call before it first evaluates
--    which version of that tenant is in force, and refuses rather than
--    guesses while the marks are missing (D17). The time of both marks is
--    now(), the time of the transaction: the stock holds an activate act only
--    for a version activated through a call, the copy of the stock writes its
--    seed versions without one, and a time that came from one source for
--    some versions and from another for the rest would be no rule. The
--    column state is not touched (S4 decides how it relates to the marks).
--
-- 7. Every new table carries tenant_id and scope_id, UNIQUE (tenant_id,
--    scope_id, id), every key and every uniqueness with the tenant and the
--    scope in front, no key deleting or updating along, ENABLE and FORCE ROW
--    LEVEL SECURITY with one policy <table>_tenant_isolation in the form of
--    V3, and the privileges of kumbuka_dispatch written out (A1): SELECT and
--    INSERT on field_list and field_list_element (DEC-0056/C8, C9: a value is
--    written with its act and never changed); SELECT, INSERT and DELETE on
--    instance_field_member; UPDATE of activated_at and left_force_at on
--    definition_version. Never TRUNCATE, REFERENCES or TRIGGER.
--
-- What the store does not check, as V3 leaves it to the service: that the
-- field of a list is marked many and a field marked many has no field_value;
-- that a list hangs on an act of its instance's version; that the members of
-- an instance are the elements of the list in force.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. A field marked many.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.control_field
    ADD COLUMN many BOOLEAN NOT NULL DEFAULT false;

COMMENT ON COLUMN dispatch.control_field.many IS
    'Whether the field holds an ordered list of values of its type rather than one value.';

-- ---------------------------------------------------------------------------
-- 2. The type secret_ref among the types of a control field and of a field
-- value, its value in text_value.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.control_field
    DROP CONSTRAINT ck_control_field_type;

ALTER TABLE dispatch.control_field
    ADD CONSTRAINT ck_control_field_type
        CHECK (type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref', 'secret_ref'));

ALTER TABLE dispatch.field_value
    DROP CONSTRAINT ck_field_value_value_type;

ALTER TABLE dispatch.field_value
    ADD CONSTRAINT ck_field_value_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref',
                              'secret_ref'));

ALTER TABLE dispatch.field_value
    DROP CONSTRAINT ck_field_value_typed_value;

ALTER TABLE dispatch.field_value
    ADD CONSTRAINT ck_field_value_typed_value CHECK (CASE value_type
        WHEN 'boolean'    THEN boolean_value IS NOT NULL
        WHEN 'number'     THEN number_value IS NOT NULL
        WHEN 'date'       THEN date_value IS NOT NULL
        WHEN 'text'       THEN text_value IS NOT NULL
        WHEN 'choice'     THEN choice_value_id IS NOT NULL
        WHEN 'ref'        THEN text_value IS NOT NULL
        WHEN 'secret_ref' THEN text_value IS NOT NULL
    END);

-- ---------------------------------------------------------------------------
-- 3. field_list: the list an act writes for one field marked many, also when
-- it is empty. UNIQUE (…, id, control_field_id) is the target of the keys by
-- which an element and a member name the field of their list.
-- ---------------------------------------------------------------------------
CREATE TABLE dispatch.field_list (
    id                BIGINT  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         UUID    NOT NULL,
    scope_id          UUID    NOT NULL,

    act_id            BIGINT  NOT NULL,
    control_field_id  BIGINT  NOT NULL,
    value_type        TEXT    NOT NULL,

    CONSTRAINT uq_field_list_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    -- An act writes the list of a field at most once.
    CONSTRAINT uq_field_list_act_control_field
        UNIQUE (tenant_id, scope_id, act_id, control_field_id),
    CONSTRAINT uq_field_list_id_control_field
        UNIQUE (tenant_id, scope_id, id, control_field_id),
    CONSTRAINT ck_field_list_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref',
                              'secret_ref')),
    CONSTRAINT fk_field_list_act
        FOREIGN KEY (tenant_id, scope_id, act_id)
        REFERENCES dispatch.act (tenant_id, scope_id, id),
    CONSTRAINT fk_field_list_control_field_type
        FOREIGN KEY (tenant_id, scope_id, control_field_id, value_type)
        REFERENCES dispatch.control_field (tenant_id, scope_id, id, type)
);

ALTER TABLE dispatch.field_list ENABLE ROW LEVEL SECURITY;
ALTER TABLE dispatch.field_list FORCE  ROW LEVEL SECURITY;
CREATE POLICY field_list_tenant_isolation ON dispatch.field_list
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON dispatch.field_list TO kumbuka_dispatch;

COMMENT ON TABLE dispatch.field_list IS
    'The list an act writes for one control field marked many, also when it holds no element; never changed.';

-- ---------------------------------------------------------------------------
-- 4. field_list_element: one element of a list, in the columns of field_value.
-- UNIQUE (…, field_list_id, id) is the target of the key by which a parent is
-- an element of the same list.
-- ---------------------------------------------------------------------------
CREATE TABLE dispatch.field_list_element (
    id                 BIGINT   GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          UUID     NOT NULL,
    scope_id           UUID     NOT NULL,

    field_list_id      BIGINT   NOT NULL,
    control_field_id   BIGINT   NOT NULL,
    ordinal            INTEGER  NOT NULL,
    parent_element_id  BIGINT,
    value_type         TEXT     NOT NULL,
    enumeration_id     BIGINT,
    boolean_value      BOOLEAN,
    number_value       NUMERIC,
    date_value         DATE,
    text_value         TEXT,
    choice_value_id    BIGINT,

    CONSTRAINT uq_field_list_element_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_field_list_element_list_id UNIQUE (tenant_id, scope_id, field_list_id, id),
    CONSTRAINT ck_field_list_element_ordinal CHECK (ordinal >= 0),
    CONSTRAINT ck_field_list_element_parent_other
        CHECK (parent_element_id IS NULL OR parent_element_id <> id),
    CONSTRAINT ck_field_list_element_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref',
                              'secret_ref')),
    CONSTRAINT ck_field_list_element_one_value
        CHECK (num_nonnulls(boolean_value, number_value, date_value, text_value,
                            choice_value_id) = 1),
    CONSTRAINT ck_field_list_element_typed_value CHECK (CASE value_type
        WHEN 'boolean'    THEN boolean_value IS NOT NULL
        WHEN 'number'     THEN number_value IS NOT NULL
        WHEN 'date'       THEN date_value IS NOT NULL
        WHEN 'text'       THEN text_value IS NOT NULL
        WHEN 'choice'     THEN choice_value_id IS NOT NULL
        WHEN 'ref'        THEN text_value IS NOT NULL
        WHEN 'secret_ref' THEN text_value IS NOT NULL
    END),
    CONSTRAINT ck_field_list_element_text_value CHECK (char_length(text_value) <= 4096),
    CONSTRAINT ck_field_list_element_enumeration
        CHECK ((value_type = 'choice') = (enumeration_id IS NOT NULL)),
    -- The element hangs on its list and names the field of that list.
    CONSTRAINT fk_field_list_element_field_list
        FOREIGN KEY (tenant_id, scope_id, field_list_id, control_field_id)
        REFERENCES dispatch.field_list (tenant_id, scope_id, id, control_field_id),
    -- The parent is an element of the same list.
    CONSTRAINT fk_field_list_element_field_list_element_parent
        FOREIGN KEY (tenant_id, scope_id, field_list_id, parent_element_id)
        REFERENCES dispatch.field_list_element (tenant_id, scope_id, field_list_id, id),
    CONSTRAINT fk_field_list_element_control_field_type
        FOREIGN KEY (tenant_id, scope_id, control_field_id, value_type)
        REFERENCES dispatch.control_field (tenant_id, scope_id, id, type),
    CONSTRAINT fk_field_list_element_control_field_enumeration
        FOREIGN KEY (tenant_id, scope_id, control_field_id, enumeration_id)
        REFERENCES dispatch.control_field (tenant_id, scope_id, id, enumeration_id),
    CONSTRAINT fk_field_list_element_enumeration_value
        FOREIGN KEY (tenant_id, scope_id, enumeration_id, choice_value_id)
        REFERENCES dispatch.enumeration_value (tenant_id, scope_id, enumeration_id, id)
);

-- One place per ordinal among the elements of one parent; a missing parent
-- folds to 0, which no identity takes.
CREATE UNIQUE INDEX uq_field_list_element_ordinal
    ON dispatch.field_list_element (tenant_id, scope_id, field_list_id, ordinal,
                                    (COALESCE(parent_element_id, 0)));

-- A choice or a ref at most once among the elements without a parent.
CREATE UNIQUE INDEX uq_field_list_element_choice
    ON dispatch.field_list_element (tenant_id, scope_id, field_list_id, choice_value_id)
    WHERE value_type = 'choice' AND parent_element_id IS NULL;
CREATE UNIQUE INDEX uq_field_list_element_ref
    ON dispatch.field_list_element (tenant_id, scope_id, field_list_id,
                                    (sha256(replace(text_value, '\', '\\')::bytea)))
    WHERE value_type = 'ref' AND parent_element_id IS NULL;

ALTER TABLE dispatch.field_list_element ENABLE ROW LEVEL SECURITY;
ALTER TABLE dispatch.field_list_element FORCE  ROW LEVEL SECURITY;
CREATE POLICY field_list_element_tenant_isolation ON dispatch.field_list_element
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON dispatch.field_list_element TO kumbuka_dispatch;

COMMENT ON TABLE dispatch.field_list_element IS
    'An element of a list, at its place, in the one column its type names; never changed.';

-- ---------------------------------------------------------------------------
-- 5. instance_field_member: the elements of the list in force of a field of an
-- instance, one row each, replaced as a set.
-- ---------------------------------------------------------------------------
CREATE TABLE dispatch.instance_field_member (
    id                BIGINT   GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         UUID     NOT NULL,
    scope_id          UUID     NOT NULL,

    instance_id       BIGINT   NOT NULL,
    control_field_id  BIGINT   NOT NULL,
    field_list_id     BIGINT   NOT NULL,
    ordinal           INTEGER  NOT NULL,
    value_type        TEXT     NOT NULL,
    boolean_value     BOOLEAN,
    number_value      NUMERIC,
    date_value        DATE,
    text_value        TEXT,
    choice_value_id   BIGINT,

    -- Copies, as instance_field_value carries them since V7.
    selector_id       BIGINT   NOT NULL,
    instance_number   BIGINT   NOT NULL,
    field_name        TEXT     NOT NULL,

    CONSTRAINT uq_instance_field_member_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_instance_field_member_instance_control_field_ordinal
        UNIQUE (tenant_id, scope_id, instance_id, control_field_id, ordinal),
    CONSTRAINT ck_instance_field_member_ordinal CHECK (ordinal >= 0),
    CONSTRAINT ck_instance_field_member_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref',
                              'secret_ref')),
    CONSTRAINT ck_instance_field_member_one_value
        CHECK (num_nonnulls(boolean_value, number_value, date_value, text_value,
                            choice_value_id) = 1),
    CONSTRAINT ck_instance_field_member_typed_value CHECK (CASE value_type
        WHEN 'boolean'    THEN boolean_value IS NOT NULL
        WHEN 'number'     THEN number_value IS NOT NULL
        WHEN 'date'       THEN date_value IS NOT NULL
        WHEN 'text'       THEN text_value IS NOT NULL
        WHEN 'choice'     THEN choice_value_id IS NOT NULL
        WHEN 'ref'        THEN text_value IS NOT NULL
        WHEN 'secret_ref' THEN text_value IS NOT NULL
    END),
    CONSTRAINT ck_instance_field_member_text_value CHECK (char_length(text_value) <= 4096),
    CONSTRAINT fk_instance_field_member_instance
        FOREIGN KEY (tenant_id, scope_id, instance_id)
        REFERENCES dispatch.instance (tenant_id, scope_id, id),
    -- The list in force is a list of the same field.
    CONSTRAINT fk_instance_field_member_field_list
        FOREIGN KEY (tenant_id, scope_id, field_list_id, control_field_id)
        REFERENCES dispatch.field_list (tenant_id, scope_id, id, control_field_id),
    CONSTRAINT fk_instance_field_member_control_field_type
        FOREIGN KEY (tenant_id, scope_id, control_field_id, value_type)
        REFERENCES dispatch.control_field (tenant_id, scope_id, id, type),
    CONSTRAINT fk_instance_field_member_enumeration_value
        FOREIGN KEY (tenant_id, scope_id, choice_value_id)
        REFERENCES dispatch.enumeration_value (tenant_id, scope_id, id)
);

-- The instances of a selector whose list of a field holds a value, one index
-- per type, ending on the instance number.
CREATE INDEX idx_instance_field_member_boolean
    ON dispatch.instance_field_member (tenant_id, scope_id, selector_id, field_name,
                                       boolean_value, instance_number)
    WHERE value_type = 'boolean';
CREATE INDEX idx_instance_field_member_number
    ON dispatch.instance_field_member (tenant_id, scope_id, selector_id, field_name,
                                       number_value, instance_number)
    WHERE value_type = 'number';
CREATE INDEX idx_instance_field_member_date
    ON dispatch.instance_field_member (tenant_id, scope_id, selector_id, field_name,
                                       date_value, instance_number)
    WHERE value_type = 'date';
CREATE INDEX idx_instance_field_member_choice
    ON dispatch.instance_field_member (tenant_id, scope_id, selector_id, field_name,
                                       choice_value_id, instance_number)
    WHERE value_type = 'choice';
CREATE INDEX idx_instance_field_member_text
    ON dispatch.instance_field_member (tenant_id, scope_id, selector_id, field_name,
                                       (sha256(replace(text_value, '\', '\\')::bytea)), instance_number)
    WHERE value_type = 'text';
CREATE INDEX idx_instance_field_member_ref
    ON dispatch.instance_field_member (tenant_id, scope_id, selector_id, field_name,
                                       (sha256(replace(text_value, '\', '\\')::bytea)), instance_number)
    WHERE value_type = 'ref';
CREATE INDEX idx_instance_field_member_secret_ref
    ON dispatch.instance_field_member (tenant_id, scope_id, selector_id, field_name,
                                       (sha256(replace(text_value, '\', '\\')::bytea)), instance_number)
    WHERE value_type = 'secret_ref';

ALTER TABLE dispatch.instance_field_member ENABLE ROW LEVEL SECURITY;
ALTER TABLE dispatch.instance_field_member FORCE  ROW LEVEL SECURITY;
CREATE POLICY instance_field_member_tenant_isolation ON dispatch.instance_field_member
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

-- Replaced as a set by the act that puts a list in force: no UPDATE.
GRANT SELECT, INSERT, DELETE ON dispatch.instance_field_member TO kumbuka_dispatch;

COMMENT ON TABLE dispatch.instance_field_member IS
    'An element of the list in force of a control field of an instance, replaced as a set.';

-- ---------------------------------------------------------------------------
-- 6. The marks of activation of a definition version, and their fill under the
-- bound tenant. The statement between the two marker lines is the one S4 runs
-- under the tenant of a call; StoreLineV10IT holds its text and checks it
-- against this section.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.definition_version
    ADD COLUMN activated_at TIMESTAMPTZ,
    ADD COLUMN left_force_at TIMESTAMPTZ;

COMMENT ON COLUMN dispatch.definition_version.activated_at IS
    'When the version was put in force; empty while it is not yet marked.';
COMMENT ON COLUMN dispatch.definition_version.left_force_at IS
    'When the version left force, as a later version of its selector came into force.';

-- >>> activation mark fill
UPDATE dispatch.definition_version v
   SET activated_at  = coalesce(v.activated_at, now()),
       left_force_at = CASE WHEN v.left_force_at IS NULL AND v.version < h.highest
                            THEN now() ELSE v.left_force_at END
  FROM (SELECT d.tenant_id, d.scope_id, d.selector_id, max(d.version) AS highest
          FROM dispatch.definition_version d
         GROUP BY d.tenant_id, d.scope_id, d.selector_id) h
 WHERE h.tenant_id = v.tenant_id AND h.scope_id = v.scope_id
   AND h.selector_id = v.selector_id
   AND (v.activated_at IS NULL OR (v.left_force_at IS NULL AND v.version < h.highest));
-- <<< activation mark fill

-- ---------------------------------------------------------------------------
-- 7. The two marks are the only columns of a version S4 changes.
-- ---------------------------------------------------------------------------
GRANT UPDATE (activated_at, left_force_at) ON dispatch.definition_version TO kumbuka_dispatch;
