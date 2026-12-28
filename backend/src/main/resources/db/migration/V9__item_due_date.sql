-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V9 of the store line: the due date of an item.
--
-- One calendar day, without time and without zone, or none. The caller
-- writes it with create and update; the service derives none. The column is
-- nullable and has no default, so every row written before V9 carries none,
-- and the image before V9, which names the columns it writes, inserts and
-- updates as before. V9 drops, renames and narrows nothing; the grants of
-- V4 on worklist.item cover the column.
--
-- The index serves a listing of the items of a scope by a range of due
-- dates: the rows without a date stand in no range and are left out of it.
-- ===========================================================================

ALTER TABLE worklist.item ADD COLUMN due_date DATE;

CREATE INDEX idx_item_due_date ON worklist.item (tenant_id, scope_id, due_date)
    WHERE due_date IS NOT NULL;
