-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- cutover-rename.sql
--
-- The rename of the cut-over: the schema worklist of the previous line (the
-- migration line V1 to V35 of 0.16.0) becomes worklist_legacy, and a schema
-- of its own, worklist_cutover, gets two tables:
--
--   worklist_cutover.cutover         one row; renamed_at is the time of the
--                                    rename, set by this script and never
--                                    changed; opened_at is empty until the
--                                    new store opens, is set once, and the
--                                    copy refuses once it is set.
--   worklist_cutover.cutover_tenant  the distinct tenant identifiers of the
--                                    stock, and nothing else.
--
-- worklist_legacy is changed in nothing but its name: owner, privileges and
-- content stay as they were.
--
-- Not a migration. No service runs it and no image contains it (the tests of
-- the build run it against databases of their own); it is run with psql
-- after the service is stopped and the backup is taken, and before the new
-- image starts and builds its line in an empty schema worklist. Its way back
-- is cutover-rename-reverse.sql. The copy of the stock into that schema,
-- tenant by tenant in the order of cutover_tenant, is cutover-copy.sql. Run it as the administrative role of the
-- installation, the role the backup runs as (in the tests the superuser of
-- the database container):
--
--     psql -v ON_ERROR_STOP=1 -U <administrative role> -d <database> -f cutover-rename.sql
--
-- One transaction. It refuses, names the reason and writes nothing when:
--
--   - a schema worklist_legacy exists already;
--   - a schema worklist_cutover exists already;
--   - there is no schema worklist;
--   - the role running it is neither a superuser nor carries BYPASSRLS: every
--     table of the stock forces row level security, and under any other role
--     the read of the tenants would answer no row instead of failing;
--   - the owner of the schema worklist, the migrator the grants below go to,
--     is a superuser, carries BYPASSRLS, or is the runtime role
--     kumbuka_worklist;
--   - worklist.flyway_schema_history is missing, records a failed migration,
--     or its latest version is not 35;
--   - after its grants, a privilege on worklist_cutover or on an object in it
--     is held by a role other than the role running it and the migrator
--     (a default privilege of the role running it towards a further role;
--     the refusal comes at the end, and the transaction takes back what the
--     script wrote before).
--
-- WHO MAY DO WHAT. The schema worklist_cutover, both tables, the trigger
-- function and so the trigger belong to the role running this script, not
-- to the migrator. The migrator is the owner of the schema worklist: Flyway
-- creates the schema as the role it migrates under; it stays the owner of
-- worklist_legacy, and since nothing of the cut-over lies there, that gives
-- it no hold on the two tables. The script first revokes every privilege on
-- the schema, both tables and the function from PUBLIC, from the runtime
-- role kumbuka_worklist and from the migrator, so that no default privilege
-- of the role running it survives, and then grants exactly: USAGE on the
-- schema, SELECT on both tables and UPDATE of the column opened_at of
-- cutover to the migrator, without grant option. The runtime role and PUBLIC
-- get nothing, not even USAGE on the schema. Neither table carries
-- tenant_id, scope_id or row level security: they belong to no tenant.
--
-- THE OPENING IS ONCE. The trigger cutover_opens_once (BEFORE UPDATE on
-- cutover, its function in worklist_cutover, not SECURITY DEFINER) admits
-- exactly one change: opened_at from NULL to a point in time. It refuses
-- every update of a row whose opened_at is set, whatever it writes (NULL,
-- another point in time, or the same again), and every update that leaves
-- opened_at NULL. An update from NULL to NULL is refused as well: it changes
-- nothing, so it is no opening, and a runbook step that writes NULL is a
-- mistake to be heard, not a step to pass in silence. It refuses, first,
-- every update that changes renamed_at, whoever writes it: the copy counts
-- the idempotency keys of the last 24 hours before the rename from it (D9,
-- D16), and a moved time would move that count. The migrator holds no
-- privilege on renamed_at in the first place (see WHO MAY DO WHAT). The
-- migrator can
-- neither drop nor replace trigger or function: it owns neither the table,
-- nor the function, nor the schema, and has no CREATE on the schema. That
-- the opening is once is a promise towards the migrator and the runtime
-- role. The trigger binds the role running this script too, but that role,
-- as the owner, stands outside the promise: it could drop or disable the
-- trigger, or empty the table and fill it again.
--
-- WHERE cutover_tenant READS FROM. From the catalogue of the renamed schema:
-- every base table that has a column tenant_id, which at V35 is every table
-- of the line but the history of Flyway. The union of their tenant_id is
-- every tenant that holds anything at all, whichever table holds it; a list
-- of tables written out here would have to be kept equal to the line by
-- hand, and a tenant whose rows lie only in a table the list forgot would be
-- left behind without a sound. The line is pinned to V35 by the refusal
-- above, so the catalogue read here is the catalogue of V35. Only the
-- identifiers are read; no title, text or value of the stock is.
--
-- The rename carries everything of the schema along: rows, privileges,
-- policies, sequences, functions and triggers. The trigger function
-- number_space_fills_view_and_selector names worklist.selector in its body;
-- after the rename that is the table of the new line. No step of the
-- cut-over writes to a table of worklist_legacy after the rename; that is an
-- order of the runbook, not a lock: the migrator still owns the tables of
-- the stock, and the grants of the runtime role move with the schema.
--
-- THE SEARCH PATH. Directly after BEGIN the script sets
-- SET LOCAL search_path = pg_catalog, pg_temp, for its own transaction alone,
-- and names every object outside pg_catalog with its schema: the migrator
-- holds CREATE on the database and could create a schema in the default path
-- of the role running the script, with a more specific overload of a
-- function such as format, whose output that role runs as REVOKE and GRANT.
--
-- Its messages carry reasons and numbers, never a value of the stock. The
-- last one, a notice, names when the script ended (clock_timestamp()), the
-- role it ran as (session_user) and the number of tenants recorded.
-- ===========================================================================

BEGIN;

SET LOCAL search_path = pg_catalog, pg_temp;

DO $rename$
DECLARE
    runner_privileged  BOOLEAN;
    owner_name         TEXT;
    owner_privileged   BOOLEAN;
    failed             BIGINT;
    latest             TEXT;
BEGIN
    IF to_regnamespace('worklist_legacy') IS NOT NULL THEN
        RAISE EXCEPTION 'cutover rename refused: the schema worklist_legacy exists already';
    END IF;

    IF to_regnamespace('worklist_cutover') IS NOT NULL THEN
        RAISE EXCEPTION 'cutover rename refused: the schema worklist_cutover exists already';
    END IF;

    IF to_regnamespace('worklist') IS NULL THEN
        RAISE EXCEPTION 'cutover rename refused: there is no schema worklist';
    END IF;

    SELECT r.rolsuper OR r.rolbypassrls INTO runner_privileged
      FROM pg_catalog.pg_roles r
     WHERE r.rolname = current_user;

    IF NOT runner_privileged THEN
        RAISE EXCEPTION 'cutover rename refused: the role running it is neither a superuser '
            'nor carries BYPASSRLS, so row level security would hide the stock from it';
    END IF;

    SELECT r.rolname, r.rolsuper OR r.rolbypassrls INTO owner_name, owner_privileged
      FROM pg_catalog.pg_namespace n
      JOIN pg_catalog.pg_roles r ON r.oid = n.nspowner
     WHERE n.nspname = 'worklist';

    IF owner_privileged THEN
        RAISE EXCEPTION 'cutover rename refused: the owner of the schema worklist is a '
            'superuser or carries BYPASSRLS, and no migrator may';
    END IF;

    IF owner_name = 'kumbuka_worklist' THEN
        RAISE EXCEPTION 'cutover rename refused: the owner of the schema worklist is the '
            'runtime role, which gets nothing';
    END IF;

    IF to_regclass('worklist.flyway_schema_history') IS NULL THEN
        RAISE EXCEPTION 'cutover rename refused: the schema worklist has no '
            'flyway_schema_history';
    END IF;

    SELECT count(*) INTO failed
      FROM worklist.flyway_schema_history h
     WHERE NOT h.success;

    IF failed > 0 THEN
        RAISE EXCEPTION 'cutover rename refused: the history of the schema worklist records '
            '% failed migrations', failed;
    END IF;

    SELECT h.version INTO latest
      FROM worklist.flyway_schema_history h
     WHERE h.version IS NOT NULL
     ORDER BY h.installed_rank DESC
     LIMIT 1;

    IF latest IS DISTINCT FROM '35' THEN
        RAISE EXCEPTION 'cutover rename refused: the schema worklist stands at version %, '
            'expected 35', coalesce(latest, 'none');
    END IF;

    -- The migrator is named once, before the rename, and kept for the grants
    -- below in a setting of this transaction alone.
    PERFORM set_config('kumbuka.cutover_migrator', owner_name, true);
END
$rename$;

ALTER SCHEMA worklist RENAME TO worklist_legacy;

-- Created by the role running the script, which so owns it.
CREATE SCHEMA worklist_cutover;

CREATE TABLE worklist_cutover.cutover (
    singleton   BOOLEAN      NOT NULL DEFAULT true,
    renamed_at  TIMESTAMPTZ  NOT NULL,
    opened_at   TIMESTAMPTZ,

    CONSTRAINT pk_cutover PRIMARY KEY (singleton),
    CONSTRAINT ck_cutover_singleton CHECK (singleton)
);

COMMENT ON TABLE worklist_cutover.cutover IS
    'The mark of the cut-over, one row: renamed_at is the time of the rename and never changes; '
    'opened_at is set once, when the new store opens, and the copy of the stock refuses from '
    'then on.';

-- renamed_at is the time of this transaction, the time of the rename.
INSERT INTO worklist_cutover.cutover (renamed_at, opened_at) VALUES (now(), NULL);

CREATE TABLE worklist_cutover.cutover_tenant (
    tenant_id  UUID  NOT NULL,

    CONSTRAINT pk_cutover_tenant PRIMARY KEY (tenant_id)
);

COMMENT ON TABLE worklist_cutover.cutover_tenant IS
    'The distinct tenant identifiers of the stock, read once by the rename of the cut-over.';

CREATE FUNCTION worklist_cutover.cutover_opens_once() RETURNS trigger
    LANGUAGE plpgsql
AS $opens_once$
BEGIN
    IF NEW.renamed_at IS DISTINCT FROM OLD.renamed_at THEN
        RAISE EXCEPTION 'cutover refused: renamed_at is the time of the rename and is never '
            'changed';
    END IF;
    IF OLD.opened_at IS NOT NULL THEN
        RAISE EXCEPTION 'cutover refused: opened_at is set already and is set once';
    END IF;
    IF NEW.opened_at IS NULL THEN
        RAISE EXCEPTION 'cutover refused: opened_at is set to a point in time, never to NULL';
    END IF;
    RETURN NEW;
END
$opens_once$;

CREATE TRIGGER cutover_opens_once
    BEFORE UPDATE ON worklist_cutover.cutover
    FOR EACH ROW EXECUTE FUNCTION worklist_cutover.cutover_opens_once();

DO $tenants$
DECLARE
    stock_table  TEXT;
BEGIN
    FOR stock_table IN
        SELECT c.relname
          FROM pg_catalog.pg_class c
          JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
          JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid
         WHERE n.nspname = 'worklist_legacy'
           AND c.relkind IN ('r', 'p')
           AND a.attname = 'tenant_id'
           AND NOT a.attisdropped
         ORDER BY c.relname
    LOOP
        EXECUTE format('INSERT INTO worklist_cutover.cutover_tenant (tenant_id) '
            'SELECT DISTINCT s.tenant_id FROM worklist_legacy.%I s '
            'WHERE s.tenant_id IS NOT NULL ON CONFLICT (tenant_id) DO NOTHING', stock_table);
    END LOOP;
END
$tenants$;

-- First take everything away: from PUBLIC, from the runtime role and from
-- the migrator, so that no default privilege of the role running the script
-- is left on what it just created.
DO $revoke$
BEGIN
    EXECUTE format('REVOKE ALL ON SCHEMA worklist_cutover FROM PUBLIC, kumbuka_worklist, %I',
        current_setting('kumbuka.cutover_migrator'));
    EXECUTE format('REVOKE ALL ON worklist_cutover.cutover, worklist_cutover.cutover_tenant '
        'FROM PUBLIC, kumbuka_worklist, %I', current_setting('kumbuka.cutover_migrator'));
    EXECUTE format('REVOKE ALL ON FUNCTION worklist_cutover.cutover_opens_once() '
        'FROM PUBLIC, kumbuka_worklist, %I', current_setting('kumbuka.cutover_migrator'));
END
$revoke$;

-- Then grant exactly what the migrator needs, without grant option.
DO $grants$
BEGIN
    EXECUTE format('GRANT USAGE ON SCHEMA worklist_cutover TO %I',
        current_setting('kumbuka.cutover_migrator'));
    EXECUTE format('GRANT SELECT ON worklist_cutover.cutover, worklist_cutover.cutover_tenant '
        'TO %I', current_setting('kumbuka.cutover_migrator'));
    EXECUTE format('GRANT UPDATE (opened_at) ON worklist_cutover.cutover TO %I',
        current_setting('kumbuka.cutover_migrator'));
END
$grants$;

DO $done$
DECLARE
    migrator  OID := to_regrole(quote_ident(current_setting('kumbuka.cutover_migrator')));
    stray     BIGINT;
    tenants   BIGINT;
BEGIN
    -- What the revokes above did not reach: a default privilege towards a
    -- role other than PUBLIC, the runtime role and the migrator.
    SELECT count(*) INTO stray
      FROM (SELECT g.grantee, n.nspowner AS owner
              FROM pg_catalog.pg_namespace n, aclexplode(n.nspacl) g
             WHERE n.nspname = 'worklist_cutover'
            UNION ALL
            SELECT g.grantee, c.relowner
              FROM pg_catalog.pg_class c, aclexplode(c.relacl) g
             WHERE c.relnamespace = 'worklist_cutover'::regnamespace
            UNION ALL
            SELECT g.grantee, c.relowner
              FROM pg_catalog.pg_attribute a
              JOIN pg_catalog.pg_class c ON c.oid = a.attrelid,
                   aclexplode(a.attacl) g
             WHERE c.relnamespace = 'worklist_cutover'::regnamespace
            UNION ALL
            SELECT g.grantee, p.proowner
              FROM pg_catalog.pg_proc p, aclexplode(p.proacl) g
             WHERE p.pronamespace = 'worklist_cutover'::regnamespace) held
     WHERE held.grantee <> held.owner
       AND held.grantee <> migrator;

    IF stray > 0 THEN
        RAISE EXCEPTION 'cutover rename refused: % privileges on worklist_cutover would go to '
            'a role other than the migrator, by a default privilege of the role running it; '
            'remove it first', stray;
    END IF;

    SELECT count(*) INTO tenants FROM worklist_cutover.cutover_tenant;
    RAISE NOTICE 'cutover rename: done at %, by %, % tenants recorded in '
        'worklist_cutover.cutover_tenant', clock_timestamp(), session_user, tenants;
END
$done$;

COMMIT;
