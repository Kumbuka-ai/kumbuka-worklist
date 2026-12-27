-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- cutover-rename.sql
--
-- The rename of the cut-over: the schema worklist of the previous line (the
-- migration line V1 to V35 of 0.16.0) becomes worklist_legacy, and gets two
-- tables beside the stock:
--
--   worklist_legacy.cutover         one row; opened_at is empty until the new
--                                   store opens, and the copy refuses once it
--                                   is set.
--   worklist_legacy.cutover_tenant  the distinct tenant identifiers of the
--                                   stock, and nothing else.
--
-- Not a migration. No service runs it and no image contains it (the tests of
-- the build run it against databases of their own); it is run with psql
-- after the service is stopped and the backup is taken, and before the new
-- image starts and builds its line in an empty schema worklist. Its way back
-- is cutover-rename-reverse.sql. Run it as the administrative role of the
-- installation, the role the backup runs as (in the tests the superuser of
-- the database container):
--
--     psql -v ON_ERROR_STOP=1 -U <administrative role> -d <database> -f cutover-rename.sql
--
-- One transaction. It refuses, names the reason and writes nothing when:
--
--   - a schema worklist_legacy exists already;
--   - there is no schema worklist;
--   - the role running it is neither a superuser nor carries BYPASSRLS: every
--     table of the stock forces row level security, and under any other role
--     the read of the tenants would answer no row instead of failing;
--   - the owner of the schema worklist, the migrator the grants below go to,
--     is a superuser, carries BYPASSRLS, or is the runtime role
--     kumbuka_worklist;
--   - worklist.flyway_schema_history is missing, records a failed migration,
--     or its latest version is not 35.
--
-- WHO MAY DO WHAT. Both tables belong to the role running this script, not to
-- the migrator. The migrator is the owner of the schema worklist: Flyway
-- creates the schema as the role it migrates under. It gets SELECT on both
-- tables and UPDATE of the column opened_at of cutover, and nothing else. The
-- runtime role kumbuka_worklist and PUBLIC get nothing. Neither table carries
-- tenant_id, scope_id or row level security: they belong to no tenant, lie
-- outside the line in the renamed schema, and go with it.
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
-- cut-over writes to a table of worklist_legacy after the rename except
-- opened_at of cutover; that is an order of the runbook, not a lock: the
-- migrator still owns the tables of the stock, and the grants of the runtime
-- role move with the schema.
--
-- Its messages carry reasons and numbers, never a value of the stock.
-- ===========================================================================

BEGIN;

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

CREATE TABLE worklist_legacy.cutover (
    singleton  BOOLEAN      NOT NULL DEFAULT true,
    opened_at  TIMESTAMPTZ,

    CONSTRAINT pk_cutover PRIMARY KEY (singleton),
    CONSTRAINT ck_cutover_singleton CHECK (singleton)
);

COMMENT ON TABLE worklist_legacy.cutover IS
    'The mark of the cut-over, one row: opened_at is set when the new store opens, and the '
    'copy of the stock refuses from then on.';

INSERT INTO worklist_legacy.cutover (opened_at) VALUES (NULL);

CREATE TABLE worklist_legacy.cutover_tenant (
    tenant_id  UUID  NOT NULL,

    CONSTRAINT pk_cutover_tenant PRIMARY KEY (tenant_id)
);

COMMENT ON TABLE worklist_legacy.cutover_tenant IS
    'The distinct tenant identifiers of the stock, read once by the rename of the cut-over.';

DO $tenants$
DECLARE
    stock_table  TEXT;
    tenants      BIGINT;
BEGIN
    FOR stock_table IN
        SELECT c.relname
          FROM pg_catalog.pg_class c
          JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
          JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid
         WHERE n.nspname = 'worklist_legacy'
           AND c.relkind IN ('r', 'p')
           AND c.relname NOT IN ('cutover', 'cutover_tenant')
           AND a.attname = 'tenant_id'
           AND NOT a.attisdropped
         ORDER BY c.relname
    LOOP
        EXECUTE format('INSERT INTO worklist_legacy.cutover_tenant (tenant_id) '
            'SELECT DISTINCT s.tenant_id FROM worklist_legacy.%I s '
            'WHERE s.tenant_id IS NOT NULL ON CONFLICT (tenant_id) DO NOTHING', stock_table);
    END LOOP;

    SELECT count(*) INTO tenants FROM worklist_legacy.cutover_tenant;
    RAISE NOTICE 'cutover rename: % tenants recorded in worklist_legacy.cutover_tenant', tenants;
END
$tenants$;

REVOKE ALL ON worklist_legacy.cutover, worklist_legacy.cutover_tenant FROM PUBLIC;

DO $grants$
BEGIN
    EXECUTE format('GRANT SELECT ON worklist_legacy.cutover, worklist_legacy.cutover_tenant '
        'TO %I', current_setting('kumbuka.cutover_migrator'));
    EXECUTE format('GRANT UPDATE (opened_at) ON worklist_legacy.cutover TO %I',
        current_setting('kumbuka.cutover_migrator'));
END
$grants$;

COMMIT;
