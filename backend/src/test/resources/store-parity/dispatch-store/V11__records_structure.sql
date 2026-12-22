-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V11 of the store line: the structure of a record.
--
-- The store of step S1 of REA-0027 (D1 to D5, D21, annex A1): what a record of
-- the enterprise edition needs in the community store, and nothing of its
-- logic. A record is held as a tree of elements under a list; a declaration
-- has a parent. No statement of the community service names anything added
-- here, and the community check keeps refusing the types record and
-- versioned_ref; the enterprise part writes and checks them.
--
-- ADDITIVE, with the three exceptions the operator admitted (D1):
--   - the uniqueness of a field name in its version is replaced by a weaker
--     one, per parent: it admits every row the old one admitted, and more;
--   - the type and enumeration keys of an element move from control_field_id
--     onto typed_field_id, which equals control_field_id on every row an
--     image before V11 writes (it names no member);
--   - three predicates on parent_element_id, a column of V10 that no image
--     writes, are narrowed: a parent precedes its child instead of differing
--     from it, a parent requires a member, and a choice or a ref is unique
--     under a parent. THE PRECONDITION below stops V11 before any of this
--     where an element has a parent, so no row meets the narrowed predicates.
-- Everything else adds a column with a default, nullable columns, a stored
-- generated column, widened checks and indexes. No drop of a column or a
-- table, no rename, no trigger, no JSON, nothing of V1 to V10 changed, no new
-- table and so no new grant: the runtime role keeps exactly its privileges of
-- V10 on the four tables changed here. N-1 compatible as held by the author:
-- the image before this one names none of the new columns, writes no parent,
-- no member and no record, and every row it writes satisfies the changed
-- checks and keys; an element it writes takes node_kind value, no member, and
-- its control field as its type.
--
-- THE PRECONDITION. A query cannot answer whether any element has a parent:
-- the migrator owns the table, its row level security is forced, and the
-- callback binds one tenant, so a SELECT would see that tenant's rows alone.
-- The validation of a check reads every row of the table regardless of any
-- policy. So the block adds a check that refuses a parent, and drops it again
-- at once; where the validation fails, it raises KD004 in place of the
-- violation. Both statements run in a subtransaction of the block that the
-- exception handler rolls back, and the raise aborts the transaction of the
-- whole migration, so a stopped V11 writes nothing. The message names no
-- value of a row. ERRCODE KD004 is application-defined, the next free one of
-- the line's own class KD after KD001 in V1 (D21); a probe matches on it
-- rather than on the message text.
--
-- 1. control_field (D1, D3): parent_field_id, nullable, keyed onto a field of
--    the same version and below the declaration's own identity, so that every
--    chain of parents is finite. The name is unique among the declarations of
--    one parent, a missing parent folded to 0, a value no identity takes (as
--    V10 folds the parent of an element). ck_control_field_type takes record
--    and versioned_ref after the types of V10.
--
-- 2. field_value (D1): ck_field_value_value_type and ck_field_value_typed_value
--    take versioned_ref, its value held in text_value. A record is never a
--    field value: it is held as a list (D2).
--
-- 3. field_list (D2, D5): ck_field_list_value_type takes record and
--    versioned_ref. The index idx_field_list_control_field_act finds the list
--    of a field by its act, the read of the value in force of a record.
--
-- 4. field_list_element (D2, D3, D4):
--      - node_kind, value, record or list, value by default;
--      - member_field_id, nullable: the declaration a nested element holds a
--        value of; set exactly when the element has a parent;
--      - typed_field_id, the member where there is one and the field of the
--        list otherwise, stored so that the type and enumeration keys stand
--        on it: every element is of the type of its declaration, whatever its
--        kind;
--      - a parent precedes its child;
--      - an element of kind value holds exactly one value, a record or a list
--        none; the typed value check holds kind value alone. Its CASE takes
--        the branch of versioned_ref, without which it would answer NULL for
--        a versioned_ref and pass one with no text_value (the trap V9 section
--        2 names);
--      - ck_field_list_element_value_type takes record and versioned_ref, as
--        the element carries the type of its declaration;
--      - a choice and a ref at most once among the elements of one parent,
--        beside the indexes of V10 that hold them once at the top; the ref by
--        the SHA-256 digest of REA-0026 D19, as V10 section 4 explains.
--    No check, key or index names versioned_ref or record beyond the type
--    checks and the kind of an element: a rule of an enterprise type is the
--    enterprise check's (D4, ADR-0018/C12).
--
-- 5. instance_field_member is unchanged (D5): no element of a record and no
--    versioned_ref is projected into it.
--
-- What the store does not check, left to the enterprise check before the
-- write (D6): that a member belongs to the record of its parent element, that
-- the kind of an element fits its declaration, that a member is declared under
-- the field of its record, that a versioned_ref is held once, and the bounds
-- of depth and size (D20).
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- The precondition: no element has a parent, in any tenant.
-- ---------------------------------------------------------------------------
DO $do$
BEGIN
    ALTER TABLE dispatch.field_list_element
        ADD CONSTRAINT ck_field_list_element_no_parent_before_v11
            CHECK (parent_element_id IS NULL);
    ALTER TABLE dispatch.field_list_element
        DROP CONSTRAINT ck_field_list_element_no_parent_before_v11;
EXCEPTION
    WHEN check_violation THEN
        RAISE EXCEPTION
            'the store holds an element of a list that has a parent, and V11 narrows the '
            'predicates on parent_element_id that such an element may not satisfy. No image '
            'of the community edition writes a parent; find the elements with a parent and '
            'decide on them before V11 runs again. V11 has written nothing.'
            USING ERRCODE = 'KD004';
END
$do$;

-- ---------------------------------------------------------------------------
-- 1. control_field: the parent of a declaration, the name per parent, and the
-- types of stage 2.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.control_field
    ADD COLUMN parent_field_id BIGINT;

ALTER TABLE dispatch.control_field
    ADD CONSTRAINT fk_control_field_control_field_parent
        FOREIGN KEY (tenant_id, scope_id, definition_version_id, parent_field_id)
        REFERENCES dispatch.control_field (tenant_id, scope_id, definition_version_id, id);

ALTER TABLE dispatch.control_field
    ADD CONSTRAINT ck_control_field_parent_before
        CHECK (parent_field_id IS NULL OR parent_field_id < id);

ALTER TABLE dispatch.control_field
    DROP CONSTRAINT uq_control_field_version_name;

-- A name once among the declarations of one parent; a missing parent folds
-- to 0, which no identity takes.
CREATE UNIQUE INDEX uq_control_field_version_parent_name
    ON dispatch.control_field (tenant_id, scope_id, definition_version_id,
                               (COALESCE(parent_field_id, 0)), name);

ALTER TABLE dispatch.control_field
    DROP CONSTRAINT ck_control_field_type;

ALTER TABLE dispatch.control_field
    ADD CONSTRAINT ck_control_field_type
        CHECK (type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref', 'secret_ref',
                        'record', 'versioned_ref'));

COMMENT ON COLUMN dispatch.control_field.parent_field_id IS
    'The record this field is a member of, a field of the same version declared before it; empty at the top.';

-- ---------------------------------------------------------------------------
-- 2. field_value: versioned_ref, its value in text_value.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.field_value
    DROP CONSTRAINT ck_field_value_value_type;

ALTER TABLE dispatch.field_value
    ADD CONSTRAINT ck_field_value_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref',
                              'secret_ref', 'versioned_ref'));

ALTER TABLE dispatch.field_value
    DROP CONSTRAINT ck_field_value_typed_value;

ALTER TABLE dispatch.field_value
    ADD CONSTRAINT ck_field_value_typed_value CHECK (CASE value_type
        WHEN 'boolean'       THEN boolean_value IS NOT NULL
        WHEN 'number'        THEN number_value IS NOT NULL
        WHEN 'date'          THEN date_value IS NOT NULL
        WHEN 'text'          THEN text_value IS NOT NULL
        WHEN 'choice'        THEN choice_value_id IS NOT NULL
        WHEN 'ref'           THEN text_value IS NOT NULL
        WHEN 'secret_ref'    THEN text_value IS NOT NULL
        WHEN 'versioned_ref' THEN text_value IS NOT NULL
    END);

-- ---------------------------------------------------------------------------
-- 3. field_list: the types of stage 2, and the list of a field by its act.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.field_list
    DROP CONSTRAINT ck_field_list_value_type;

ALTER TABLE dispatch.field_list
    ADD CONSTRAINT ck_field_list_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref',
                              'secret_ref', 'record', 'versioned_ref'));

CREATE INDEX idx_field_list_control_field_act
    ON dispatch.field_list (tenant_id, scope_id, control_field_id, act_id);

-- ---------------------------------------------------------------------------
-- 4. field_list_element: the tree of a record.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.field_list_element
    ADD COLUMN node_kind TEXT NOT NULL DEFAULT 'value',
    ADD COLUMN member_field_id BIGINT;

ALTER TABLE dispatch.field_list_element
    ADD COLUMN typed_field_id BIGINT
        GENERATED ALWAYS AS (COALESCE(member_field_id, control_field_id)) STORED;

ALTER TABLE dispatch.field_list_element
    ADD CONSTRAINT ck_field_list_element_node_kind
        CHECK (node_kind IN ('value', 'record', 'list'));

-- A nested element holds a member, and an element at the top none.
ALTER TABLE dispatch.field_list_element
    ADD CONSTRAINT ck_field_list_element_parent_member
        CHECK ((parent_element_id IS NULL) = (member_field_id IS NULL));

ALTER TABLE dispatch.field_list_element
    DROP CONSTRAINT ck_field_list_element_parent_other;

ALTER TABLE dispatch.field_list_element
    ADD CONSTRAINT ck_field_list_element_parent_before
        CHECK (parent_element_id IS NULL OR parent_element_id < id);

ALTER TABLE dispatch.field_list_element
    DROP CONSTRAINT ck_field_list_element_one_value;

ALTER TABLE dispatch.field_list_element
    ADD CONSTRAINT ck_field_list_element_one_value
        CHECK (num_nonnulls(boolean_value, number_value, date_value, text_value,
                            choice_value_id) = CASE WHEN node_kind = 'value' THEN 1 ELSE 0 END);

ALTER TABLE dispatch.field_list_element
    DROP CONSTRAINT ck_field_list_element_typed_value;

ALTER TABLE dispatch.field_list_element
    ADD CONSTRAINT ck_field_list_element_typed_value CHECK (node_kind <> 'value' OR CASE value_type
        WHEN 'boolean'       THEN boolean_value IS NOT NULL
        WHEN 'number'        THEN number_value IS NOT NULL
        WHEN 'date'          THEN date_value IS NOT NULL
        WHEN 'text'          THEN text_value IS NOT NULL
        WHEN 'choice'        THEN choice_value_id IS NOT NULL
        WHEN 'ref'           THEN text_value IS NOT NULL
        WHEN 'secret_ref'    THEN text_value IS NOT NULL
        WHEN 'versioned_ref' THEN text_value IS NOT NULL
    END);

ALTER TABLE dispatch.field_list_element
    DROP CONSTRAINT ck_field_list_element_value_type;

ALTER TABLE dispatch.field_list_element
    ADD CONSTRAINT ck_field_list_element_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref',
                              'secret_ref', 'record', 'versioned_ref'));

-- The type and the enumeration of an element are those of its declaration.
ALTER TABLE dispatch.field_list_element
    DROP CONSTRAINT fk_field_list_element_control_field_type,
    DROP CONSTRAINT fk_field_list_element_control_field_enumeration;

ALTER TABLE dispatch.field_list_element
    ADD CONSTRAINT fk_field_list_element_control_field_typed_type
        FOREIGN KEY (tenant_id, scope_id, typed_field_id, value_type)
        REFERENCES dispatch.control_field (tenant_id, scope_id, id, type),
    ADD CONSTRAINT fk_field_list_element_control_field_typed_enumeration
        FOREIGN KEY (tenant_id, scope_id, typed_field_id, enumeration_id)
        REFERENCES dispatch.control_field (tenant_id, scope_id, id, enumeration_id);

-- A choice or a ref at most once among the elements of one parent.
CREATE UNIQUE INDEX uq_field_list_element_choice_parent
    ON dispatch.field_list_element (tenant_id, scope_id, field_list_id, parent_element_id,
                                    choice_value_id)
    WHERE value_type = 'choice' AND parent_element_id IS NOT NULL;
CREATE UNIQUE INDEX uq_field_list_element_ref_parent
    ON dispatch.field_list_element (tenant_id, scope_id, field_list_id, parent_element_id,
                                    (sha256(replace(text_value, '\', '\\')::bytea)))
    WHERE value_type = 'ref' AND parent_element_id IS NOT NULL;

COMMENT ON COLUMN dispatch.field_list_element.node_kind IS
    'value, holding one value; record, holding its members as children; list, holding its values as children.';
COMMENT ON COLUMN dispatch.field_list_element.member_field_id IS
    'The declaration a nested element is a member of; empty at the top, where the field of the list is the declaration.';
COMMENT ON COLUMN dispatch.field_list_element.typed_field_id IS
    'The declaration whose type and enumeration the element carries: its member, else the field of its list.';
