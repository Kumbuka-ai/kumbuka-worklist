-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V9 of the store line: the field type ref, and the due date of a task.
--
-- Two of the additions the process engine needs (REA-0010 S10, D44, D47):
--
-- - THE FIELD TYPE ref (REQ-0222): a control field may be declared of the
--   type ref, whose value is the complete address of an object of the
--   platform -- dispatch://..., worklist://... or document://... -- checked
--   for its form by the service and never resolved (TAR-0004 2.2). Its value
--   stands in text_value, as a text does, under the bound of 4096 characters
--   that column already has; it sorts nothing, so no index is added for it.
--
-- - THE DUE DATE of a task (REQ-0223): a calendar day without time, optional,
--   written with create and changed or emptied by update while the task is a
--   draft. The service never derives one. query narrows the tasks of a
--   selector by it: due_until, on or before a day, and overdue, not closed
--   and due before the current day in UTC.
--
-- ADDITIVE ONLY, as every migration of this line from V6 on: three checks
-- widened, one nullable column without a default, one index, one grant. No
-- drop of a column or a table, no rename, no narrowing constraint, no
-- trigger, and nothing of V1 to V8 changed. N-1 compatible as held by the
-- author: the image before this one names neither the type ref nor the
-- column due_date in a statement, so it writes the rows it wrote before; they
-- satisfy the widened checks as they did the old ones, and a task it inserts
-- carries no due date. The copy of the stock of step 4 writes no due date.
--
-- 1. ck_control_field_type and ck_field_value_value_type take the type ref:
--    each check is dropped and added again under its name with the types of
--    V3 in their order and the new one last, and validated once against
--    every row.
--
-- 2. ck_field_value_typed_value takes the branch of ref, whose value is set
--    in text_value. Without that branch the CASE of the check answers NULL
--    for a value of the type ref, and a CHECK passes on NULL: the store would
--    take a ref with no value at all. The check is dropped and added again
--    under its name with the branches of V3 and the new one last.
--    ck_field_value_one_value and ck_field_value_text_value need no change.
--
-- 3. task.due_date, of the type date, nullable and without a default: every
--    task the store holds comes out of the ALTER without one, as the service
--    writes a task whose create names none.
--
-- 4. The index of the two filters, built as the indexes of V7 are: the
--    tenant, the scope and the selector a listing names, the due date, and
--    the address last, so that a listing narrowed by its due date walks it.
--
-- 5. The privilege of kumbuka_dispatch: the new column keeps the table's
--    SELECT and INSERT, which name no column, and takes UPDATE, since an
--    update of a draft changes and empties it.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. The type ref among the types of a control field and of a field value.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.control_field
    DROP CONSTRAINT ck_control_field_type;

ALTER TABLE dispatch.control_field
    ADD CONSTRAINT ck_control_field_type
        CHECK (type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref'));

ALTER TABLE dispatch.field_value
    DROP CONSTRAINT ck_field_value_value_type;

ALTER TABLE dispatch.field_value
    ADD CONSTRAINT ck_field_value_value_type
        CHECK (value_type IN ('boolean', 'number', 'date', 'text', 'choice', 'ref'));

-- ---------------------------------------------------------------------------
-- 2. A value of the type ref stands in text_value.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.field_value
    DROP CONSTRAINT ck_field_value_typed_value;

ALTER TABLE dispatch.field_value
    ADD CONSTRAINT ck_field_value_typed_value CHECK (CASE value_type
        WHEN 'boolean' THEN boolean_value IS NOT NULL
        WHEN 'number'  THEN number_value IS NOT NULL
        WHEN 'date'    THEN date_value IS NOT NULL
        WHEN 'text'    THEN text_value IS NOT NULL
        WHEN 'choice'  THEN choice_value_id IS NOT NULL
        WHEN 'ref'     THEN text_value IS NOT NULL
    END);

-- ---------------------------------------------------------------------------
-- 3. The due date of a task.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.task
    ADD COLUMN due_date DATE;

COMMENT ON COLUMN dispatch.task.due_date IS
    'The calendar day the task is due, as its create or an update of its draft named it; never derived.';

-- ---------------------------------------------------------------------------
-- 4. The index a listing narrowed by the due date walks, ending on the address.
-- ---------------------------------------------------------------------------
CREATE INDEX idx_task_listing_due_date
    ON dispatch.task (tenant_id, scope_id, selector_id, due_date, instance_number, sub);

-- ---------------------------------------------------------------------------
-- 5. The one new column an update changes.
-- ---------------------------------------------------------------------------
GRANT UPDATE (due_date) ON dispatch.task TO kumbuka_dispatch;
