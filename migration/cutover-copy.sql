-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- cutover-copy.sql
--
-- The copy of the cut-over: carries the stock of the previous line (V1 to
-- V35 of 0.16.0, renamed to worklist_legacy by cutover-rename.sql) into the
-- schema worklist of the store line (V1 to V8), tenant by tenant.
--
-- Not a migration. No service runs it and no image contains it (the tests of
-- the build run it against databases of their own). It runs after the rename
-- and after the image of the store line has built the empty schema worklist,
-- and before the opening. Run it with psql as the migrator of the worklist,
-- the owner of both schemas, with the identity of the person who runs the
-- cut-over and the file of the scope names:
--
--     psql -v ON_ERROR_STOP=1 -v actor=<identity of the person> \
--          -v scopes=<file of the scope names> \
--          -U <migrator> -d <database> -f cutover-copy.sql
--
-- THE SCOPE NAMES (D15). The file names every scope of the stock, one line
-- per scope, three fields separated by a tab: tenant_id, scope_id, name; it
-- comes from the scope directory of the platform and holds no content of a
-- tenant. The copy reads it into a temporary table before it writes
-- anything. psql does not interpolate a variable in the arguments of \copy,
-- so the script composes the line \copy ... FROM '<file>' in a variable of
-- psql and runs it from there; whether the file is readable it asks the
-- shell of the machine psql runs on (test -f and test -r) before. Per tenant
-- only the lines of that tenant count. The names make the short forms of an
-- item_reference whole (see THE RULES).
--
-- THE ROLE. The migrator carries neither SUPERUSER nor BYPASSRLS, so the
-- forced row level security of both schemas binds every read and every
-- write of the copy. The copy refuses to run under a role that carries
-- either (D3): it reads the attributes of current_user from
-- pg_catalog.pg_roles first, before it reads anything else and before it
-- writes anything; again as the first statement of its first transaction;
-- and again in every tenant transaction, after the tenant is bound and
-- before anything of the tenant is read or written. So a role set for one
-- transaction alone, which a commit of the copy ends, cannot leave a read of
-- the stock or a write of the store to another role; what runs between the
-- transactions (the head of the report, the list of the tenant
-- transactions, the report of each tenant and of the run) reads only the temporary tables of
-- the copy and worklist_cutover.cutover_tenant. It reads the tenants from
-- worklist_cutover.cutover_tenant (which belongs to no tenant and which the
-- rename filled under the administrative role), and then copies each tenant, in the order of its
-- identifier, in one transaction of its own that first binds the tenant
-- (SET LOCAL app.tenant_id) and fixes the search path (SET LOCAL search_path
-- = pg_catalog, pg_temp); every object of the copy is named with its schema.
-- The loop over the tenants is psql's (\gexec below). The copy creates no
-- function, procedure or other object outside pg_temp; its steps and its
-- report lie in temporary tables that end with the session.
--
-- IT REFUSES before it writes anything, with one line naming the reason and
-- no value of the stock, when:
--
--   - the role running it is a superuser or carries BYPASSRLS (D3); this
--     refusal comes before every other read, and again as the first
--     statement of the first transaction and, before any read or write of
--     the tenant, in every tenant transaction;
--   - the variable scopes is missing or blank, the file it names is not a
--     readable file, a line of it holds no tenant and scope identifier, a
--     name in it lies outside the grammar of a scope name (a DNS label: 1
--     to 63 characters of a-z, 0-9 and -, neither beginning nor ending with
--     -), or two of its lines name the same scope_id (D15); a line with
--     another number of fields than three, or one COPY cannot read as text,
--     is refused by COPY itself, with its own message and a context line
--     that names the line of the file and may quote it (the file holds no
--     content of a tenant);
--   - the variable actor is missing or blank, or contains a character of
--     the class [[:cntrl:]] of PostgreSQL's regular expressions (a control
--     character; the tab, the line feed and the carriage return among them),
--     which would break the lines of the report (D6, DEC-0051);
--   - worklist_cutover.cutover does not hold exactly one row, or its
--     opened_at is set: the store is opened (DEC-0067/C7);
--   - worklist_legacy.flyway_schema_history records a failed migration, or
--     its latest version is not 35 (D11);
--   - worklist.flyway_schema_history records a failed migration, or its
--     latest version is not 8, the version this copy is built and tested
--     against (D11; the constant new_line_version below);
--   - worklist_cutover.cutover_tenant holds no tenant.
--
-- Each tenant transaction takes a share lock on the row of cutover and checks
-- opened_at again, so the opening cannot slip in while a tenant is copied.
-- Before it writes, it refuses a tenant one of whose scopes in
-- worklist_legacy (a scope_id in any table of the stock that has one) has no
-- line of that tenant in the file of the scope names (D15).
-- When a tenant fails, the run stops: the tenants copied before stay copied,
-- the failed one is rolled back and untouched. A second run writes the same
-- rows: each tenant transaction first empties every table of the store line
-- for that tenant. New keys differ between runs; so do the times the copy
-- itself stamps (see below).
--
-- THE RULES (migration/cutover-rules.md holds the rule of every column of
-- the previous line and the treatment of every table and column of the store
-- line; migration/README.md explains them):
--
--   - every table both lines carry under the same name is copied row by row,
--     column by column (D4), but idempotency_key, which starts empty, its
--     keys first seen less than 24 hours before the rename counted (D9; the
--     time of the rename is worklist_cutover.cutover.renamed_at, D16), and
--     flyway_schema_history, which each line keeps for itself and the copy
--     reads for the versions it admits (D11); every surrogate key (pk, id,
--     and the columns that hold one) is mapped to a new key, none is carried
--     (D4, D14);
--   - per scope, one item type per distinct value of the attribute type, and
--     the type item where an item carries none, carries one that names no
--     type (blanks only, over 200 characters, no text, or an option the copy
--     does not carry) or where the scope
--     declares attributes and holds no item (D5, D12); per item type one
--     schema version 1, active, seed, holding as optional control fields
--     every declared attribute of the scope and every withdrawn one an item
--     of the scope holds a value for, but type and every attribute whose key
--     lies outside the name grammar of control_field.name; per item type one act import
--     (D5, D6);
--   - per item outside phase draft that holds in the stock at least one
--     value of a carried definition, one act import on the path import by
--     the actor, without permission and authentication level, even where
--     every such value is refused and the act writes none; its carried
--     values in field_value or the list tables, and the projections; every
--     item outside draft is bound to version 1 of its type, closed items
--     included (D6, D8); a draft carries its type, no version, and its
--     carried values in item_draft_fields (D7);
--   - text, number, date, boolean, choice become the same type; multi_choice
--     becomes choice marked many, a repeated value carried once; text_list
--     becomes text marked many in its order; an empty list of either is
--     carried as the empty list (a list without element in an act, [] in a
--     draft); item_reference becomes ref; a value that is not of its type,
--     names no declared option, or names an option the copy does not carry
--     is not carried (D14);
--   - an item_reference of the form worklist://<name>/item/<n> (name a DNS
--     label, n a positive integer without a leading zero) is carried as it
--     stands; item/<n> and <n> become worklist://<name of the scope of the
--     item>/item/<n>, the name from the file of the scope names; every other
--     value is not carried. Whether the target exists the copy does not
--     check (D15).
--
-- THE TIMES THE COPY STAMPS. item_type.created_at,
-- type_schema_version.created_at and activated_at, item_act.at and
-- item_type_act.at are the start of the tenant's transaction: the time of
-- the import. Every other time is carried.
--
-- THE REPORT (DEC-0051) goes to standard output, one line per entry, five
-- fields separated by a tab:
--
--     cutover copy <TAB> <tenant or run> <TAB> <section> <TAB> <subject> <TAB> <count>
--
-- It opens with its head, two lines of the section head (tenant field
-- "run"), where the last field is not a count: the time the run started
-- (started, in UTC) and the value of actor (actor), which holds no tab,
-- line feed or carriage return (see IT REFUSES). Then follow the entries
-- of each tenant, at its end, and, summed, the entries of the run (tenant
-- field "run"). It names tables, rules, reasons, item addresses
-- (worklist://<scope id>/item/<number>) and surrogate keys of the previous
-- line, and never a title, a text, a description, an attribute key, an
-- option name, a value of the stock or the name of a scope.
-- migration/README.md lists its sections.
-- ===========================================================================

\set ON_ERROR_STOP on
\set QUIET on
\pset format unaligned
\pset tuples_only on
\pset footer off
\pset fieldsep '\t'

SET search_path = pg_catalog, pg_temp;

-- ---------------------------------------------------------------------------
-- 0. The role, before anything else is read and before anything is written
--    (D3): under a superuser or a role with BYPASSRLS, row level security
--    would bind neither a read of the stock nor a write of the store.
-- ---------------------------------------------------------------------------
DO $role$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_catalog.pg_roles r
                WHERE r.rolname = current_user AND (r.rolsuper OR r.rolbypassrls)) THEN
        RAISE EXCEPTION 'cutover copy refused: the role running it is a superuser or carries '
            'BYPASSRLS, so row level security would not bind the copy; run it as the migrator';
    END IF;
END
$role$;

\if :{?actor}
\else
\set actor ''
\endif

-- The file of the scope names (D15): named, and a readable file.
\if :{?scopes}
\else
\set scopes ''
\endif
SELECT btrim(:'scopes') = '' AS cutover_scopes_missing \gset
\if :cutover_scopes_missing
DO $scopes_missing$
BEGIN
    RAISE EXCEPTION 'cutover copy refused: no scopes; run psql with -v scopes=<file of the '
        'scope names, one line per scope: tenant_id, scope_id and name, separated by a tab>';
END
$scopes_missing$;
\endif
\set cutover_scopes_readable `test -f :'scopes' && test -r :'scopes' && echo true || echo false`
\if :cutover_scopes_readable
\else
DO $scopes_unreadable$
BEGIN
    RAISE EXCEPTION 'cutover copy refused: the file of the scope names given by -v scopes is '
        'not a readable file';
END
$scopes_unreadable$;
\endif

-- ---------------------------------------------------------------------------
-- 1. The refusals, before any write.
-- ---------------------------------------------------------------------------
BEGIN;
-- The role again, before anything is read in this transaction (D3): a role
-- set for a transaction psql was already in may have ended, or a session
-- may have set another, since the check at the start.
DO $role_run$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_catalog.pg_roles r
                WHERE r.rolname = current_user AND (r.rolsuper OR r.rolbypassrls)) THEN
        RAISE EXCEPTION 'cutover copy refused: the role running it is a superuser or carries '
            'BYPASSRLS, so row level security would not bind the copy; run it as the migrator';
    END IF;
END
$role_run$;
SET LOCAL search_path = pg_catalog, pg_temp;

CREATE TEMPORARY TABLE cutover_copy_run (
    actor             TEXT         NOT NULL,
    new_line_version  INTEGER      NOT NULL,
    started_at        TIMESTAMPTZ  NOT NULL,
    renamed_at        TIMESTAMPTZ
);
-- The version of the store line this copy is built and tested against (D11).
-- A later migration of the store line raises it here, together with the
-- treatment of every table and column it adds in migration/cutover-rules.md.
INSERT INTO pg_temp.cutover_copy_run (actor, new_line_version, started_at)
VALUES (:'actor', 8, clock_timestamp());

-- The file of the scope names, as COPY reads text: per line tenant_id,
-- scope_id and name, separated by a tab (D15). psql interpolates no
-- variable in the arguments of \copy, so the line is composed here and run
-- from a variable of psql.
CREATE TEMPORARY TABLE cutover_copy_scope_line (
    line       BIGINT  GENERATED ALWAYS AS IDENTITY,
    tenant_id  TEXT,
    scope_id   TEXT,
    name       TEXT
);
SELECT format('\copy pg_temp.cutover_copy_scope_line (tenant_id, scope_id, name) FROM %s',
              '''' || replace(:'scopes', '''', '''''') || '''') AS cutover_scopes_copy \gset
:cutover_scopes_copy

DO $scopes$
DECLARE
    line  BIGINT;
BEGIN
    SELECT min(l.line) INTO line FROM pg_temp.cutover_copy_scope_line l
     WHERE l.tenant_id IS NULL OR l.scope_id IS NULL
        OR NOT (pg_input_is_valid(l.tenant_id, 'uuid') AND pg_input_is_valid(l.scope_id, 'uuid'));
    IF line IS NOT NULL THEN
        RAISE EXCEPTION 'cutover copy refused: line % of the file of the scope names holds no '
            'tenant and scope identifier', line;
    END IF;
    SELECT min(l.line) INTO line FROM pg_temp.cutover_copy_scope_line l
     WHERE l.name IS NULL OR l.name !~ '^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$';
    IF line IS NOT NULL THEN
        RAISE EXCEPTION 'cutover copy refused: line % of the file of the scope names gives a name '
            'outside the grammar of a scope name (1 to 63 characters of a-z, 0-9 and -, neither '
            'beginning nor ending with -)', line;
    END IF;
    SELECT min(l.line) INTO line FROM pg_temp.cutover_copy_scope_line l
     WHERE EXISTS (SELECT 1 FROM pg_temp.cutover_copy_scope_line o
                    WHERE o.scope_id::uuid = l.scope_id::uuid AND o.line < l.line);
    IF line IS NOT NULL THEN
        RAISE EXCEPTION 'cutover copy refused: line % of the file of the scope names names a '
            'scope_id an earlier line names', line;
    END IF;
END
$scopes$;

CREATE TEMPORARY TABLE cutover_copy_scope AS
    SELECT l.tenant_id::uuid AS tenant_id, l.scope_id::uuid AS scope_id, l.name
      FROM pg_temp.cutover_copy_scope_line l;

CREATE TEMPORARY TABLE cutover_copy_report (
    ordinal    BIGINT  GENERATED ALWAYS AS IDENTITY,
    tenant_id  UUID    NOT NULL,
    section    TEXT    NOT NULL,
    subject    TEXT    NOT NULL,
    amount     BIGINT  NOT NULL
);

DO $refuse$
DECLARE
    actor     TEXT;
    expected  INTEGER;
    marks     BIGINT;
    opened    BIGINT;
    failed    BIGINT;
    latest    TEXT;
BEGIN
    SELECT r.actor, r.new_line_version INTO actor, expected FROM pg_temp.cutover_copy_run r;
    IF btrim(actor) = '' THEN
        RAISE EXCEPTION 'cutover copy refused: no actor; run psql with -v actor=<identity of '
            'the person running the cut-over>';
    END IF;
    -- The report is one line per entry of tab-separated fields (DEC-0051);
    -- a tab, a line feed or a carriage return in the actor would break it.
    IF actor ~ '[[:cntrl:]]' THEN
        RAISE EXCEPTION 'cutover copy refused: the actor contains a control character, which '
            'would break the lines of the report; run psql with -v actor=<identity of the '
            'person running the cut-over> without one';
    END IF;

    IF to_regclass('worklist_cutover.cutover') IS NULL
       OR to_regclass('worklist_cutover.cutover_tenant') IS NULL THEN
        RAISE EXCEPTION 'cutover copy refused: there is no schema worklist_cutover with the '
            'tables cutover and cutover_tenant; run cutover-rename.sql first';
    END IF;
    SELECT count(*), count(c.opened_at) INTO marks, opened FROM worklist_cutover.cutover c;
    IF marks <> 1 THEN
        RAISE EXCEPTION 'cutover copy refused: worklist_cutover.cutover holds % rows, expected 1',
            marks;
    END IF;
    IF opened <> 0 THEN
        RAISE EXCEPTION 'cutover copy refused: the store is opened '
            '(worklist_cutover.cutover.opened_at is set)';
    END IF;
    -- The time of the rename, which the count of the idempotency keys starts
    -- from (D9, D16).
    UPDATE pg_temp.cutover_copy_run SET renamed_at = (SELECT c.renamed_at FROM worklist_cutover.cutover c);

    IF to_regclass('worklist_legacy.flyway_schema_history') IS NULL THEN
        RAISE EXCEPTION 'cutover copy refused: there is no schema worklist_legacy with its '
            'flyway_schema_history; run cutover-rename.sql first';
    END IF;
    SELECT count(*) FILTER (WHERE NOT h.success) INTO failed
      FROM worklist_legacy.flyway_schema_history h;
    SELECT h.version INTO latest
      FROM worklist_legacy.flyway_schema_history h
     WHERE h.success AND h.version IS NOT NULL
     ORDER BY h.installed_rank DESC LIMIT 1;
    IF failed > 0 THEN
        RAISE EXCEPTION 'cutover copy refused: worklist_legacy.flyway_schema_history records '
            'a failed migration';
    END IF;
    IF latest IS DISTINCT FROM '35' THEN
        RAISE EXCEPTION 'cutover copy refused: the schema worklist_legacy stands at version %, '
            'expected 35', coalesce(latest, 'none');
    END IF;

    IF to_regclass('worklist.flyway_schema_history') IS NULL THEN
        RAISE EXCEPTION 'cutover copy refused: there is no schema worklist with its '
            'flyway_schema_history; start the image of the store line first';
    END IF;
    SELECT count(*) FILTER (WHERE NOT h.success) INTO failed
      FROM worklist.flyway_schema_history h;
    SELECT h.version INTO latest
      FROM worklist.flyway_schema_history h
     WHERE h.success AND h.version IS NOT NULL
     ORDER BY h.installed_rank DESC LIMIT 1;
    IF failed > 0 THEN
        RAISE EXCEPTION 'cutover copy refused: worklist.flyway_schema_history records a failed '
            'migration';
    END IF;
    IF latest IS DISTINCT FROM expected::text THEN
        RAISE EXCEPTION 'cutover copy refused: the schema worklist stands at version %, '
            'expected %', coalesce(latest, 'none'), expected;
    END IF;

    IF NOT EXISTS (SELECT 1 FROM worklist_cutover.cutover_tenant) THEN
        RAISE EXCEPTION 'cutover copy refused: worklist_cutover.cutover_tenant holds no tenant';
    END IF;
END
$refuse$;

-- ---------------------------------------------------------------------------
-- 2. The steps of one tenant, in their order. Each runs inside the tenant's
--    transaction, after app.tenant_id is bound and the search path is fixed;
--    the tenant is current_setting('app.tenant_id'). Forced row level
--    security limits every read of worklist_legacy and every write of
--    worklist to it; the statements name it as well.
-- ---------------------------------------------------------------------------
CREATE TEMPORARY TABLE cutover_copy_step (
    step       INTEGER  PRIMARY KEY,
    statement  TEXT     NOT NULL
);

INSERT INTO pg_temp.cutover_copy_step (step, statement) VALUES

-- 2.0 The role in this tenant's transaction, before any read or write of the
--     tenant (D3): a role set for a transaction psql was already in when the
--     script started ends with the commit after these steps are written, and
--     the session would copy the tenants under its own role.
(0, $step$
DO $role_tenant$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_catalog.pg_roles r
                WHERE r.rolname = current_user AND (r.rolsuper OR r.rolbypassrls)) THEN
        RAISE EXCEPTION 'cutover copy refused: the role running it is a superuser or carries '
            'BYPASSRLS, so row level security would not bind the copy; run it as the migrator';
    END IF;
END
$role_tenant$;
$step$),

-- 2.1 The opening cannot slip in while this tenant is copied; and every
--     scope of this tenant in the stock has its name in the file of the
--     scope names (D15), before anything of the tenant is written.
(1, $step$
DO $opened$
BEGIN
    PERFORM 1 FROM worklist_cutover.cutover FOR SHARE;
    IF EXISTS (SELECT 1 FROM worklist_cutover.cutover c WHERE c.opened_at IS NOT NULL) THEN
        RAISE EXCEPTION 'cutover copy refused: the store is opened '
            '(worklist_cutover.cutover.opened_at is set)';
    END IF;
END
$opened$;
CREATE TEMPORARY TABLE cutover_tenant ON COMMIT DROP AS
    SELECT current_setting('app.tenant_id')::uuid AS tenant_id, now() AS at;
CREATE TEMPORARY TABLE cutover_scope ON COMMIT DROP AS
    SELECT s.scope_id, s.name FROM pg_temp.cutover_copy_scope s
     WHERE s.tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
CREATE TEMPORARY TABLE cutover_stock_scope (scope_id UUID) ON COMMIT DROP;
DO $named$
DECLARE
    stock_table  TEXT;
    unnamed      BIGINT;
BEGIN
    -- Every base table of the stock with a column scope_id, read from the
    -- catalogue, as the rename reads the tenants.
    FOR stock_table IN
        SELECT c.relname
          FROM pg_catalog.pg_class c
          JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
          JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid
         WHERE n.nspname = 'worklist_legacy' AND c.relkind IN ('r', 'p')
           AND a.attname = 'scope_id' AND NOT a.attisdropped
         ORDER BY c.relname
    LOOP
        EXECUTE format('INSERT INTO pg_temp.cutover_stock_scope (scope_id) '
            'SELECT DISTINCT s.scope_id FROM worklist_legacy.%I s WHERE s.scope_id IS NOT NULL',
            stock_table);
    END LOOP;
    SELECT count(DISTINCT s.scope_id) INTO unnamed FROM pg_temp.cutover_stock_scope s
     WHERE NOT EXISTS (SELECT 1 FROM pg_temp.cutover_scope n WHERE n.scope_id = s.scope_id);
    IF unnamed > 0 THEN
        RAISE EXCEPTION 'cutover copy refused: the file of the scope names has no line of the '
            'tenant % for % of its scopes in worklist_legacy', current_setting('app.tenant_id'),
            unnamed;
    END IF;
END
$named$;
$step$),

-- 2.2 Empty every table of the store line for this tenant, children first.
(2, $step$
DELETE FROM worklist.item_field_member      WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_field_value       WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_field_list_element WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_field_list        WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.field_value            WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_act               WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_draft_fields      WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_tag               WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.iteration_membership   WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_addendum          WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_fulfilment        WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_criterion         WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_relation          WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_reference         WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item                   WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_type_act          WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.control_field          WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.enumeration_value      WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.enumeration            WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.type_schema_version    WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_type              WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.scope_setting          WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.iteration              WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.milestone              WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.workstream             WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.relation_type          WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.item_status            WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.number_space           WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.selector               WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.scope_usage            WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.view_preference        WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
DELETE FROM worklist.idempotency_key        WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);
$step$),

-- 2.3 The rows of every table of the previous line, before the copy.
(3, $step$
INSERT INTO pg_temp.cutover_copy_report (tenant_id, section, subject, amount)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), 'table old', t.name, t.amount
  FROM (VALUES
    ('attribute_definition', (SELECT count(*) FROM worklist_legacy.attribute_definition)),
    ('attribute_option',     (SELECT count(*) FROM worklist_legacy.attribute_option)),
    ('idempotency_key',      (SELECT count(*) FROM worklist_legacy.idempotency_key)),
    ('item',                 (SELECT count(*) FROM worklist_legacy.item)),
    ('item_addendum',        (SELECT count(*) FROM worklist_legacy.item_addendum)),
    ('item_criterion',       (SELECT count(*) FROM worklist_legacy.item_criterion)),
    ('item_fulfilment',      (SELECT count(*) FROM worklist_legacy.item_fulfilment)),
    ('item_reference',       (SELECT count(*) FROM worklist_legacy.item_reference)),
    ('item_relation',        (SELECT count(*) FROM worklist_legacy.item_relation)),
    ('item_status',          (SELECT count(*) FROM worklist_legacy.item_status)),
    ('item_tag',             (SELECT count(*) FROM worklist_legacy.item_tag)),
    ('iteration',            (SELECT count(*) FROM worklist_legacy.iteration)),
    ('iteration_membership', (SELECT count(*) FROM worklist_legacy.iteration_membership)),
    ('milestone',            (SELECT count(*) FROM worklist_legacy.milestone)),
    ('number_space',         (SELECT count(*) FROM worklist_legacy.number_space)),
    ('relation_type',        (SELECT count(*) FROM worklist_legacy.relation_type)),
    ('scope_setting',        (SELECT count(*) FROM worklist_legacy.scope_setting)),
    ('scope_usage',          (SELECT count(*) FROM worklist_legacy.scope_usage)),
    ('selector',             (SELECT count(*) FROM worklist_legacy.selector)),
    ('view_preference',      (SELECT count(*) FROM worklist_legacy.view_preference)),
    ('workstream',           (SELECT count(*) FROM worklist_legacy.workstream))
  ) AS t (name, amount);
$step$),

-- 2.4 Vocabulary and planning (D4). The surrogate keys other rows hold are
--     drawn from the identities of the store line first, then written.
(4, $step$
CREATE TEMPORARY TABLE cutover_map_selector ON COMMIT DROP AS
    SELECT s.pk AS old_pk,
           nextval(pg_get_serial_sequence('worklist.selector', 'pk')::regclass) AS new_pk
      FROM worklist_legacy.selector s;
CREATE TEMPORARY TABLE cutover_map_status ON COMMIT DROP AS
    SELECT s.pk AS old_pk,
           nextval(pg_get_serial_sequence('worklist.item_status', 'pk')::regclass) AS new_pk
      FROM worklist_legacy.item_status s;
CREATE TEMPORARY TABLE cutover_map_relation_type ON COMMIT DROP AS
    SELECT r.pk AS old_pk,
           nextval(pg_get_serial_sequence('worklist.relation_type', 'pk')::regclass) AS new_pk
      FROM worklist_legacy.relation_type r;

INSERT INTO worklist.selector (pk, tenant_id, scope_id, token, status, created_at, updated_at)
OVERRIDING SYSTEM VALUE
SELECT m.new_pk, s.tenant_id, s.scope_id, s.token, s.status, s.created_at, s.updated_at
  FROM worklist_legacy.selector s JOIN pg_temp.cutover_map_selector m ON m.old_pk = s.pk;

INSERT INTO worklist.number_space (tenant_id, scope_id, selector_pk, view, high_water_mark,
                                   created_at, updated_at)
SELECT n.tenant_id, n.scope_id, m.new_pk, n.view, n.high_water_mark, n.created_at, n.updated_at
  FROM worklist_legacy.number_space n
  JOIN pg_temp.cutover_map_selector m ON m.old_pk = n.selector_pk;

INSERT INTO worklist.item_status (pk, tenant_id, scope_id, name, description, rank, actionable,
                                  in_progress, closed, successful, reviewed, approved, verified,
                                  status, created_at, updated_at)
OVERRIDING SYSTEM VALUE
SELECT m.new_pk, s.tenant_id, s.scope_id, s.name, s.description, s.rank, s.actionable,
       s.in_progress, s.closed, s.successful, s.reviewed, s.approved, s.verified, s.status,
       s.created_at, s.updated_at
  FROM worklist_legacy.item_status s JOIN pg_temp.cutover_map_status m ON m.old_pk = s.pk;

INSERT INTO worklist.relation_type (pk, tenant_id, scope_id, name, description, rank, blocks,
                                    target_status_pk, status, created_at, updated_at)
OVERRIDING SYSTEM VALUE
SELECT m.new_pk, r.tenant_id, r.scope_id, r.name, r.description, r.rank, r.blocks, ts.new_pk,
       r.status, r.created_at, r.updated_at
  FROM worklist_legacy.relation_type r
  JOIN pg_temp.cutover_map_relation_type m ON m.old_pk = r.pk
  LEFT JOIN pg_temp.cutover_map_status ts ON ts.old_pk = r.target_status_pk;

INSERT INTO worklist.scope_usage (tenant_id, scope_id, name, created_at)
SELECT u.tenant_id, u.scope_id, u.name, u.created_at FROM worklist_legacy.scope_usage u;

INSERT INTO worklist.workstream (tenant_id, scope_id, number, token, description, status,
                                 is_default, conflict_token, created_at, updated_at)
SELECT w.tenant_id, w.scope_id, w.number, w.token, w.description, w.status, w.is_default,
       w.conflict_token, w.created_at, w.updated_at
  FROM worklist_legacy.workstream w;

INSERT INTO worklist.milestone (tenant_id, scope_id, number, title, kind, status, vision,
                                mission, rank, conflict_token, created_at, updated_at)
SELECT m.tenant_id, m.scope_id, m.number, m.title, m.kind, m.status, m.vision, m.mission,
       m.rank, m.conflict_token, m.created_at, m.updated_at
  FROM worklist_legacy.milestone m;

INSERT INTO worklist.iteration (tenant_id, scope_id, number, title, motto, description, rank,
                                closed_at, conflict_token, created_at, updated_at)
SELECT i.tenant_id, i.scope_id, i.number, i.title, i.motto, i.description, i.rank, i.closed_at,
       i.conflict_token, i.created_at, i.updated_at
  FROM worklist_legacy.iteration i;

INSERT INTO worklist.scope_setting (tenant_id, scope_id, max_planned_iterations,
                                    warn_planned_iterations, max_memberships_per_iteration,
                                    warn_memberships_per_iteration, default_columns,
                                    current_iteration_number, conflict_token, created_at,
                                    updated_at)
SELECT s.tenant_id, s.scope_id, s.max_planned_iterations, s.warn_planned_iterations,
       s.max_memberships_per_iteration, s.warn_memberships_per_iteration, s.default_columns,
       s.current_iteration_number, s.conflict_token, s.created_at, s.updated_at
  FROM worklist_legacy.scope_setting s;

INSERT INTO worklist.view_preference (tenant_id, scope_id, actor, columns, created_at,
                                      updated_at)
SELECT v.tenant_id, v.scope_id, v.actor, v.columns, v.created_at, v.updated_at
  FROM worklist_legacy.view_preference v;
$step$),

-- 2.5 The declarations of the attributes and what the copy makes of them
--     (D5, D12, D14). Nothing is written here; the tables below are read by
--     the steps that follow.
(5, $step$
-- Every definition, with whether it becomes a control field.
CREATE TEMPORARY TABLE cutover_definition ON COMMIT DROP AS
    SELECT d.pk, d.scope_id, d.key, d.type, d.status, d.rank,
           d.key = 'type' AS is_type,
           d.key ~ '^[a-z][a-z0-9_]{0,62}$' AS in_grammar,
           EXISTS (SELECT 1 FROM worklist_legacy.item i
                    WHERE i.scope_id = d.scope_id AND i.attributes ? d.pk::text) AS has_value,
           CASE d.type
               WHEN 'multi_choice'   THEN 'choice'
               WHEN 'text_list'      THEN 'text'
               WHEN 'item_reference' THEN 'ref'
               ELSE d.type
           END AS field_type,
           d.type IN ('multi_choice', 'text_list') AS many
      FROM worklist_legacy.attribute_definition d;
ALTER TABLE pg_temp.cutover_definition ADD COLUMN carried BOOLEAN;
UPDATE pg_temp.cutover_definition
   SET carried = NOT is_type AND in_grammar AND (status = 'declared' OR has_value);

-- Every option, with whether it becomes an enumeration value, and why not.
CREATE TEMPORARY TABLE cutover_option ON COMMIT DROP AS
    SELECT o.pk, o.definition_pk, o.name, o.rank, o.status,
           CASE
               WHEN o.scope_id <> d.scope_id THEN 'option of another scope'
               WHEN char_length(o.name) > 200 THEN 'option over 200'
               WHEN count(*) OVER (PARTITION BY o.definition_pk, btrim(o.name)) > 1
                   THEN 'option name repeated'
           END AS refusal
      FROM worklist_legacy.attribute_option o
      JOIN worklist_legacy.attribute_definition d ON d.pk = o.definition_pk;

-- The value of the attribute type of every item, and the name it gives. An
-- option the copy does not carry gives no name: its value is refused with
-- the reason of the option (D5 with Part 2).
CREATE TEMPORARY TABLE cutover_item_type_value ON COMMIT DROP AS
    SELECT i.id AS item_id, d.pk AS definition_pk,
           CASE
               WHEN d.type = 'choice' AND jsonb_typeof(i.attributes -> d.pk::text) = 'string'
                   THEN (SELECT o.name FROM pg_temp.cutover_option o
                          WHERE o.definition_pk = d.pk
                            AND o.pk::text = i.attributes ->> d.pk::text)
               WHEN d.type <> 'choice' AND jsonb_typeof(i.attributes -> d.pk::text) = 'string'
                   THEN i.attributes ->> d.pk::text
           END AS name,
           CASE
               WHEN d.type = 'choice' AND jsonb_typeof(i.attributes -> d.pk::text) = 'string'
                   THEN (SELECT o.refusal FROM pg_temp.cutover_option o
                          WHERE o.definition_pk = d.pk
                            AND o.pk::text = i.attributes ->> d.pk::text)
           END AS option_refusal
      FROM worklist_legacy.item i
      JOIN pg_temp.cutover_definition d ON d.scope_id = i.scope_id AND d.is_type
     WHERE i.attributes ? d.pk::text;
ALTER TABLE pg_temp.cutover_item_type_value ADD COLUMN refusal TEXT;
UPDATE pg_temp.cutover_item_type_value
   SET refusal = CASE
                     WHEN option_refusal IS NOT NULL THEN 'type ' || option_refusal
                     WHEN name IS NULL THEN 'type not a name'
                     WHEN btrim(name) = '' THEN 'type blank'
                     WHEN char_length(name) > 200 THEN 'type over 200'
                 END;

-- The item type of every item: the name of its value of type, or item.
CREATE TEMPORARY TABLE cutover_item ON COMMIT DROP AS
    SELECT i.id AS old_id, gen_random_uuid() AS new_id, i.scope_id, i.number, i.phase,
           coalesce((SELECT v.name FROM pg_temp.cutover_item_type_value v
                      WHERE v.item_id = i.id AND v.refusal IS NULL), 'item') AS type_name
      FROM worklist_legacy.item i;

-- The item types per scope: those its items name, and item for a scope that
-- declares attributes and holds no item.
CREATE TEMPORARY TABLE cutover_type ON COMMIT DROP AS
    SELECT DISTINCT i.scope_id, i.type_name AS name FROM pg_temp.cutover_item i
    UNION
    SELECT DISTINCT d.scope_id, 'item' FROM pg_temp.cutover_definition d
     WHERE NOT EXISTS (SELECT 1 FROM pg_temp.cutover_item i WHERE i.scope_id = d.scope_id);
$step$),

-- 2.6 The item types, their version 1, its enumerations and control fields,
--     and the act import of each type (D5, D6).
(6, $step$
INSERT INTO worklist.item_type (tenant_id, scope_id, name, created_at)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), t.scope_id, t.name,
       (SELECT at FROM pg_temp.cutover_tenant)
  FROM pg_temp.cutover_type t
 ORDER BY t.scope_id, t.name;

INSERT INTO worklist.type_schema_version (tenant_id, scope_id, item_type_id, version, state,
                                          activated_at, created_at, seed)
SELECT t.tenant_id, t.scope_id, t.id, 1, 'active', (SELECT at FROM pg_temp.cutover_tenant),
       (SELECT at FROM pg_temp.cutover_tenant), true
  FROM worklist.item_type t
 WHERE t.tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant)
 ORDER BY t.scope_id, t.name;

CREATE TEMPORARY TABLE cutover_version ON COMMIT DROP AS
    SELECT t.scope_id, t.name AS type_name, t.id AS item_type_id, v.id AS version_id
      FROM worklist.item_type t
      JOIN worklist.type_schema_version v ON v.item_type_id = t.id AND v.version = 1
     WHERE t.tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant);

INSERT INTO worklist.enumeration (tenant_id, scope_id, definition_version_id, name)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), v.scope_id, v.version_id, d.key
  FROM pg_temp.cutover_version v
  JOIN pg_temp.cutover_definition d ON d.scope_id = v.scope_id
 WHERE d.carried AND d.field_type = 'choice'
 ORDER BY v.version_id, d.rank, d.key;

INSERT INTO worklist.enumeration_value (tenant_id, scope_id, enumeration_id, value, ordinal)
SELECT e.tenant_id, e.scope_id, e.id, o.name,
       row_number() OVER (PARTITION BY e.id ORDER BY o.rank, o.name)
  FROM worklist.enumeration e
  JOIN pg_temp.cutover_version v ON v.version_id = e.definition_version_id
  JOIN pg_temp.cutover_definition d ON d.scope_id = v.scope_id AND d.key = e.name
  JOIN pg_temp.cutover_option o ON o.definition_pk = d.pk
 WHERE e.tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant) AND o.refusal IS NULL
 ORDER BY e.id, o.rank, o.name;

INSERT INTO worklist.control_field (tenant_id, scope_id, definition_version_id, name, type,
                                    enumeration_id, many, required)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), v.scope_id, v.version_id, d.key,
       d.field_type, e.id, d.many, false
  FROM pg_temp.cutover_version v
  JOIN pg_temp.cutover_definition d ON d.scope_id = v.scope_id
  LEFT JOIN worklist.enumeration e ON e.definition_version_id = v.version_id AND e.name = d.key
 WHERE d.carried
 ORDER BY v.version_id, d.rank, d.key;

-- Where each definition and each option of a scope stands in each version.
CREATE TEMPORARY TABLE cutover_field ON COMMIT DROP AS
    SELECT v.version_id, d.pk AS definition_pk, f.id AS control_field_id, f.name, f.type,
           f.enumeration_id, f.many
      FROM pg_temp.cutover_version v
      JOIN pg_temp.cutover_definition d ON d.scope_id = v.scope_id AND d.carried
      JOIN worklist.control_field f ON f.definition_version_id = v.version_id AND f.name = d.key;
CREATE TEMPORARY TABLE cutover_value_map ON COMMIT DROP AS
    SELECT f.version_id, o.pk AS option_pk, ev.id AS value_id, ev.ordinal, ev.value
      FROM pg_temp.cutover_field f
      JOIN pg_temp.cutover_option o ON o.definition_pk = f.definition_pk AND o.refusal IS NULL
      JOIN worklist.enumeration_value ev ON ev.enumeration_id = f.enumeration_id
                                        AND ev.value = o.name;

INSERT INTO worklist.item_type_act (tenant_id, scope_id, item_type_id, definition_version_id,
                                    sequence, kind, actor_subject, path, at)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), v.scope_id, v.item_type_id, v.version_id,
       1, 'import', (SELECT r.actor FROM pg_temp.cutover_copy_run r), 'import',
       (SELECT at FROM pg_temp.cutover_tenant)
  FROM pg_temp.cutover_version v
 ORDER BY v.scope_id, v.type_name;
$step$),

-- 2.7 The items and what stands beside them (D4); every item carries its
--     type, every item outside draft version 1 of it (D5, D7, D8).
(7, $step$
INSERT INTO worklist.item (id, tenant_id, scope_id, number, title, description, phase, status_pk,
                           milestone_number, workstream_number, item_type_id,
                           type_schema_version_id, creator, contributor, parent_number, priority,
                           severity, close_date, conflict_token, created_at, changed_at)
SELECT c.new_id, i.tenant_id, i.scope_id, i.number, i.title, i.description, i.phase, s.new_pk,
       i.milestone_number, i.workstream_number, v.item_type_id,
       CASE WHEN i.phase = 'draft' THEN NULL ELSE v.version_id END, i.creator, i.contributor,
       i.parent_number, i.priority, i.severity, i.close_date, i.conflict_token, i.created_at,
       i.changed_at
  FROM worklist_legacy.item i
  JOIN pg_temp.cutover_item c ON c.old_id = i.id
  JOIN pg_temp.cutover_map_status s ON s.old_pk = i.status_pk
  JOIN pg_temp.cutover_version v ON v.scope_id = i.scope_id AND v.type_name = c.type_name;

INSERT INTO worklist.item_reference (tenant_id, scope_id, item_number, ordinal, label, target,
                                     status, ended_at, ended_by, end_reason, created_at,
                                     updated_at)
SELECT r.tenant_id, r.scope_id, r.item_number, r.ordinal, r.label, r.target, r.status,
       r.ended_at, r.ended_by, r.end_reason, r.created_at, r.updated_at
  FROM worklist_legacy.item_reference r
 ORDER BY r.pk;

INSERT INTO worklist.item_relation (tenant_id, scope_id, from_item_number, to_item_number,
                                    relation_type_pk, metadata, status, ended_at, ended_by,
                                    end_reason, created_at, updated_at)
SELECT r.tenant_id, r.scope_id, r.from_item_number, r.to_item_number, m.new_pk, r.metadata,
       r.status, r.ended_at, r.ended_by, r.end_reason, r.created_at, r.updated_at
  FROM worklist_legacy.item_relation r
  JOIN pg_temp.cutover_map_relation_type m ON m.old_pk = r.relation_type_pk;

INSERT INTO worklist.item_criterion (tenant_id, scope_id, item_number, number, text, status,
                                     created_at, updated_at)
SELECT c.tenant_id, c.scope_id, c.item_number, c.number, c.text, c.status, c.created_at,
       c.updated_at
  FROM worklist_legacy.item_criterion c
 ORDER BY c.pk;

INSERT INTO worklist.item_fulfilment (tenant_id, scope_id, item_number, criterion_number,
                                      instance, status, evidence, actor, booked_at)
SELECT f.tenant_id, f.scope_id, f.item_number, f.criterion_number, f.instance, f.status,
       f.evidence, f.actor, f.booked_at
  FROM worklist_legacy.item_fulfilment f
 ORDER BY f.pk;

INSERT INTO worklist.item_addendum (tenant_id, scope_id, item_number, text, author,
                                    delegated_identity, written_at)
SELECT a.tenant_id, a.scope_id, a.item_number, a.text, a.author, a.delegated_identity,
       a.written_at
  FROM worklist_legacy.item_addendum a
 ORDER BY a.pk;

INSERT INTO worklist.item_tag (tenant_id, scope_id, item_number, tag_id, attached_by,
                               attached_at)
SELECT t.tenant_id, t.scope_id, t.item_number, t.tag_id, t.attached_by, t.attached_at
  FROM worklist_legacy.item_tag t;

INSERT INTO worklist.iteration_membership (tenant_id, scope_id, iteration_number, item_number,
                                           position, status, created_at, updated_at)
SELECT m.tenant_id, m.scope_id, m.iteration_number, m.item_number, m.position, m.status,
       m.created_at, m.updated_at
  FROM worklist_legacy.iteration_membership m;
$step$),

-- 2.8 The values of every item, element by element, in the type of their
--     field, and every value the rules do not carry, with its reason (D14).
(8, $step$
CREATE TEMPORARY TABLE cutover_source ON COMMIT DROP AS
    SELECT c.old_id AS item_id, c.scope_id, c.number, c.phase, v.version_id, v.item_type_id,
           e.key AS attribute, e.value, d.pk AS definition_pk, d.type AS source_type,
           d.in_grammar, d.is_type
      FROM worklist_legacy.item i
      JOIN pg_temp.cutover_item c ON c.old_id = i.id
      JOIN pg_temp.cutover_version v ON v.scope_id = c.scope_id AND v.type_name = c.type_name
      CROSS JOIN LATERAL jsonb_each(i.attributes) AS e (key, value)
      LEFT JOIN pg_temp.cutover_definition d ON d.scope_id = c.scope_id AND d.pk::text = e.key;

-- One row per element: a value not marked many is its one element; a list
-- gives its elements with their place.
CREATE TEMPORARY TABLE cutover_element ON COMMIT DROP AS
    SELECT s.item_id, s.definition_pk, s.version_id, s.source_type, 0::bigint AS place,
           s.value AS element
      FROM pg_temp.cutover_source s
     WHERE s.definition_pk IS NOT NULL AND NOT s.is_type AND s.in_grammar
       AND s.source_type NOT IN ('multi_choice', 'text_list')
    UNION ALL
    SELECT s.item_id, s.definition_pk, s.version_id, s.source_type, a.place, a.element
      FROM pg_temp.cutover_source s
      CROSS JOIN LATERAL jsonb_array_elements(s.value) WITH ORDINALITY AS a (element, place)
     WHERE s.definition_pk IS NOT NULL AND NOT s.is_type AND s.in_grammar
       AND s.source_type IN ('multi_choice', 'text_list') AND jsonb_typeof(s.value) = 'array';

ALTER TABLE pg_temp.cutover_element
    ADD COLUMN boolean_value BOOLEAN,
    ADD COLUMN number_value NUMERIC,
    ADD COLUMN date_value DATE,
    ADD COLUMN text_value TEXT,
    ADD COLUMN option_pk BIGINT,
    ADD COLUMN refusal TEXT;

UPDATE pg_temp.cutover_element
   SET boolean_value = (element #>> '{}')::boolean
 WHERE source_type = 'boolean' AND jsonb_typeof(element) = 'boolean';
UPDATE pg_temp.cutover_element
   SET number_value = (element #>> '{}')::numeric
 WHERE source_type = 'number' AND jsonb_typeof(element) = 'number';
UPDATE pg_temp.cutover_element
   SET date_value = (element #>> '{}')::date
 WHERE source_type = 'date' AND jsonb_typeof(element) = 'string'
   AND (element #>> '{}') ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
   AND pg_input_is_valid(element #>> '{}', 'date');
UPDATE pg_temp.cutover_element
   SET text_value = element #>> '{}'
 WHERE source_type IN ('text', 'text_list') AND jsonb_typeof(element) = 'string'
   AND char_length(element #>> '{}') <= 4096;
-- A reference in the form of an address is carried as it stands; item/<n>
-- and <n> become the address in the scope of the item, by the name the file
-- of the scope names gives it (D15). Whether the target exists is not
-- checked.
ALTER TABLE pg_temp.cutover_element ADD COLUMN completed BOOLEAN NOT NULL DEFAULT false;
UPDATE pg_temp.cutover_element
   SET text_value = element #>> '{}'
 WHERE source_type = 'item_reference' AND jsonb_typeof(element) = 'string'
   AND char_length(element #>> '{}') <= 4096
   AND (element #>> '{}')
       ~ '^worklist://[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?/item/[1-9][0-9]*$';
UPDATE pg_temp.cutover_element e
   SET text_value = format('worklist://%s/item/%s', n.name,
                           substring(e.element #>> '{}' FROM '([1-9][0-9]*)$')),
       completed = true
  FROM pg_temp.cutover_item c, pg_temp.cutover_scope n
 WHERE c.old_id = e.item_id AND n.scope_id = c.scope_id
   AND e.source_type = 'item_reference' AND jsonb_typeof(e.element) = 'string'
   AND (e.element #>> '{}') ~ '^(item/)?[1-9][0-9]*$'
   AND char_length(format('worklist://%s/item/%s', n.name,
                          substring(e.element #>> '{}' FROM '([1-9][0-9]*)$'))) <= 4096;
UPDATE pg_temp.cutover_element e
   SET option_pk = o.pk, refusal = o.refusal
  FROM pg_temp.cutover_option o
 WHERE e.source_type IN ('choice', 'multi_choice') AND jsonb_typeof(e.element) = 'string'
   AND o.definition_pk = e.definition_pk AND o.pk::text = (e.element #>> '{}');

UPDATE pg_temp.cutover_element
   SET refusal = CASE
                     WHEN source_type IN ('choice', 'multi_choice') THEN 'not an option'
                     WHEN source_type = 'item_reference' THEN 'ref not an address'
                     ELSE 'not of its type'
                 END
 WHERE refusal IS NULL AND option_pk IS NULL
   AND num_nonnulls(boolean_value, number_value, date_value, text_value) = 0;

-- A choice repeated in a multi-choice list is carried once, at its first place.
UPDATE pg_temp.cutover_element e
   SET refusal = 'duplicate'
  FROM (SELECT item_id, definition_pk, place,
               row_number() OVER (PARTITION BY item_id, definition_pk, option_pk
                                  ORDER BY place) AS nth
          FROM pg_temp.cutover_element
         WHERE source_type = 'multi_choice' AND option_pk IS NOT NULL AND refusal IS NULL) r
 WHERE e.item_id = r.item_id AND e.definition_pk = r.definition_pk AND e.place = r.place
   AND r.nth > 1;

-- What the rules do not carry, by item address and the surrogate key of the
-- definition: values of no definition of the scope, of a key outside the
-- name grammar of control_field.name, lists that are no list, the refused
-- elements, and the values of type that name no type (D12).
CREATE TEMPORARY TABLE cutover_refusal ON COMMIT DROP AS
    SELECT s.scope_id, s.number, NULL::bigint AS definition_pk, 'no definition' AS reason
      FROM pg_temp.cutover_source s WHERE s.definition_pk IS NULL
    UNION ALL
    SELECT s.scope_id, s.number, s.definition_pk, 'key outside grammar'
      FROM pg_temp.cutover_source s
     WHERE s.definition_pk IS NOT NULL AND NOT s.is_type AND NOT s.in_grammar
    UNION ALL
    SELECT s.scope_id, s.number, s.definition_pk, 'not of its type'
      FROM pg_temp.cutover_source s
     WHERE s.definition_pk IS NOT NULL AND NOT s.is_type AND s.in_grammar
       AND s.source_type IN ('multi_choice', 'text_list') AND jsonb_typeof(s.value) <> 'array'
    UNION ALL
    SELECT c.scope_id, c.number, e.definition_pk, e.refusal
      FROM pg_temp.cutover_element e JOIN pg_temp.cutover_item c ON c.old_id = e.item_id
     WHERE e.refusal IS NOT NULL
    UNION ALL
    SELECT c.scope_id, c.number, t.definition_pk, t.refusal
      FROM pg_temp.cutover_item_type_value t JOIN pg_temp.cutover_item c ON c.old_id = t.item_id
     WHERE t.refusal IS NOT NULL;

-- The carried elements, each with its field in the version of its item and
-- its place among the carried elements of its list.
CREATE TEMPORARY TABLE cutover_carried ON COMMIT DROP AS
    SELECT e.item_id, f.control_field_id, f.name AS field_name, f.type AS value_type,
           f.enumeration_id, f.many, e.boolean_value, e.number_value, e.date_value,
           e.text_value, vm.value_id AS choice_value_id, vm.ordinal AS choice_ordinal,
           vm.value AS choice_text,
           (row_number() OVER (PARTITION BY e.item_id, e.definition_pk ORDER BY e.place) - 1)::integer
               AS ordinal
      FROM pg_temp.cutover_element e
      JOIN pg_temp.cutover_field f ON f.version_id = e.version_id
                                  AND f.definition_pk = e.definition_pk
      LEFT JOIN pg_temp.cutover_value_map vm ON vm.version_id = e.version_id
                                            AND vm.option_pk = e.option_pk
     WHERE e.refusal IS NULL;

-- The empty lists: a value of a multi_choice or text_list that is an array
-- without element is a value, the empty list, and is carried as one (D14).
CREATE TEMPORARY TABLE cutover_empty_list ON COMMIT DROP AS
    SELECT s.item_id, f.control_field_id, f.name AS field_name, f.type AS value_type
      FROM pg_temp.cutover_source s
      JOIN pg_temp.cutover_field f ON f.version_id = s.version_id
                                  AND f.definition_pk = s.definition_pk
     WHERE s.definition_pk IS NOT NULL AND NOT s.is_type AND s.in_grammar
       AND s.source_type IN ('multi_choice', 'text_list') AND jsonb_typeof(s.value) = 'array'
       AND jsonb_array_length(s.value) = 0;
$step$),

-- 2.9 The values of a draft go to its workspace, by field name, in the form a
--     call writes them, an empty list as []; a draft gets no act (D7).
(9, $step$
INSERT INTO worklist.item_draft_fields (tenant_id, scope_id, item_id, document)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), c.scope_id, c.new_id,
       jsonb_object_agg(f.field_name, f.wire ORDER BY f.field_name)
  FROM (SELECT k.item_id, k.field_name,
               CASE WHEN bool_or(k.many) THEN jsonb_agg(k.wire ORDER BY k.ordinal)
                    ELSE (array_agg(k.wire))[1]
               END AS wire
          FROM (SELECT x.item_id, x.field_name, x.many, x.ordinal,
                       CASE x.value_type
                           WHEN 'boolean' THEN to_jsonb(x.boolean_value)
                           WHEN 'number'  THEN to_jsonb(x.number_value)
                           WHEN 'date'    THEN to_jsonb(x.date_value::text)
                           WHEN 'choice'  THEN to_jsonb(x.choice_text)
                           ELSE to_jsonb(x.text_value)
                       END AS wire
                  FROM pg_temp.cutover_carried x) k
         GROUP BY k.item_id, k.field_name
        UNION ALL
        SELECT el.item_id, el.field_name, '[]'::jsonb
          FROM pg_temp.cutover_empty_list el) f
  JOIN pg_temp.cutover_item c ON c.old_id = f.item_id
 WHERE c.phase = 'draft'
 GROUP BY c.scope_id, c.new_id;
$step$),

-- 2.10 One act import per item outside draft that holds in the stock a value
--      of a carried definition, even where every such value is refused and
--      the act writes none; its values and lists, the empty ones included,
--      and the projections (D6, D8, D14).
(10, $step$
INSERT INTO worklist.item_act (tenant_id, scope_id, item_id, kind, actor_subject, path, at)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), c.scope_id, c.new_id, 'import',
       (SELECT r.actor FROM pg_temp.cutover_copy_run r), 'import',
       (SELECT at FROM pg_temp.cutover_tenant)
  FROM pg_temp.cutover_item c
 WHERE c.phase <> 'draft'
   AND EXISTS (SELECT 1 FROM pg_temp.cutover_source s
                 JOIN pg_temp.cutover_definition d ON d.pk = s.definition_pk
                WHERE s.item_id = c.old_id AND d.carried)
 ORDER BY c.scope_id, c.number;

CREATE TEMPORARY TABLE cutover_act ON COMMIT DROP AS
    SELECT c.old_id AS item_id, c.new_id, c.number, v.item_type_id, a.id AS act_id
      FROM pg_temp.cutover_item c
      JOIN worklist.item_act a ON a.item_id = c.new_id
      JOIN pg_temp.cutover_version v ON v.scope_id = c.scope_id AND v.type_name = c.type_name;

INSERT INTO worklist.field_value (tenant_id, scope_id, act_id, control_field_id, value_type,
                                  enumeration_id, boolean_value, number_value, date_value,
                                  text_value, choice_value_id)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), c.scope_id, a.act_id, x.control_field_id,
       x.value_type, x.enumeration_id, x.boolean_value, x.number_value, x.date_value,
       x.text_value, x.choice_value_id
  FROM pg_temp.cutover_carried x
  JOIN pg_temp.cutover_act a ON a.item_id = x.item_id
  JOIN pg_temp.cutover_item c ON c.old_id = x.item_id
 WHERE NOT x.many
 ORDER BY a.act_id, x.control_field_id;

INSERT INTO worklist.item_field_value (tenant_id, scope_id, item_id, control_field_id,
                                       field_value_id, act_id, boolean_value, number_value,
                                       date_value, text_value, choice_value_id, item_type_id,
                                       item_number, field_name, choice_ordinal)
SELECT v.tenant_id, v.scope_id, a.new_id, v.control_field_id, v.id, v.act_id, v.boolean_value,
       v.number_value, v.date_value, v.text_value, v.choice_value_id, a.item_type_id, a.number,
       x.field_name, x.choice_ordinal
  FROM worklist.field_value v
  JOIN pg_temp.cutover_act a ON a.act_id = v.act_id
  JOIN pg_temp.cutover_carried x ON x.item_id = a.item_id
                                AND x.control_field_id = v.control_field_id
 WHERE v.tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant)
 ORDER BY v.id;

INSERT INTO worklist.item_field_list (tenant_id, scope_id, act_id, control_field_id, value_type)
SELECT l.tenant_id, l.scope_id, l.act_id, l.control_field_id, l.value_type
  FROM (SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant) AS tenant_id, c.scope_id,
               a.act_id, x.control_field_id, x.value_type
          FROM pg_temp.cutover_carried x
          JOIN pg_temp.cutover_act a ON a.item_id = x.item_id
          JOIN pg_temp.cutover_item c ON c.old_id = x.item_id
         WHERE x.many
        UNION
        SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), c.scope_id, a.act_id,
               el.control_field_id, el.value_type
          FROM pg_temp.cutover_empty_list el
          JOIN pg_temp.cutover_act a ON a.item_id = el.item_id
          JOIN pg_temp.cutover_item c ON c.old_id = el.item_id) l
 ORDER BY l.act_id, l.control_field_id;

INSERT INTO worklist.item_field_list_element (tenant_id, scope_id, field_list_id,
                                              control_field_id, ordinal, value_type,
                                              enumeration_id, boolean_value, number_value,
                                              date_value, text_value, choice_value_id)
SELECT l.tenant_id, l.scope_id, l.id, l.control_field_id, x.ordinal, x.value_type,
       x.enumeration_id, x.boolean_value, x.number_value, x.date_value, x.text_value,
       x.choice_value_id
  FROM worklist.item_field_list l
  JOIN pg_temp.cutover_act a ON a.act_id = l.act_id
  JOIN pg_temp.cutover_carried x ON x.item_id = a.item_id
                                AND x.control_field_id = l.control_field_id
 WHERE l.tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant)
 ORDER BY l.id, x.ordinal;

INSERT INTO worklist.item_field_member (tenant_id, scope_id, item_id, control_field_id,
                                        field_list_id, ordinal, value_type, boolean_value,
                                        number_value, date_value, text_value, choice_value_id,
                                        item_type_id, item_number, field_name)
SELECT el.tenant_id, el.scope_id, a.new_id, el.control_field_id, el.field_list_id, el.ordinal,
       el.value_type, el.boolean_value, el.number_value, el.date_value, el.text_value,
       el.choice_value_id, a.item_type_id, a.number, f.name
  FROM worklist.item_field_list_element el
  JOIN worklist.item_field_list l ON l.id = el.field_list_id
  JOIN pg_temp.cutover_act a ON a.act_id = l.act_id
  JOIN worklist.control_field f ON f.id = el.control_field_id
 WHERE el.tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant)
 ORDER BY el.id;
$step$),

-- 2.11 The report of this tenant: rows of the store line per table, counts
--      per rule and per refusal, every refused value, every withdrawn
--      definition, every definition outside the name grammar, and the
--      withdrawn and the refused options of the carried definitions
--      (DEC-0051). An option of a definition the copy does not carry is not
--      reported one by one: the definition stands in the report itself.
(11, $step$
INSERT INTO pg_temp.cutover_copy_report (tenant_id, section, subject, amount)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), 'table new', t.name, t.amount
  FROM (VALUES
    ('control_field',           (SELECT count(*) FROM worklist.control_field)),
    ('enumeration',             (SELECT count(*) FROM worklist.enumeration)),
    ('enumeration_value',       (SELECT count(*) FROM worklist.enumeration_value)),
    ('field_value',             (SELECT count(*) FROM worklist.field_value)),
    ('idempotency_key',         (SELECT count(*) FROM worklist.idempotency_key)),
    ('item',                    (SELECT count(*) FROM worklist.item)),
    ('item_act',                (SELECT count(*) FROM worklist.item_act)),
    ('item_addendum',           (SELECT count(*) FROM worklist.item_addendum)),
    ('item_criterion',          (SELECT count(*) FROM worklist.item_criterion)),
    ('item_draft_fields',       (SELECT count(*) FROM worklist.item_draft_fields)),
    ('item_field_list',         (SELECT count(*) FROM worklist.item_field_list)),
    ('item_field_list_element', (SELECT count(*) FROM worklist.item_field_list_element)),
    ('item_field_member',       (SELECT count(*) FROM worklist.item_field_member)),
    ('item_field_value',        (SELECT count(*) FROM worklist.item_field_value)),
    ('item_fulfilment',         (SELECT count(*) FROM worklist.item_fulfilment)),
    ('item_reference',          (SELECT count(*) FROM worklist.item_reference)),
    ('item_relation',           (SELECT count(*) FROM worklist.item_relation)),
    ('item_status',             (SELECT count(*) FROM worklist.item_status)),
    ('item_tag',                (SELECT count(*) FROM worklist.item_tag)),
    ('item_type',               (SELECT count(*) FROM worklist.item_type)),
    ('item_type_act',           (SELECT count(*) FROM worklist.item_type_act)),
    ('iteration',               (SELECT count(*) FROM worklist.iteration)),
    ('iteration_membership',    (SELECT count(*) FROM worklist.iteration_membership)),
    ('milestone',               (SELECT count(*) FROM worklist.milestone)),
    ('number_space',            (SELECT count(*) FROM worklist.number_space)),
    ('relation_type',           (SELECT count(*) FROM worklist.relation_type)),
    ('scope_setting',           (SELECT count(*) FROM worklist.scope_setting)),
    ('scope_usage',             (SELECT count(*) FROM worklist.scope_usage)),
    ('selector',                (SELECT count(*) FROM worklist.selector)),
    ('type_schema_version',     (SELECT count(*) FROM worklist.type_schema_version)),
    ('view_preference',         (SELECT count(*) FROM worklist.view_preference)),
    ('workstream',              (SELECT count(*) FROM worklist.workstream))
  ) AS t (name, amount);

INSERT INTO pg_temp.cutover_copy_report (tenant_id, section, subject, amount)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), 'rule', r.name, r.amount
  FROM (VALUES
    ('D4 same',
        (SELECT coalesce(sum(amount), 0) FROM pg_temp.cutover_copy_report
          WHERE tenant_id = (SELECT tenant_id FROM pg_temp.cutover_tenant)
            AND section = 'table old'
            AND subject NOT IN ('attribute_definition', 'attribute_option', 'idempotency_key'))),
    ('D4 mapped',
        (SELECT count(*) FROM pg_temp.cutover_map_selector)
        + (SELECT count(*) FROM pg_temp.cutover_map_status)
        + (SELECT count(*) FROM pg_temp.cutover_map_relation_type)
        + (SELECT count(*) FROM pg_temp.cutover_item)
        + (SELECT count(*) FROM pg_temp.cutover_definition)
        + (SELECT count(*) FROM pg_temp.cutover_option)),
    ('D5 item type',          (SELECT count(*) FROM pg_temp.cutover_version)),
    ('D5 control field',      (SELECT count(*) FROM pg_temp.cutover_field)),
    ('D5 withdrawn carried',
        (SELECT count(*) FROM pg_temp.cutover_definition WHERE status = 'withdrawn' AND carried)),
    ('D5 withdrawn not carried',
        (SELECT count(*) FROM pg_temp.cutover_definition
          WHERE status = 'withdrawn' AND NOT carried AND NOT is_type AND in_grammar)),
    ('D6 item act',           (SELECT count(*) FROM pg_temp.cutover_act)),
    ('D6 item type act',      (SELECT count(*) FROM pg_temp.cutover_version)),
    ('D7 draft',
        (SELECT count(DISTINCT v.item_id)
           FROM (SELECT x.item_id FROM pg_temp.cutover_carried x
                 UNION SELECT el.item_id FROM pg_temp.cutover_empty_list el) v
           JOIN pg_temp.cutover_item c ON c.old_id = v.item_id WHERE c.phase = 'draft')),
    ('D8 closed with act',
        (SELECT count(*) FROM pg_temp.cutover_act a
           JOIN pg_temp.cutover_item c ON c.old_id = a.item_id WHERE c.phase = 'closed')),
    ('D9 idempotency key not carried',
        (SELECT count(*) FROM worklist_legacy.idempotency_key)),
    ('D12 type taken as item',
        (SELECT count(*) FROM pg_temp.cutover_item_type_value WHERE refusal IS NOT NULL)),
    ('D14 boolean',        (SELECT count(*) FROM pg_temp.cutover_element WHERE refusal IS NULL AND source_type = 'boolean')),
    ('D14 choice',         (SELECT count(*) FROM pg_temp.cutover_element WHERE refusal IS NULL AND source_type = 'choice')),
    ('D14 date',           (SELECT count(*) FROM pg_temp.cutover_element WHERE refusal IS NULL AND source_type = 'date')),
    ('D14 item_reference', (SELECT count(*) FROM pg_temp.cutover_element WHERE refusal IS NULL AND source_type = 'item_reference')),
    ('D14 multi_choice',   (SELECT count(*) FROM pg_temp.cutover_element WHERE refusal IS NULL AND source_type = 'multi_choice')),
    ('D14 number',         (SELECT count(*) FROM pg_temp.cutover_element WHERE refusal IS NULL AND source_type = 'number')),
    ('D14 text',           (SELECT count(*) FROM pg_temp.cutover_element WHERE refusal IS NULL AND source_type = 'text')),
    ('D14 text_list',      (SELECT count(*) FROM pg_temp.cutover_element WHERE refusal IS NULL AND source_type = 'text_list')),
    ('D14 empty list',     (SELECT count(*) FROM pg_temp.cutover_empty_list)),
    ('D15',                (SELECT count(*) FROM pg_temp.cutover_element WHERE refusal IS NULL AND completed))
  ) AS r (name, amount);

-- Measured from the rename, when the service stopped taking calls, and not
-- from this run, which comes later (D9, D16).
INSERT INTO pg_temp.cutover_copy_report (tenant_id, section, subject, amount)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), 'idempotency key younger than 24 hours',
       'idempotency_key', count(*)
  FROM worklist_legacy.idempotency_key k
 WHERE k.first_seen_at > (SELECT r.renamed_at FROM pg_temp.cutover_copy_run r) - interval '24 hours';

INSERT INTO pg_temp.cutover_copy_report (tenant_id, section, subject, amount)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), 'refusals', f.reason, count(*)
  FROM pg_temp.cutover_refusal f
 GROUP BY f.reason
 ORDER BY f.reason;

INSERT INTO pg_temp.cutover_copy_report (tenant_id, section, subject, amount)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), 'refused value ' || f.reason,
       format('worklist://%s/item/%s definition %s', f.scope_id, f.number,
              coalesce(f.definition_pk::text, 'none')),
       count(*)
  FROM pg_temp.cutover_refusal f
 GROUP BY f.reason, f.scope_id, f.number, f.definition_pk
 ORDER BY f.reason, f.scope_id, f.number, f.definition_pk;

INSERT INTO pg_temp.cutover_copy_report (tenant_id, section, subject, amount)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant),
       CASE WHEN d.carried THEN 'withdrawn definition carried'
            ELSE 'withdrawn definition not carried' END,
       format('definition %s', d.pk),
       (SELECT count(*) FROM worklist_legacy.item i
         WHERE i.scope_id = d.scope_id AND i.attributes ? d.pk::text)
  FROM pg_temp.cutover_definition d
 WHERE d.status = 'withdrawn' AND NOT d.is_type AND d.in_grammar
 ORDER BY d.pk;

INSERT INTO pg_temp.cutover_copy_report (tenant_id, section, subject, amount)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant), 'definition not carried key outside grammar',
       format('definition %s', d.pk), 1
  FROM pg_temp.cutover_definition d
 WHERE NOT d.in_grammar
 ORDER BY d.pk;

INSERT INTO pg_temp.cutover_copy_report (tenant_id, section, subject, amount)
SELECT (SELECT tenant_id FROM pg_temp.cutover_tenant),
       CASE WHEN o.refusal IS NULL THEN 'withdrawn option carried'
            ELSE 'option not carried ' || o.refusal END,
       format('definition %s option %s', o.definition_pk, o.pk), 1
  FROM pg_temp.cutover_option o
  JOIN pg_temp.cutover_definition d ON d.pk = o.definition_pk
 WHERE d.carried AND (o.refusal IS NOT NULL OR o.status = 'withdrawn')
 ORDER BY o.definition_pk, o.pk;
$step$);

COMMIT;

-- The head of the report: when the run started, in UTC, and who runs it.
SELECT 'cutover copy', 'run', 'head', 'started',
       to_char(r.started_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')
  FROM pg_temp.cutover_copy_run r;
SELECT 'cutover copy', 'run', 'head', 'actor', r.actor FROM pg_temp.cutover_copy_run r;

-- ---------------------------------------------------------------------------
-- 3. The loop over the tenants, by psql: per tenant its transaction, which
--    binds the tenant and fixes the search path before any step, the steps,
--    the commit, and the report of the tenant.
-- ---------------------------------------------------------------------------
SELECT q.statement
  FROM (
    SELECT t.tenant_id, 0 AS phase, 0 AS step, 'BEGIN' AS statement
      FROM worklist_cutover.cutover_tenant t
    UNION ALL
    SELECT t.tenant_id, 1, 0, format('SET LOCAL app.tenant_id = %L', t.tenant_id)
      FROM worklist_cutover.cutover_tenant t
    UNION ALL
    SELECT t.tenant_id, 1, 1, 'SET LOCAL search_path = pg_catalog, pg_temp'
      FROM worklist_cutover.cutover_tenant t
    UNION ALL
    SELECT t.tenant_id, 2, s.step, s.statement
      FROM worklist_cutover.cutover_tenant t CROSS JOIN pg_temp.cutover_copy_step s
    UNION ALL
    SELECT t.tenant_id, 3, 0, 'COMMIT'
      FROM worklist_cutover.cutover_tenant t
    UNION ALL
    SELECT t.tenant_id, 4, 0, format(
        'SELECT ''cutover copy'', r.tenant_id, r.section, r.subject, r.amount '
        'FROM pg_temp.cutover_copy_report r WHERE r.tenant_id = %L ORDER BY r.ordinal',
        t.tenant_id)
      FROM worklist_cutover.cutover_tenant t
  ) q
 ORDER BY q.tenant_id, q.phase, q.step
\gexec

-- ---------------------------------------------------------------------------
-- 4. The report of the run: every entry summed over the tenants.
-- ---------------------------------------------------------------------------
SELECT 'cutover copy', 'run', r.section, r.subject, sum(r.amount)
  FROM pg_temp.cutover_copy_report r
 GROUP BY r.section, r.subject
 ORDER BY min(r.ordinal);
SELECT 'cutover copy', 'run', 'tenants copied', 'cutover_tenant',
       count(DISTINCT r.tenant_id)
  FROM pg_temp.cutover_copy_report r;
