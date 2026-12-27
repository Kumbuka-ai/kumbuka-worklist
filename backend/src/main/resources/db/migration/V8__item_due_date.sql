-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V8 of the store line: the due date of an item.
--
-- An item may carry the calendar day it is due: a day without a time,
-- optional, written with create and update in every phase but closed, and
-- never derived by the service. A listing of items narrows by it with
-- due_from, due_until and overdue. The service computes no deadline from it
-- and triggers nothing on that day.
--
-- ADDITIVE ONLY: one nullable column without a default. No drop, no rename,
-- no check, no index, no trigger, and nothing of V1 to V7 changed. N-1
-- compatible as held by the author: the image before this one names the
-- column in no statement, so it inserts and updates the rows it wrote before,
-- and an item it inserts carries no due date.
--
-- 1. item.due_date, of the type date, nullable and without a default: every
--    item the store holds comes out of the ALTER without one, as the service
--    writes an item whose create names none.
--
-- 2. No grant: kumbuka_worklist holds SELECT, INSERT, UPDATE and DELETE on
--    the whole table item (V4), which name no column and so cover the new one.
-- ===========================================================================

ALTER TABLE worklist.item
    ADD COLUMN due_date DATE;

COMMENT ON COLUMN worklist.item.due_date IS
    'The calendar day the item is due, as its create or an update named it; never derived.';
