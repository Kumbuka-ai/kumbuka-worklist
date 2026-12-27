-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- cutover-rename-reverse.sql
--
-- The way back of cutover-rename.sql: it drops worklist_legacy.cutover and
-- worklist_legacy.cutover_tenant and renames worklist_legacy back to
-- worklist. Afterwards the previous line stands with its stock, privileges,
-- policies, sequences, functions and triggers as it stood before the rename,
-- and the image of 0.16.0 runs against it again.
--
-- Not a migration. It is run with psql as the administrative role of the
-- installation, the role that ran the rename, after the schema worklist of
-- the new line is dropped; dropping the new schemas is a step of the
-- runbook, not of this script:
--
--     psql -v ON_ERROR_STOP=1 -U <administrative role> -d <database> -f cutover-rename-reverse.sql
--
-- One transaction. It refuses, names the reason and writes nothing when:
--
--   - there is no schema worklist_legacy;
--   - a schema worklist exists (the new line is still there);
--   - worklist_legacy has no table cutover, or not exactly one row in it;
--   - cutover.opened_at is set: once the new store is open, what it took is
--     not in worklist_legacy, so the way back is lossless only until the
--     opening and this script does not take it afterwards.
--
-- Its messages carry reasons and numbers, never a value of the stock.
-- ===========================================================================

BEGIN;

DO $way_back$
DECLARE
    marks   BIGINT;
    opened  BIGINT;
BEGIN
    IF to_regnamespace('worklist_legacy') IS NULL THEN
        RAISE EXCEPTION 'cutover way back refused: there is no schema worklist_legacy';
    END IF;

    IF to_regnamespace('worklist') IS NOT NULL THEN
        RAISE EXCEPTION 'cutover way back refused: a schema worklist exists; drop the new '
            'line first';
    END IF;

    IF to_regclass('worklist_legacy.cutover') IS NULL THEN
        RAISE EXCEPTION 'cutover way back refused: worklist_legacy has no table cutover';
    END IF;

    -- Held to the end of the transaction, so the opening cannot slip in
    -- between the check below and the drop.
    LOCK TABLE worklist_legacy.cutover IN ACCESS EXCLUSIVE MODE;

    SELECT count(*), count(c.opened_at) INTO marks, opened FROM worklist_legacy.cutover c;

    IF marks <> 1 THEN
        RAISE EXCEPTION 'cutover way back refused: worklist_legacy.cutover holds % rows, '
            'expected exactly one', marks;
    END IF;

    IF opened > 0 THEN
        RAISE EXCEPTION 'cutover way back refused: the new store is opened; the way back is '
            'lossless only until the opening';
    END IF;
END
$way_back$;

DROP TABLE worklist_legacy.cutover;

DROP TABLE worklist_legacy.cutover_tenant;

ALTER SCHEMA worklist_legacy RENAME TO worklist;

COMMIT;
