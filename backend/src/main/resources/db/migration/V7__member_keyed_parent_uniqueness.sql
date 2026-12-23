-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V7 of the store line: a choice and a ref unique under a parent per member.
--
-- A choice or a ref is held once under a parent element for each member
-- (REA-0027 D4 as corrected): the two partial unique indexes V5 put on the
-- elements under a parent carry member_field_id in their key, right after
-- parent_element_id.
--
-- MEASURED BEFORE: the parent of an element is an element of kind list or of
-- kind record. Under a list the writer of a tree gives every child the member
-- of the list, so for such a list a key without the member already held the
-- rule there; that a child fits its parent is kept by the writer before the
-- write, not by the store.
-- Under a record the children are different members, and V5 keyed the
-- uniqueness on the parent alone: two members of type ref with the same
-- address, or two members of type choice of one enumeration with the same
-- value, violate uq_item_field_list_element_ref_parent or
-- uq_item_field_list_element_choice_parent, and the write ends as a database
-- error instead of being taken.
--
-- THE TEMPLATE
--
-- V13__member_keyed_parent_uniqueness.sql of the store line
-- backend/src/main/resources/db/store of Kumbuka-ai/kumbuka-dispatch at
-- e0788ffeffb013953e7708c1d8a28a22c3c86751 makes the same change to
-- dispatch.field_list_element; this migration takes its form, on the
-- worklist's table and under the worklist's names.
--
-- NOT ADDITIVE, AND ADMITTED. The migrations of this line are additive; this
-- one drops two indexes and creates them again under their names. It is an
-- exception to that rule, admitted by the operator for exactly this case:
-- the replaced index is wider than the old one. Its key is the old key with
-- one column more and its predicate and its expression are the old ones, so
-- two rows that differ in the old key differ in the new one, and every row
-- the store holds satisfies the new index as it satisfied the old. For a list
-- whose children carry its member the rule is unchanged. No column, no check, no table, no grant, no policy,
-- no trigger, and nothing of V1 to V6 changed. N-1 compatible as held by the
-- author: the image before this one names neither index in a statement, and
-- its community type check refuses every declaration with a parent, so it
-- writes no element under a record. A build whose type check admits records
-- writes rows that satisfy the new indexes, as every row that satisfies the
-- old key satisfies the wider one.
--
-- 1. uq_item_field_list_element_choice_parent: dropped and created again on
--    (tenant_id, scope_id, field_list_id, parent_element_id, member_field_id,
--    choice_value_id), where value_type = 'choice' and parent_element_id is
--    not null.
--
-- 2. uq_item_field_list_element_ref_parent: dropped and created again on
--    (tenant_id, scope_id, field_list_id, parent_element_id, member_field_id,
--    the SHA-256 digest of text_value), where value_type = 'ref' and
--    parent_element_id is not null.
-- ===========================================================================

DROP INDEX worklist.uq_item_field_list_element_choice_parent;
DROP INDEX worklist.uq_item_field_list_element_ref_parent;

-- ---------------------------------------------------------------------------
-- 1. A choice at most once among the elements of one parent and one member.
-- ---------------------------------------------------------------------------
CREATE UNIQUE INDEX uq_item_field_list_element_choice_parent
    ON worklist.item_field_list_element
       (tenant_id, scope_id, field_list_id, parent_element_id, member_field_id,
        choice_value_id)
    WHERE value_type = 'choice' AND parent_element_id IS NOT NULL;

-- ---------------------------------------------------------------------------
-- 2. A ref at most once among the elements of one parent and one member.
-- ---------------------------------------------------------------------------
CREATE UNIQUE INDEX uq_item_field_list_element_ref_parent
    ON worklist.item_field_list_element
       (tenant_id, scope_id, field_list_id, parent_element_id, member_field_id,
        sha256(replace(text_value, '\', '\\')::bytea))
    WHERE value_type = 'ref' AND parent_element_id IS NOT NULL;
