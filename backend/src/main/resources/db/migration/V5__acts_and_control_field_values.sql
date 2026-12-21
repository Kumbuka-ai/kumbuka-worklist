-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V5 of the store line: the acts of an item, the values they write, the
-- projections of the values in force, and the draft workspace.
--
-- AN ACT is recorded for submit, for intake (create and submit in one act)
-- and for every later write of control fields; it carries its kind, its
-- actor, its time and its path. A draft writes no act: its type stands on
-- the item and its values in the draft workspace, the one changeable place
-- of these tables. Transitions of the phase, status words, planning and
-- references are no field acts.
--
-- A VALUE is written with the act that writes it and never changed: a later
-- act writes a new value, and the value in force is the one of the act with
-- the highest `item_act` id. Acts on one item are serialized by a lock on the
-- row of the item in the transaction of the act. A field marked many is
-- written whole, as a list with its elements; an empty list is a list.
--
-- THE TEMPLATE
--
-- `field_value`, `item_field_list` and `item_field_list_element` carry the
-- names, columns, types, checks and keys of `field_value`, `field_list` and
-- `field_list_element` of the store line of the dispatch service at
-- 5d46ad476c07309e742517a0f3456540653cdc27 after its V11, the structure of a
-- record included (`parent_element_id`, `node_kind`, `member_field_id`,
-- `typed_field_id`), bound to `item_act` instead of `act`.
-- `item_field_value` and `item_field_member` are `instance_field_value` and
-- `instance_field_member` with `item_id` for `instance_id`, the copies
-- `item_type_id` and `item_number` for `selector_id` and `instance_number`,
-- and, on `item_field_value`, `act_id` of the last act for
-- `accepted_by_act_id`.
--
-- GRANTS
--
-- SELECT and INSERT on the acts, the values and the lists: a stored value is
-- never updated, and the runtime role holds no privilege that would let it.
-- SELECT and INSERT on `item_field_value`, and UPDATE of the projected
-- columns alone, which a later act moves; SELECT, INSERT and DELETE on
-- `item_field_member`, whose rows a later act replaces; SELECT, INSERT and
-- DELETE on the draft workspace, and UPDATE of its document.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- item_act: an act on the control fields of an item.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_act (
    id             BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id      UUID         NOT NULL,
    scope_id       UUID         NOT NULL,

    item_id        UUID         NOT NULL,
    kind           TEXT         NOT NULL,
    actor_subject  TEXT         NOT NULL,
    path           TEXT         NOT NULL,
    at             TIMESTAMPTZ  NOT NULL,

    CONSTRAINT uq_item_act_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_item_act_item_id UNIQUE (tenant_id, scope_id, item_id, id),
    -- submit and intake write the first act; update writes the fields an
    -- update names; retype is the change of the type of an open item.
    CONSTRAINT ck_item_act_kind CHECK (kind IN ('submit', 'intake', 'update', 'retype')),
    CONSTRAINT ck_item_act_path CHECK (path IN ('interface', 'console')),
    CONSTRAINT ck_item_act_actor_subject CHECK (length(btrim(actor_subject)) > 0),
    CONSTRAINT fk_item_act_item
        FOREIGN KEY (tenant_id, scope_id, item_id)
        REFERENCES worklist.item (tenant_id, scope_id, id)
);

ALTER TABLE worklist.item_act ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_act FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_act_tenant_isolation ON worklist.item_act
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.item_act TO kumbuka_worklist;

COMMENT ON TABLE worklist.item_act IS
    'An act on the control fields of an item: its kind, its actor, its time and its path.';

-- ---------------------------------------------------------------------------
-- field_value: the value an act writes for one control field not marked
-- many. The key over (control_field_id, value_type) makes the type of the
-- value the type of its field; the key over (control_field_id,
-- enumeration_id) makes the enumeration of a choice the one of its field;
-- the key over (enumeration_id, choice_value_id) makes the choice a value of
-- that enumeration. Both keys over enumeration_id are unchecked for every
-- other type, where it is NULL.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.field_value (
    id                BIGINT   GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         UUID     NOT NULL,
    scope_id          UUID     NOT NULL,

    act_id            BIGINT   NOT NULL,
    control_field_id  BIGINT   NOT NULL,
    value_type        TEXT     NOT NULL,
    enumeration_id    BIGINT,
    boolean_value     BOOLEAN,
    number_value      NUMERIC,
    date_value        DATE,
    text_value        TEXT,
    choice_value_id   BIGINT,

    CONSTRAINT uq_field_value_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    -- An act writes a field at most once.
    CONSTRAINT uq_field_value_act_control_field
        UNIQUE (tenant_id, scope_id, act_id, control_field_id),
    CONSTRAINT ck_field_value_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref',
                              'secret_ref', 'versioned_ref')),
    CONSTRAINT ck_field_value_one_value
        CHECK (num_nonnulls(boolean_value, number_value, date_value, text_value,
                            choice_value_id) = 1),
    CONSTRAINT ck_field_value_typed_value CHECK (CASE value_type
        WHEN 'boolean'       THEN boolean_value IS NOT NULL
        WHEN 'number'        THEN number_value IS NOT NULL
        WHEN 'date'          THEN date_value IS NOT NULL
        WHEN 'text'          THEN text_value IS NOT NULL
        WHEN 'choice'        THEN choice_value_id IS NOT NULL
        WHEN 'ref'           THEN text_value IS NOT NULL
        WHEN 'secret_ref'    THEN text_value IS NOT NULL
        WHEN 'versioned_ref' THEN text_value IS NOT NULL
    END),
    CONSTRAINT ck_field_value_text_value CHECK (char_length(text_value) <= 4096),
    CONSTRAINT ck_field_value_enumeration
        CHECK ((value_type = 'choice') = (enumeration_id IS NOT NULL)),
    CONSTRAINT fk_field_value_item_act
        FOREIGN KEY (tenant_id, scope_id, act_id)
        REFERENCES worklist.item_act (tenant_id, scope_id, id),
    CONSTRAINT fk_field_value_control_field_type
        FOREIGN KEY (tenant_id, scope_id, control_field_id, value_type)
        REFERENCES worklist.control_field (tenant_id, scope_id, id, type),
    CONSTRAINT fk_field_value_control_field_enumeration
        FOREIGN KEY (tenant_id, scope_id, control_field_id, enumeration_id)
        REFERENCES worklist.control_field (tenant_id, scope_id, id, enumeration_id),
    CONSTRAINT fk_field_value_enumeration_value
        FOREIGN KEY (tenant_id, scope_id, enumeration_id, choice_value_id)
        REFERENCES worklist.enumeration_value (tenant_id, scope_id, enumeration_id, id)
);

CREATE INDEX idx_field_value_control_field
    ON worklist.field_value (tenant_id, scope_id, control_field_id);

ALTER TABLE worklist.field_value ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.field_value FORCE  ROW LEVEL SECURITY;
CREATE POLICY field_value_tenant_isolation ON worklist.field_value
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.field_value TO kumbuka_worklist;

COMMENT ON TABLE worklist.field_value IS
    'The value an act writes for one control field, in the one column its type names, never changed.';

-- ---------------------------------------------------------------------------
-- item_field_list: the list an act writes for one control field marked
-- many, written whole. Its elements stand in item_field_list_element; a list
-- without elements is the empty list.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_field_list (
    id                BIGINT  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         UUID    NOT NULL,
    scope_id          UUID    NOT NULL,

    act_id            BIGINT  NOT NULL,
    control_field_id  BIGINT  NOT NULL,
    value_type        TEXT    NOT NULL,

    CONSTRAINT uq_item_field_list_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    -- An act writes a field at most once.
    CONSTRAINT uq_item_field_list_act_control_field
        UNIQUE (tenant_id, scope_id, act_id, control_field_id),
    -- The target of the key by which an element names the list and its field.
    CONSTRAINT uq_item_field_list_id_control_field
        UNIQUE (tenant_id, scope_id, id, control_field_id),
    CONSTRAINT ck_item_field_list_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref',
                              'secret_ref', 'record', 'versioned_ref')),
    CONSTRAINT fk_item_field_list_item_act
        FOREIGN KEY (tenant_id, scope_id, act_id)
        REFERENCES worklist.item_act (tenant_id, scope_id, id),
    CONSTRAINT fk_item_field_list_control_field_type
        FOREIGN KEY (tenant_id, scope_id, control_field_id, value_type)
        REFERENCES worklist.control_field (tenant_id, scope_id, id, type)
);

CREATE INDEX idx_item_field_list_control_field_act
    ON worklist.item_field_list (tenant_id, scope_id, control_field_id, act_id);

ALTER TABLE worklist.item_field_list ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_field_list FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_field_list_tenant_isolation ON worklist.item_field_list
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.item_field_list TO kumbuka_worklist;

COMMENT ON TABLE worklist.item_field_list IS
    'The list an act writes for one control field marked many, written whole, never changed.';

-- ---------------------------------------------------------------------------
-- item_field_list_element: one element of a list, at its place. An element
-- is a value, or, in the enterprise build, a record holding its members or a
-- list holding its values as children; the store carries that structure in
-- every build. An element is typed by its member where it has one, else by
-- the field of its list (`typed_field_id`).
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_field_list_element (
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
    node_kind          TEXT     NOT NULL DEFAULT 'value',
    member_field_id    BIGINT,
    typed_field_id     BIGINT   GENERATED ALWAYS AS (COALESCE(member_field_id, control_field_id))
                                STORED,

    CONSTRAINT uq_item_field_list_element_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    -- The target of the key by which an element names its parent in its list.
    CONSTRAINT uq_item_field_list_element_list_id
        UNIQUE (tenant_id, scope_id, field_list_id, id),
    CONSTRAINT ck_item_field_list_element_ordinal CHECK (ordinal >= 0),
    CONSTRAINT ck_item_field_list_element_node_kind
        CHECK (node_kind IN ('value', 'record', 'list')),
    CONSTRAINT ck_item_field_list_element_parent_before
        CHECK (parent_element_id IS NULL OR parent_element_id < id),
    CONSTRAINT ck_item_field_list_element_parent_member
        CHECK ((parent_element_id IS NULL) = (member_field_id IS NULL)),
    CONSTRAINT ck_item_field_list_element_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref',
                              'secret_ref', 'record', 'versioned_ref')),
    -- A value holds exactly one typed value; a record or a list holds none.
    CONSTRAINT ck_item_field_list_element_one_value
        CHECK (num_nonnulls(boolean_value, number_value, date_value, text_value,
                            choice_value_id) = CASE WHEN node_kind = 'value' THEN 1 ELSE 0 END),
    CONSTRAINT ck_item_field_list_element_typed_value CHECK (node_kind <> 'value' OR
        CASE value_type
            WHEN 'boolean'       THEN boolean_value IS NOT NULL
            WHEN 'number'        THEN number_value IS NOT NULL
            WHEN 'date'          THEN date_value IS NOT NULL
            WHEN 'text'          THEN text_value IS NOT NULL
            WHEN 'choice'        THEN choice_value_id IS NOT NULL
            WHEN 'ref'           THEN text_value IS NOT NULL
            WHEN 'secret_ref'    THEN text_value IS NOT NULL
            WHEN 'versioned_ref' THEN text_value IS NOT NULL
        END),
    CONSTRAINT ck_item_field_list_element_text_value CHECK (char_length(text_value) <= 4096),
    CONSTRAINT ck_item_field_list_element_enumeration
        CHECK ((value_type = 'choice') = (enumeration_id IS NOT NULL)),
    -- The element belongs to a list of the field it names.
    CONSTRAINT fk_item_field_list_element_item_field_list
        FOREIGN KEY (tenant_id, scope_id, field_list_id, control_field_id)
        REFERENCES worklist.item_field_list (tenant_id, scope_id, id, control_field_id),
    -- A parent is an element of the same list.
    CONSTRAINT fk_item_field_list_element_item_field_list_element_parent
        FOREIGN KEY (tenant_id, scope_id, field_list_id, parent_element_id)
        REFERENCES worklist.item_field_list_element (tenant_id, scope_id, field_list_id, id),
    CONSTRAINT fk_item_field_list_element_control_field_typed_type
        FOREIGN KEY (tenant_id, scope_id, typed_field_id, value_type)
        REFERENCES worklist.control_field (tenant_id, scope_id, id, type),
    CONSTRAINT fk_item_field_list_element_control_field_typed_enumeration
        FOREIGN KEY (tenant_id, scope_id, typed_field_id, enumeration_id)
        REFERENCES worklist.control_field (tenant_id, scope_id, id, enumeration_id),
    CONSTRAINT fk_item_field_list_element_enumeration_value
        FOREIGN KEY (tenant_id, scope_id, enumeration_id, choice_value_id)
        REFERENCES worklist.enumeration_value (tenant_id, scope_id, enumeration_id, id)
);

-- One element per place among the children of one parent, the top included.
CREATE UNIQUE INDEX uq_item_field_list_element_ordinal
    ON worklist.item_field_list_element
       (tenant_id, scope_id, field_list_id, ordinal, COALESCE(parent_element_id, 0));
-- A choice and a reference at most once among the children of one parent.
CREATE UNIQUE INDEX uq_item_field_list_element_choice
    ON worklist.item_field_list_element (tenant_id, scope_id, field_list_id, choice_value_id)
    WHERE value_type = 'choice' AND parent_element_id IS NULL;
CREATE UNIQUE INDEX uq_item_field_list_element_ref
    ON worklist.item_field_list_element
       (tenant_id, scope_id, field_list_id, sha256(replace(text_value, '\', '\\')::bytea))
    WHERE value_type = 'ref' AND parent_element_id IS NULL;
CREATE UNIQUE INDEX uq_item_field_list_element_choice_parent
    ON worklist.item_field_list_element
       (tenant_id, scope_id, field_list_id, parent_element_id, choice_value_id)
    WHERE value_type = 'choice' AND parent_element_id IS NOT NULL;
CREATE UNIQUE INDEX uq_item_field_list_element_ref_parent
    ON worklist.item_field_list_element
       (tenant_id, scope_id, field_list_id, parent_element_id,
        sha256(replace(text_value, '\', '\\')::bytea))
    WHERE value_type = 'ref' AND parent_element_id IS NOT NULL;

ALTER TABLE worklist.item_field_list_element ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_field_list_element FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_field_list_element_tenant_isolation ON worklist.item_field_list_element
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.item_field_list_element TO kumbuka_worklist;

COMMENT ON TABLE worklist.item_field_list_element IS
    'An element of a list an act writes, at its place, never changed.';
COMMENT ON COLUMN worklist.item_field_list_element.node_kind IS
    'value, holding one value; record, holding its members as children; list, holding its values as children.';
COMMENT ON COLUMN worklist.item_field_list_element.member_field_id IS
    'The declaration a nested element is a member of; empty at the top, where the field of the list is the declaration.';
COMMENT ON COLUMN worklist.item_field_list_element.typed_field_id IS
    'The declaration whose type and enumeration the element carries: its member, else the field of its list.';

-- ---------------------------------------------------------------------------
-- item_field_value: the projection of the value in force of every field not
-- marked many of an item, one row per item and field, written in the
-- transaction of the act. A later act moves the projected columns of the
-- row, and nothing else of it.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_field_value (
    id                BIGINT   GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         UUID     NOT NULL,
    scope_id          UUID     NOT NULL,

    item_id           UUID     NOT NULL,
    control_field_id  BIGINT   NOT NULL,
    field_value_id    BIGINT   NOT NULL,
    act_id            BIGINT,
    boolean_value     BOOLEAN,
    number_value      NUMERIC,
    date_value        DATE,
    text_value        TEXT,
    choice_value_id   BIGINT,
    item_type_id      BIGINT,
    item_number       BIGINT,
    field_name        TEXT,
    choice_ordinal    INTEGER,

    CONSTRAINT uq_item_field_value_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_item_field_value_item_control_field
        UNIQUE (tenant_id, scope_id, item_id, control_field_id),
    CONSTRAINT ck_item_field_value_text_value CHECK (char_length(text_value) <= 4096),
    CONSTRAINT fk_item_field_value_item
        FOREIGN KEY (tenant_id, scope_id, item_id)
        REFERENCES worklist.item (tenant_id, scope_id, id),
    CONSTRAINT fk_item_field_value_control_field
        FOREIGN KEY (tenant_id, scope_id, control_field_id)
        REFERENCES worklist.control_field (tenant_id, scope_id, id),
    CONSTRAINT fk_item_field_value_field_value
        FOREIGN KEY (tenant_id, scope_id, field_value_id)
        REFERENCES worklist.field_value (tenant_id, scope_id, id),
    -- The last act is an act on the same item.
    CONSTRAINT fk_item_field_value_item_act
        FOREIGN KEY (tenant_id, scope_id, item_id, act_id)
        REFERENCES worklist.item_act (tenant_id, scope_id, item_id, id),
    CONSTRAINT fk_item_field_value_enumeration_value
        FOREIGN KEY (tenant_id, scope_id, choice_value_id)
        REFERENCES worklist.enumeration_value (tenant_id, scope_id, id)
);

CREATE INDEX idx_item_field_value_number
    ON worklist.item_field_value (tenant_id, scope_id, control_field_id, number_value, item_id);
CREATE INDEX idx_item_field_value_date
    ON worklist.item_field_value (tenant_id, scope_id, control_field_id, date_value, item_id);
CREATE INDEX idx_item_field_value_choice
    ON worklist.item_field_value (tenant_id, scope_id, control_field_id, choice_value_id, item_id);
CREATE INDEX idx_item_field_value_listing_number
    ON worklist.item_field_value
       (tenant_id, scope_id, item_type_id, field_name, number_value, item_number);
CREATE INDEX idx_item_field_value_listing_date
    ON worklist.item_field_value
       (tenant_id, scope_id, item_type_id, field_name, date_value, item_number);
CREATE INDEX idx_item_field_value_listing_choice
    ON worklist.item_field_value
       (tenant_id, scope_id, item_type_id, field_name, choice_ordinal, item_number);
CREATE INDEX idx_item_field_value_listing_boolean
    ON worklist.item_field_value
       (tenant_id, scope_id, item_type_id, field_name, boolean_value, item_number);

ALTER TABLE worklist.item_field_value ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_field_value FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_field_value_tenant_isolation ON worklist.item_field_value
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON worklist.item_field_value TO kumbuka_worklist;
GRANT UPDATE (field_value_id, act_id, boolean_value, number_value, date_value, text_value,
              choice_value_id, choice_ordinal)
    ON worklist.item_field_value TO kumbuka_worklist;

COMMENT ON TABLE worklist.item_field_value IS
    'The value in force of a field of an item not marked many, as the last act wrote it.';

-- ---------------------------------------------------------------------------
-- item_field_member: the projection of the list in force of every field
-- marked many of an item, one row per element without a parent, written in
-- the transaction of the act. A later act deletes the rows of the field and
-- writes its own.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_field_member (
    id                BIGINT   GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         UUID     NOT NULL,
    scope_id          UUID     NOT NULL,

    item_id           UUID     NOT NULL,
    control_field_id  BIGINT   NOT NULL,
    field_list_id     BIGINT   NOT NULL,
    ordinal           INTEGER  NOT NULL,
    value_type        TEXT     NOT NULL,
    boolean_value     BOOLEAN,
    number_value      NUMERIC,
    date_value        DATE,
    text_value        TEXT,
    choice_value_id   BIGINT,
    item_type_id      BIGINT   NOT NULL,
    item_number       BIGINT   NOT NULL,
    field_name        TEXT     NOT NULL,

    CONSTRAINT uq_item_field_member_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_item_field_member_item_control_field_ordinal
        UNIQUE (tenant_id, scope_id, item_id, control_field_id, ordinal),
    CONSTRAINT ck_item_field_member_ordinal CHECK (ordinal >= 0),
    CONSTRAINT ck_item_field_member_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref',
                              'secret_ref')),
    CONSTRAINT ck_item_field_member_one_value
        CHECK (num_nonnulls(boolean_value, number_value, date_value, text_value,
                            choice_value_id) = 1),
    CONSTRAINT ck_item_field_member_typed_value CHECK (CASE value_type
        WHEN 'boolean'    THEN boolean_value IS NOT NULL
        WHEN 'number'     THEN number_value IS NOT NULL
        WHEN 'date'       THEN date_value IS NOT NULL
        WHEN 'text'       THEN text_value IS NOT NULL
        WHEN 'choice'     THEN choice_value_id IS NOT NULL
        WHEN 'ref'        THEN text_value IS NOT NULL
        WHEN 'secret_ref' THEN text_value IS NOT NULL
    END),
    CONSTRAINT ck_item_field_member_text_value CHECK (char_length(text_value) <= 4096),
    CONSTRAINT fk_item_field_member_item
        FOREIGN KEY (tenant_id, scope_id, item_id)
        REFERENCES worklist.item (tenant_id, scope_id, id),
    CONSTRAINT fk_item_field_member_control_field_type
        FOREIGN KEY (tenant_id, scope_id, control_field_id, value_type)
        REFERENCES worklist.control_field (tenant_id, scope_id, id, type),
    CONSTRAINT fk_item_field_member_item_field_list
        FOREIGN KEY (tenant_id, scope_id, field_list_id, control_field_id)
        REFERENCES worklist.item_field_list (tenant_id, scope_id, id, control_field_id),
    CONSTRAINT fk_item_field_member_enumeration_value
        FOREIGN KEY (tenant_id, scope_id, choice_value_id)
        REFERENCES worklist.enumeration_value (tenant_id, scope_id, id)
);

CREATE INDEX idx_item_field_member_boolean
    ON worklist.item_field_member
       (tenant_id, scope_id, item_type_id, field_name, boolean_value, item_number)
    WHERE value_type = 'boolean';
CREATE INDEX idx_item_field_member_number
    ON worklist.item_field_member
       (tenant_id, scope_id, item_type_id, field_name, number_value, item_number)
    WHERE value_type = 'number';
CREATE INDEX idx_item_field_member_date
    ON worklist.item_field_member
       (tenant_id, scope_id, item_type_id, field_name, date_value, item_number)
    WHERE value_type = 'date';
CREATE INDEX idx_item_field_member_choice
    ON worklist.item_field_member
       (tenant_id, scope_id, item_type_id, field_name, choice_value_id, item_number)
    WHERE value_type = 'choice';
CREATE INDEX idx_item_field_member_text
    ON worklist.item_field_member
       (tenant_id, scope_id, item_type_id, field_name,
        sha256(replace(text_value, '\', '\\')::bytea), item_number)
    WHERE value_type = 'text';
CREATE INDEX idx_item_field_member_ref
    ON worklist.item_field_member
       (tenant_id, scope_id, item_type_id, field_name,
        sha256(replace(text_value, '\', '\\')::bytea), item_number)
    WHERE value_type = 'ref';
CREATE INDEX idx_item_field_member_secret_ref
    ON worklist.item_field_member
       (tenant_id, scope_id, item_type_id, field_name,
        sha256(replace(text_value, '\', '\\')::bytea), item_number)
    WHERE value_type = 'secret_ref';

ALTER TABLE worklist.item_field_member ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_field_member FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_field_member_tenant_isolation ON worklist.item_field_member
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, DELETE ON worklist.item_field_member TO kumbuka_worklist;

COMMENT ON TABLE worklist.item_field_member IS
    'An element of the list in force of a field of an item marked many.';

-- ---------------------------------------------------------------------------
-- item_draft_fields: the draft workspace of the control fields of an item in
-- phase draft, its values as the caller wrote them, unchecked. The owner is
-- the draft; submit and discard delete its workspace.
-- ---------------------------------------------------------------------------
CREATE TABLE worklist.item_draft_fields (
    id         BIGINT  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id  UUID    NOT NULL,
    scope_id   UUID    NOT NULL,

    item_id    UUID    NOT NULL,
    document   JSONB   NOT NULL,

    CONSTRAINT uq_item_draft_fields_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    CONSTRAINT uq_item_draft_fields_item UNIQUE (tenant_id, scope_id, item_id),
    CONSTRAINT ck_item_draft_fields_document CHECK (jsonb_typeof(document) = 'object'),
    CONSTRAINT fk_item_draft_fields_item
        FOREIGN KEY (tenant_id, scope_id, item_id)
        REFERENCES worklist.item (tenant_id, scope_id, id)
);

ALTER TABLE worklist.item_draft_fields ENABLE ROW LEVEL SECURITY;
ALTER TABLE worklist.item_draft_fields FORCE  ROW LEVEL SECURITY;
CREATE POLICY item_draft_fields_tenant_isolation ON worklist.item_draft_fields
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT, DELETE ON worklist.item_draft_fields TO kumbuka_worklist;
GRANT UPDATE (document) ON worklist.item_draft_fields TO kumbuka_worklist;

COMMENT ON TABLE worklist.item_draft_fields IS
    'The values a draft carries, as written, unchecked: the one changeable place of the control fields.';
