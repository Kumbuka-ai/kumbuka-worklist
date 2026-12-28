-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- cutover-rename-reverse.sql
--
-- The way back of cutover-rename.sql: it drops the trigger cutover_opens_once,
-- the tables worklist_cutover.cutover and worklist_cutover.cutover_tenant, the
-- function worklist_cutover.cutover_opens_once and the schema
-- worklist_cutover, each by name and none with CASCADE, and renames
-- worklist_legacy back to worklist. Afterwards the previous line stands with
-- its stock, privileges, policies, sequences, functions and triggers as it
-- stood before the rename, and the image of 0.16.0 runs against it again.
--
-- Not a migration. It is run with psql as the administrative role of the
-- installation, the role that ran the rename, after the schema worklist of
-- the new line is dropped; dropping the new schemas is a step of the
-- runbook, not of this script. The copy (cutover-copy.sql) writes the schema
-- worklist alone and leaves worklist_legacy and worklist_cutover as it found
-- them, so the way back is the same after a copy:
--
--     psql -v ON_ERROR_STOP=1 -U <administrative role> -d <database> -f cutover-rename-reverse.sql
--
-- One transaction. It refuses, names the reason and writes nothing when:
--
--   - there is no schema worklist_legacy;
--   - a schema worklist exists (the new line is still there);
--   - there is no schema worklist_cutover, or it belongs to another role
--     than the one running this script;
--   - worklist_cutover has no table cutover, or it belongs to another role;
--   - the trigger cutover_opens_once on cutover is missing, or the function
--     it calls is not worklist_cutover.cutover_opens_once of the role running
--     this script (a trigger has no owner of its own: it is the table's, and
--     what it runs is its function's);
--   - the trigger is not enabled (pg_trigger.tgenabled is not 'O': it is
--     disabled, or fires in replica sessions alone or in every session);
--   - worklist_cutover has no table cutover_tenant, or it belongs to another
--     role;
--   - cutover does not hold exactly one row;
--   - cutover.opened_at is set: once the new store is open, what it took is
--     not in worklist_legacy, so the way back is lossless only until the
--     opening and this script does not take it afterwards.
--
-- The owners are checked because the mark is trusted only while the role
-- running the script holds what keeps it: a schema, table or function of
-- another role could have been replaced by that role, and an empty opened_at
-- would then prove nothing. So is the trigger: one that does not fire keeps
-- nothing once. All of this is checked before the lock and before anything
-- is dropped. It guards against the migrator and the runtime role; the role
-- running the script owns all of it and stands outside that guard.
--
-- THE SEARCH PATH. Directly after BEGIN the script sets
-- SET LOCAL search_path = pg_catalog, pg_temp, for its own transaction alone,
-- and names every object outside pg_catalog with its schema: the migrator
-- holds CREATE on the database and could create a schema in the default path
-- of the role running the script, with a more specific overload such as an
-- aggregate count that reports an opening as none.
--
-- Its messages carry reasons and numbers, never a value of the stock. The
-- last one, a notice, names when the script ended (clock_timestamp()) and the
-- role it ran as (session_user).
-- ===========================================================================

BEGIN;

SET LOCAL search_path = pg_catalog, pg_temp;

DO $way_back$
DECLARE
    trigger_function  OID;
    trigger_enabled   "char";
    marks             BIGINT;
    opened            BIGINT;
BEGIN
    IF to_regnamespace('worklist_legacy') IS NULL THEN
        RAISE EXCEPTION 'cutover way back refused: there is no schema worklist_legacy';
    END IF;

    IF to_regnamespace('worklist') IS NOT NULL THEN
        RAISE EXCEPTION 'cutover way back refused: a schema worklist exists; drop the new '
            'line first';
    END IF;

    IF to_regnamespace('worklist_cutover') IS NULL THEN
        RAISE EXCEPTION 'cutover way back refused: there is no schema worklist_cutover';
    END IF;

    IF (SELECT n.nspowner FROM pg_catalog.pg_namespace n
         WHERE n.nspname = 'worklist_cutover') <> current_user::regrole THEN
        RAISE EXCEPTION 'cutover way back refused: the schema worklist_cutover does not belong '
            'to the role running it';
    END IF;

    IF to_regclass('worklist_cutover.cutover') IS NULL THEN
        RAISE EXCEPTION 'cutover way back refused: worklist_cutover has no table cutover';
    END IF;

    IF (SELECT c.relowner FROM pg_catalog.pg_class c
         WHERE c.oid = 'worklist_cutover.cutover'::regclass) <> current_user::regrole THEN
        RAISE EXCEPTION 'cutover way back refused: the table worklist_cutover.cutover does not '
            'belong to the role running it';
    END IF;

    SELECT t.tgfoid, t.tgenabled INTO trigger_function, trigger_enabled
      FROM pg_catalog.pg_trigger t
     WHERE t.tgrelid = 'worklist_cutover.cutover'::regclass
       AND t.tgname = 'cutover_opens_once';

    IF trigger_function IS NULL THEN
        RAISE EXCEPTION 'cutover way back refused: the trigger cutover_opens_once on '
            'worklist_cutover.cutover is missing';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_proc p
                    WHERE p.oid = trigger_function
                      AND p.pronamespace = 'worklist_cutover'::regnamespace
                      AND p.proname = 'cutover_opens_once'
                      AND p.proowner = current_user::regrole) THEN
        RAISE EXCEPTION 'cutover way back refused: the function of the trigger '
            'cutover_opens_once is not worklist_cutover.cutover_opens_once of the role '
            'running it';
    END IF;

    IF trigger_enabled <> 'O' THEN
        RAISE EXCEPTION 'cutover way back refused: the trigger cutover_opens_once on '
            'worklist_cutover.cutover is not enabled';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_class c
                    WHERE c.relnamespace = 'worklist_cutover'::regnamespace
                      AND c.relname = 'cutover_tenant'
                      AND c.relkind = 'r'
                      AND c.relowner = current_user::regrole) THEN
        RAISE EXCEPTION 'cutover way back refused: the table worklist_cutover.cutover_tenant is '
            'missing or does not belong to the role running it';
    END IF;

    -- Held to the end of the transaction, so the opening cannot slip in
    -- between the check below and the drop.
    LOCK TABLE worklist_cutover.cutover IN ACCESS EXCLUSIVE MODE;

    SELECT count(*), count(c.opened_at) INTO marks, opened FROM worklist_cutover.cutover c;

    IF marks <> 1 THEN
        RAISE EXCEPTION 'cutover way back refused: worklist_cutover.cutover holds % rows, '
            'expected exactly one', marks;
    END IF;

    IF opened > 0 THEN
        RAISE EXCEPTION 'cutover way back refused: the new store is opened; the way back is '
            'lossless only until the opening';
    END IF;
END
$way_back$;

DROP TRIGGER cutover_opens_once ON worklist_cutover.cutover;

DROP TABLE worklist_cutover.cutover;

DROP TABLE worklist_cutover.cutover_tenant;

DROP FUNCTION worklist_cutover.cutover_opens_once();

DROP SCHEMA worklist_cutover;

ALTER SCHEMA worklist_legacy RENAME TO worklist;

DO $done$
BEGIN
    RAISE NOTICE 'cutover way back: done at %, by %', clock_timestamp(), session_user;
END
$done$;

COMMIT;
