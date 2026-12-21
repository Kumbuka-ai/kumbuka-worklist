-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V1 of the store line: the schema, the two roles and the trigger functions.
--
-- THE LINE
--
-- This line starts on an empty schema and replaces the line V1 to V37 of
-- wave B in place; nothing bridges the two (no copy of a row, no rename, no
-- column kept for the image before). It carries every table, column, check,
-- key, index, policy and grant of that line with its end state, not with its
-- history, except the attribute declarations (`attribute_definition`,
-- `attribute_option`) and the column `item.attributes`, and adds the tables
-- of the control fields of an item after the store line of the dispatch
-- service (V5). From the first deployment of this line on, its migrations
-- are additive and N-1 compatible.
--
-- THE RULES EVERY TABLE OF THE LINE KEEPS
--
-- tenant_id and scope_id on every row; ENABLE and FORCE ROW LEVEL SECURITY
-- with one policy <table>_tenant_isolation, which compares tenant_id against
-- the binding in USING and WITH CHECK alike; the privileges of the runtime
-- role written out per table, beside the table, and never TRUNCATE,
-- REFERENCES or TRIGGER. The migrator owns every relation, the runtime role
-- owns nothing, and PUBLIC holds nothing on the schema.
--
-- The predicate is
--
--     tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
--
-- and fails closed: a session that bound no tenant, or bound the empty text,
-- compares against NULL and sees no row. FORCE binds the migrator, which owns
-- the tables, so a migration carrying DML runs under the binding the
-- callback TenantMigrationCallback sets before each migration.
-- ===========================================================================

CREATE SCHEMA IF NOT EXISTS worklist;

-- Never reachable through PUBLIC. What the runtime role may do in the schema
-- is written out table by table in the migrations that create the tables.
REVOKE ALL ON SCHEMA worklist FROM PUBLIC;

-- ---------------------------------------------------------------------------
-- The migrator: row level security must bind it.
--
-- The migrator owns every relation of the schema, and FORCE ROW LEVEL
-- SECURITY binds an owner only where it is neither a superuser nor a role
-- carrying BYPASSRLS. A migrator carrying either would own tables whose
-- policies do not bind their owner, and its DML in a migration would cross
-- the tenant boundary without a sound. The chain verifies and refuses, and
-- never repairs: dropping the attribute would need the privilege it refuses.
-- ---------------------------------------------------------------------------
DO $do$
DECLARE
    is_super   boolean;
    is_bypass  boolean;
BEGIN
    SELECT rolsuper, rolbypassrls INTO is_super, is_bypass
      FROM pg_catalog.pg_roles
     WHERE rolname = current_user;

    IF is_super OR is_bypass THEN
        RAISE EXCEPTION
            'the migrating role % carries superuser=% bypassrls=%: either one exempts '
            'the owner of the schema worklist from its row-level-security policies, '
            'and this chain will not run under it. Migrate as a role created with '
            'CREATEROLE and without SUPERUSER and BYPASSRLS.',
            current_user, is_super::text, is_bypass::text;
    END IF;
END
$do$;

-- ---------------------------------------------------------------------------
-- The runtime role `kumbuka_worklist`: created here where it is absent, and
-- refused where it carries SUPERUSER or BYPASSRLS, either of which makes the
-- policies of this line inert for it.
--
-- The password is a placeholder, so that the service comes up against an
-- empty database without a manual step; a deployment rotates it from its own
-- secret store, outside this repository.
--
-- No statement of this line names the provider role: it reads no table of
-- this schema because no privilege exists that would let it.
-- ---------------------------------------------------------------------------
DO $do$
DECLARE
    is_super   boolean;
    is_bypass  boolean;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'kumbuka_worklist') THEN
        -- A CREATEROLE migrator cannot confer SUPERUSER or BYPASSRLS, so a
        -- role created here cannot carry either; the check below is for a
        -- role an operator created beforehand.
        CREATE ROLE kumbuka_worklist LOGIN PASSWORD 'change-me-kumbuka-worklist';
        RAISE NOTICE 'created role kumbuka_worklist with the placeholder password — rotate it';
    END IF;

    SELECT rolsuper, rolbypassrls INTO is_super, is_bypass
    FROM pg_catalog.pg_roles WHERE rolname = 'kumbuka_worklist';

    IF is_super OR is_bypass THEN
        RAISE EXCEPTION
            'kumbuka_worklist carries superuser=% bypassrls=% — either one makes the '
            'row-level-security policies of this line inert, and this migration will not '
            'create a schema whose isolation cannot hold. Recreate the role without them.',
            is_super::text, is_bypass::text;
    END IF;

    -- Raw SQL and psql sessions land in the service's own schema. Since
    -- PostgreSQL 16 a CREATEROLE role may only ALTER a role it holds ADMIN
    -- OPTION on, which it does for a role it created itself; for a role an
    -- operator created beforehand the refusal is named here.
    BEGIN
        EXECUTE 'ALTER ROLE kumbuka_worklist SET search_path = worklist';
    EXCEPTION WHEN insufficient_privilege THEN
        RAISE EXCEPTION
            'the migrating role % may not configure kumbuka_worklist. That happens when '
            'the service role was created by somebody else, so this migrator holds no '
            'ADMIN OPTION on it. Grant it (GRANT kumbuka_worklist TO %I WITH ADMIN '
            'OPTION) and re-run, or let this migration create the role itself.',
            current_user, current_user;
    END;
END
$do$;

-- A collective REVOKE can only remove, so the grants of the tables below are
-- the exact statement of what the role holds. `flyway_schema_history` lives in
-- the schema and is named in no grant: a runtime role that could rewrite it
-- could make the schema lie about its own version.
REVOKE ALL ON ALL TABLES IN SCHEMA worklist FROM kumbuka_worklist;
REVOKE ALL ON SCHEMA worklist FROM kumbuka_worklist;

GRANT USAGE ON SCHEMA worklist TO kumbuka_worklist;

-- ---------------------------------------------------------------------------
-- The address of a primary object never moves.
--
-- item, iteration, milestone and workstream are keyed by (tenant_id,
-- scope_id, number) wherever a row refers to them, so a change of the number
-- or the scope would re-point every such row at once and silently.
-- ---------------------------------------------------------------------------
CREATE FUNCTION worklist.primary_address_is_immutable() RETURNS trigger
    LANGUAGE plpgsql SECURITY INVOKER SET search_path = worklist, pg_temp AS $$
BEGIN
    IF NEW.number IS DISTINCT FROM OLD.number OR NEW.scope_id IS DISTINCT FROM OLD.scope_id THEN
        RAISE EXCEPTION
            'the address of this % row is immutable: number % in scope % may not become number % '
            'in scope %. Every row that refers to it holds that number as its key, so a '
            'change would re-point all of them at once and silently.',
            TG_TABLE_NAME, OLD.number, OLD.scope_id, NEW.number, NEW.scope_id;
    END IF;
    RETURN NEW;
END;
$$;

-- ---------------------------------------------------------------------------
-- The address of a selector never moves: every address issued under it
-- resolves through its row. The guard is on the address, not the row, so
-- that a selector can still be withdrawn.
-- ---------------------------------------------------------------------------
CREATE FUNCTION worklist.selector_address_is_immutable() RETURNS trigger AS $$
BEGIN
    IF NEW.token <> OLD.token OR NEW.scope_id <> OLD.scope_id
       OR NEW.tenant_id <> OLD.tenant_id THEN
        RAISE EXCEPTION
            'the address of a selector is immutable: % in scope % may not become % in '
            'scope %. Every address ever issued under this selector resolves through '
            'this row, so a rename breaks all of them at once and silently. Declare a '
            'new selector and withdraw this one.',
            OLD.token, OLD.scope_id, NEW.token, NEW.scope_id;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- ---------------------------------------------------------------------------
-- A number space is keyed by its view and by its selector; an insert naming
-- one of the two has the other filled from the selector of the same scope.
-- SECURITY INVOKER, so it resolves the selector under the writer's own tenant
-- binding, with the search path pinned. Where neither resolves, it leaves the
-- column empty and NOT NULL refuses the row: it fills and never invents.
-- ---------------------------------------------------------------------------
CREATE FUNCTION worklist.number_space_fills_view_and_selector() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = worklist, pg_temp
AS $$
BEGIN
    IF NEW.view IS NULL AND NEW.selector_pk IS NOT NULL THEN
        SELECT s.token INTO NEW.view
          FROM worklist.selector s
         WHERE s.tenant_id = NEW.tenant_id AND s.pk = NEW.selector_pk;
    ELSIF NEW.selector_pk IS NULL AND NEW.view IS NOT NULL THEN
        SELECT s.pk INTO NEW.selector_pk
          FROM worklist.selector s
         WHERE s.tenant_id = NEW.tenant_id AND s.scope_id = NEW.scope_id
           AND s.token = NEW.view;
    END IF;
    RETURN NEW;
END;
$$;
