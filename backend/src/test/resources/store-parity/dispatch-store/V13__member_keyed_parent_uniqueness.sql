-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V13 of the store line: a choice and a ref unique under a parent per member.
--
-- A choice or a ref is held once under a parent element for each member
-- (REA-0027 D4 as corrected): the two partial unique indexes V11 put on the
-- elements under a parent carry member_field_id in their key, right after
-- parent_element_id.
--
-- MEASURED BEFORE: the parent of an element is an element of kind list or of
-- kind record. Under a list the writer of a tree gives every child the member
-- of the list, so for such a list a key without the member already held the
-- rule there; that a child fits its parent is kept before the write, not by
-- the store (REA-0027 D6). Under a record the children are different members,
-- and V11 keyed the uniqueness on the parent alone: two members of type ref
-- with the same address (a reporter and an owner), or two members of type
-- choice of one enumeration with the same value, violate
-- uq_field_list_element_ref_parent or uq_field_list_element_choice_parent,
-- and the write ends as a database error instead of being taken.
--
-- NOT ADDITIVE, AND ADMITTED. Every other migration of this line from V6 on
-- is additive. This one drops two indexes and creates them again under their
-- names; it is the fourth exception to that rule, admitted by the operator
-- for exactly this case: the replaced index is wider than the old one. Its
-- key is the old key with one column more and its predicate is the old
-- predicate, so two rows that differ in the old key differ in the new one,
-- and every row the store holds satisfies the new index as it satisfied the
-- old. For a list whose children carry its member the rule is unchanged. No
-- column, no check, no table, no grant, no trigger, and nothing of V1 to V12
-- changed. N-1 compatible as held by the author: the image before this one
-- names neither index in a statement, and its community type check refuses
-- every declaration with a parent, so it writes no element under a record. A
-- build whose replaced check admits records writes rows that satisfy the new
-- indexes, as every row that satisfies the old key satisfies the wider one.
--
-- 1. uq_field_list_element_choice_parent: dropped and created again on
--    (tenant_id, scope_id, field_list_id, parent_element_id, member_field_id,
--    choice_value_id), where value_type = 'choice' and parent_element_id is
--    not null.
--
-- 2. uq_field_list_element_ref_parent: dropped and created again on
--    (tenant_id, scope_id, field_list_id, parent_element_id, member_field_id,
--    the SHA-256 digest of text_value of REA-0026 D19), where value_type =
--    'ref' and parent_element_id is not null.
-- ===========================================================================

DROP INDEX dispatch.uq_field_list_element_choice_parent;
DROP INDEX dispatch.uq_field_list_element_ref_parent;

-- ---------------------------------------------------------------------------
-- 1. A choice at most once among the elements of one parent and one member.
-- ---------------------------------------------------------------------------
CREATE UNIQUE INDEX uq_field_list_element_choice_parent
    ON dispatch.field_list_element (tenant_id, scope_id, field_list_id, parent_element_id,
                                    member_field_id, choice_value_id)
    WHERE value_type = 'choice' AND parent_element_id IS NOT NULL;

-- ---------------------------------------------------------------------------
-- 2. A ref at most once among the elements of one parent and one member.
-- ---------------------------------------------------------------------------
CREATE UNIQUE INDEX uq_field_list_element_ref_parent
    ON dispatch.field_list_element (tenant_id, scope_id, field_list_id, parent_element_id,
                                    member_field_id,
                                    (sha256(replace(text_value, '\', '\\')::bytea)))
    WHERE value_type = 'ref' AND parent_element_id IS NOT NULL;
