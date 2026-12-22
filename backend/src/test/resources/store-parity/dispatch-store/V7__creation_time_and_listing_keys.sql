-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V7 of the store line: the time of creation, and the keys a listing walks.
--
-- What `query` sorts by and narrows on, as columns of the rows it lists, so
-- that every declared sort walks an index and sorts nothing (REA-0010 D41,
-- D42): the time of creation of an instance and of a task, a task's copies of
-- the selector and the number of its instance, and a value in force's copies
-- of the selector and the number of its instance, the name of its control
-- field and the place its choice takes in its enumeration.
--
-- ADDITIVE ONLY, as every migration of this line from V6 on: new columns, all
-- of them nullable, two of them with a default; new indexes; one grant. No
-- drop, no rename, no narrowing constraint, no trigger, and nothing of V1 to
-- V6 changed. N-1 compatible as held by the author: the image before this one
-- names none of the new columns in a statement, so it writes the rows it wrote
-- before. Such a row takes the default time of creation and no copy; it stays
-- valid, and the listing finds it again once the fill below runs over it a
-- second time (D41). The copy of the stock of step 4 writes the same rows.
--
-- 1. THE COLUMNS are added without a default, so that the rows the store holds
--    already come out of the ALTER empty and the fill can tell them apart.
--
-- 2. THE FILL gives every row without a value the value its source holds, and
--    leaves a row that carries one as it is, so a second run changes nothing
--    it did before (D41: the opening of step 7 runs it again after the copy).
--    Each column is filled by a statement of its own:
--      - instance.created_at: the time of the instance's first act, whatever
--        its kind -- the start, or the import of the copy;
--      - task.created_at: the time of the task's first act; a draft that has
--        none takes the time of the last change of its draft;
--      - task.selector_id and task.instance_number: the selector and the
--        number of the task's instance;
--      - instance_field_value.selector_id, instance_number, field_name: the
--        selector and the number of the value's instance, and the name of its
--        control field;
--      - instance_field_value.choice_ordinal: the place in its enumeration of
--        the value a choice in force names.
--    The service writes every one of these columns itself, in the transaction
--    that writes the row: a task and an instance at their insert, with the
--    time of the call that creates them; a value in force with start and with
--    accept (D18).
--
-- 3. THE DEFAULTS: the time of creation of an instance and of a task takes
--    now() where an insert names none, which is how the image before this one
--    and the copy write it. The service never reads it back as a token.
--
-- 4. THE INDEXES each begin with the tenant and the scope and end on the
--    address, so that every sort of a listing is total and walks an index
--    (D41, D42): the instances of a selector by creation (the order by the
--    address walks uq_instance_selector_number of V1); the tasks of a
--    selector by creation and by their address; and the instances of a
--    selector by the value in force of one control field, one index per
--    sortable type -- number, date, choice by the place of its value in its
--    enumeration, and boolean. No index on text_value: a text field sorts
--    nothing in this wave. The indexes of V4 section 12 stay.
--
-- 5. THE PRIVILEGES of kumbuka_dispatch, column by column. Every new column
--    keeps the table's SELECT and INSERT, which name no column. None of them
--    takes UPDATE but instance_field_value.choice_ordinal: a value in force is
--    carried forward by an acceptance (V4, D18), and its place in the
--    enumeration with it. The time of creation and the copies of the
--    selector, the number and the field's name never change.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. The columns.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.instance
    ADD COLUMN created_at TIMESTAMPTZ;

ALTER TABLE dispatch.task
    ADD COLUMN created_at TIMESTAMPTZ,
    ADD COLUMN selector_id BIGINT,
    ADD COLUMN instance_number BIGINT;

ALTER TABLE dispatch.instance_field_value
    ADD COLUMN selector_id BIGINT,
    ADD COLUMN instance_number BIGINT,
    ADD COLUMN field_name TEXT,
    ADD COLUMN choice_ordinal INTEGER;

-- ---------------------------------------------------------------------------
-- 2. The fill, one statement per column or copy, each over the rows without
-- a value alone.
-- ---------------------------------------------------------------------------

-- The time of an instance's first act: its start, or the import of the copy.
UPDATE dispatch.instance i
   SET created_at = first.at
  FROM (SELECT DISTINCT ON (a.tenant_id, a.scope_id, a.instance_id)
               a.tenant_id, a.scope_id, a.instance_id, a.at
          FROM dispatch.act a
         ORDER BY a.tenant_id, a.scope_id, a.instance_id, a.sequence) first
 WHERE i.created_at IS NULL
   AND first.tenant_id = i.tenant_id AND first.scope_id = i.scope_id
   AND first.instance_id = i.id;

-- The time of a task's first act.
UPDATE dispatch.task t
   SET created_at = first.at
  FROM (SELECT DISTINCT ON (a.tenant_id, a.scope_id, a.task_id)
               a.tenant_id, a.scope_id, a.task_id, a.at
          FROM dispatch.act a
         WHERE a.task_id IS NOT NULL
         ORDER BY a.tenant_id, a.scope_id, a.task_id, a.sequence) first
 WHERE t.created_at IS NULL
   AND first.tenant_id = t.tenant_id AND first.scope_id = t.scope_id
   AND first.task_id = t.id;

-- A draft without an act: the time of the last change of its draft.
UPDATE dispatch.task t
   SET created_at = d.changed_at
  FROM dispatch.draft d
 WHERE t.created_at IS NULL
   AND d.tenant_id = t.tenant_id AND d.scope_id = t.scope_id AND d.task_id = t.id;

-- A task's copies of the selector and the number of its instance.
UPDATE dispatch.task t
   SET selector_id = i.selector_id, instance_number = i.number
  FROM dispatch.instance i
 WHERE (t.selector_id IS NULL OR t.instance_number IS NULL)
   AND i.tenant_id = t.tenant_id AND i.scope_id = t.scope_id AND i.id = t.instance_id;

-- A value in force's copies of the selector and the number of its instance.
UPDATE dispatch.instance_field_value v
   SET selector_id = i.selector_id, instance_number = i.number
  FROM dispatch.instance i
 WHERE (v.selector_id IS NULL OR v.instance_number IS NULL)
   AND i.tenant_id = v.tenant_id AND i.scope_id = v.scope_id AND i.id = v.instance_id;

-- A value in force's copy of the name of its control field.
UPDATE dispatch.instance_field_value v
   SET field_name = f.name
  FROM dispatch.control_field f
 WHERE v.field_name IS NULL
   AND f.tenant_id = v.tenant_id AND f.scope_id = v.scope_id AND f.id = v.control_field_id;

-- A choice in force's copy of the place of its value in its enumeration.
UPDATE dispatch.instance_field_value v
   SET choice_ordinal = ev.ordinal
  FROM dispatch.enumeration_value ev
 WHERE v.choice_ordinal IS NULL AND v.choice_value_id IS NOT NULL
   AND ev.tenant_id = v.tenant_id AND ev.scope_id = v.scope_id AND ev.id = v.choice_value_id;

-- ---------------------------------------------------------------------------
-- 3. The defaults, for an insert that names no time of creation.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.instance
    ALTER COLUMN created_at SET DEFAULT now();

ALTER TABLE dispatch.task
    ALTER COLUMN created_at SET DEFAULT now();

-- ---------------------------------------------------------------------------
-- 4. The indexes a listing walks, each ending on the address.
-- ---------------------------------------------------------------------------
CREATE INDEX idx_instance_listing_created
    ON dispatch.instance (tenant_id, scope_id, selector_id, created_at, number);

CREATE INDEX idx_task_listing_created
    ON dispatch.task (tenant_id, scope_id, selector_id, created_at, instance_number, sub);

CREATE INDEX idx_task_listing_address
    ON dispatch.task (tenant_id, scope_id, selector_id, instance_number, sub);

CREATE INDEX idx_instance_field_value_listing_number
    ON dispatch.instance_field_value (tenant_id, scope_id, selector_id, field_name,
                                      number_value, instance_number);

CREATE INDEX idx_instance_field_value_listing_date
    ON dispatch.instance_field_value (tenant_id, scope_id, selector_id, field_name,
                                      date_value, instance_number);

CREATE INDEX idx_instance_field_value_listing_choice
    ON dispatch.instance_field_value (tenant_id, scope_id, selector_id, field_name,
                                      choice_ordinal, instance_number);

CREATE INDEX idx_instance_field_value_listing_boolean
    ON dispatch.instance_field_value (tenant_id, scope_id, selector_id, field_name,
                                      boolean_value, instance_number);

-- ---------------------------------------------------------------------------
-- 5. The one column a later act changes.
-- ---------------------------------------------------------------------------
GRANT UPDATE (choice_ordinal) ON dispatch.instance_field_value TO kumbuka_dispatch;
