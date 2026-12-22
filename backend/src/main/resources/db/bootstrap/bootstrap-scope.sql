-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- bootstrap-scope.sql — declare a scope so the service can be used in it.
--
-- WHY THIS FILE EXISTS AND IS NOT A MIGRATION
--
-- A scope arrives with nothing declared: no settings, no selectors, no
-- statuses, no item types, no relation types. Every write verb refuses against
-- such a scope, and correctly so -- a vocabulary is declared deliberately and
-- never minted by first use.
--
-- Each of those declarations is an act of the service today: the
-- administration surface (`/api/<scope>/admin`) opens the settings and
-- declares statuses, relation types, workstreams and usages; the item
-- collection declares an item type (`type_declare`), defines a version of its
-- schema (`define`) and puts it in force (`activate`, the act of a person),
-- over REST and MCP under `worklist.schema.manage`. Each of them needs a
-- caller holding the permission, in a scope the service can already resolve.
--
-- So this file is the bootstrap path, and it is named as one: it opens a scope
-- before there is anyone to call those acts, with the vocabulary a scope of
-- this deployment starts from. It is NOT a fallback and must not become one;
-- a scope that has a caller with the permissions is modelled through the
-- surface.
--
-- It lives OUTSIDE `db/migration` on purpose. Flyway collects everything
-- under its migration path, and a bootstrap that ran as a migration would run
-- for every scope of every deployment, including scopes belonging to somebody
-- else.
--
-- IT CARRIES NO INSTANCE VALUES. Scope and tenant are psql variables. This
-- repository is public and a scope identifier is a deployment fact.
--
--   psql -v scope_id=... -v tenant_id=... -f bootstrap-scope.sql
--
-- IT WILL NOT RUN WITHOUT A BOUND TENANCY AXIS. `app.tenant_id` is a
-- transaction-local setting and nothing here sets it: the script cannot know
-- which axis it is being run under, and a value it chose for itself would
-- defeat the point of the setting. Bind it in the same session, ahead of the
-- file:
--
--   { echo "SET app.tenant_id = '<uuid>';"; cat bootstrap-scope.sql; } | psql ...
--
-- Run without it, the first insert is refused with
--
--   ERROR: new row violates row-level security policy for table "scope_setting"
--
-- and that refusal is the isolation working rather than a misconfiguration.
-- The store line sets FORCE ROW LEVEL SECURITY, which binds the OWNER as well, precisely
-- so a later DML statement cannot quietly write across the tenant boundary.
-- The migrator owns the schema and is bound like everyone else.
--
-- Run it as the MIGRATOR role, not as the service role. The service role
-- holds the grants the store line writes out per table, and they are cut to
-- what the service does: SELECT and INSERT alone on the tables of the item
-- types, their schema versions, enumerations and control fields (V3), with
-- UPDATE of `state`, `activated_at` and `left_force_at` of a version, which
-- `activate` moves, and of `item_type.created_at`, which serves the lock of a
-- type and is never written. This script inserts a version in force directly,
-- without the act of a person that `activate` is, and writes the vocabulary of
-- V2 past the surface that checks it; that is the migrator's to do, and the
-- service role is not the role for it.
--
-- IDEMPOTENT. Every insert carries ON CONFLICT DO NOTHING, so a second run
-- changes nothing and fails nowhere. A bootstrap that cannot be repeated gets
-- taken apart by hand the second time. A conflict clause only fires on a
-- unique key, and `item_status` and `relation_type` have none on the name:
-- their inserts are therefore guarded by NOT EXISTS on the name, which is
-- what keeps a repeat from declaring every status and relation type twice.
--
-- REFERENCES BY KEY, NOT BY UUID. A support row carries no uuid: a counter
-- names its selector by the target's surrogate `pk`, a schema version its
-- item type and a control field its version by their `id`, and the statements
-- below join on them. From outside, the vocabulary rows are named by what
-- always named them: token and name.
--
-- THE TIMESTAMPS THE SERVICE WRITES are written here too: `updated_at` of the
-- settings and the workstream is the conflict token the service stamps from
-- its clock, and the store gives it no default.
--
-- WHAT IT DELIBERATELY DOES NOT DO
--
--   It does not create the scope. The scope lives in the platform's own table
--   and is resolved through the read contract; a row written here against an
--   identifier the contract does not carry would be invisible to the service
--   while looking perfectly healthy in the store.
--
--   It declares no milestone other than the three markers. A goal milestone
--   is planning work and belongs to a verb.
--
--   It declares no options for `component`. See the block.
-- ===========================================================================

\set ON_ERROR_STOP on

\if :{?scope_id}
\else
\echo 'FATAL: -v scope_id=<uuid> is required'
\quit 1
\endif

\if :{?tenant_id}
\else
\echo 'FATAL: -v tenant_id=<uuid> is required'
\quit 1
\endif

BEGIN;

-- ---------------------------------------------------------------------------
-- The scope settings row, and the four views with it.
--
-- Creating this row is what opens the scope: the service seeds the four
-- selectors — `item`, `iteration`, `milestone`, `workstream` — as part of the
-- same act. They are the classes of thing this service reasons about, they
-- are fixed by the platform, and they are not the estate's own vocabulary.
-- What an item is ABOUT is its item type further down, never a selector.
--
-- The four cardinality thresholds are NOT NULL with no default, so they are
-- stated here rather than inherited. The values are the predecessor's ratified
-- limits: at most five planned iterations with a warning from three, at most
-- fifteen memberships per iteration with a warning from ten.
--
-- `default_columns` stays empty. It is a display preference and an empty list
-- is a legitimate value; guessing a column set here would put a presentation
-- decision into a bootstrap.
-- ---------------------------------------------------------------------------
INSERT INTO worklist.scope_setting
    (tenant_id, scope_id,
     max_planned_iterations, warn_planned_iterations,
     max_memberships_per_iteration, warn_memberships_per_iteration,
     default_columns, updated_at)
VALUES
    (:'tenant_id', :'scope_id', 5, 3, 15, 10, '{}', now())
ON CONFLICT DO NOTHING;

INSERT INTO worklist.selector (tenant_id, scope_id, token)
VALUES
    (:'tenant_id', :'scope_id', 'item'),
    (:'tenant_id', :'scope_id', 'iteration'),
    (:'tenant_id', :'scope_id', 'milestone'),
    (:'tenant_id', :'scope_id', 'workstream')
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------------
-- The default workstream.
--
-- Ratified 2026-09-08: the fourth view. Every scope opens with a default
-- workstream that catches everything not explicitly filed elsewhere; its
-- identity is fixed by the `is_default` flag and only its description is
-- settable. Number 1 is reserved for it, and the workstream counter is
-- advanced to match below, once it is open.
--
-- No milestone counter is opened here for the default workstream: the
-- milestone counter is scope-wide and belongs to no workstream, and it opens
-- with the other counters below.
-- ---------------------------------------------------------------------------
INSERT INTO worklist.workstream
    (tenant_id, scope_id, number, token, description, is_default, updated_at)
VALUES
    (:'tenant_id', :'scope_id', 1, 'default',
     'The default workstream. Everything that names no other lands here; '
        || 'its identity is fixed and only the description is settable.',
     true, now())
ON CONFLICT DO NOTHING;


-- The counters, one per view.
--
-- A view is open in a scope when its counter is there: the service finds a
-- counter by (tenant, scope, view) and reads nothing else to decide whether
-- an address under the view resolves. `SelectorRegistry.open` opens the
-- counter alongside the selector row — a scope opened through the verb
-- surface therefore always has one — but this bootstrap seeds the selectors
-- directly through DML, so the counter rows have to be seeded here too. The
-- counter names its view and its selector both; the trigger of the counter
-- would fill either one left out.
--
-- All four open at zero, which is what the store carries for a scope with
-- nothing in it yet.
INSERT INTO worklist.number_space
    (tenant_id, scope_id, selector_pk, view, high_water_mark)
SELECT :'tenant_id', :'scope_id', s.pk, s.token, 0
FROM worklist.selector s
WHERE s.tenant_id = :'tenant_id'
  AND s.scope_id  = :'scope_id'
ON CONFLICT DO NOTHING;

-- Advance the workstream counter past the default workstream's number 1, so
-- the next declare allocates 2 rather than colliding at 1. After the insert
-- above, and not before it: an update ahead of the counter it moves matches
-- nothing and moves nothing.
UPDATE worklist.number_space
SET high_water_mark = GREATEST(high_water_mark, 1)
WHERE tenant_id = :'tenant_id'
  AND scope_id  = :'scope_id'
  AND view      = 'workstream';

-- ---------------------------------------------------------------------------
-- The status vocabulary, and its four predicates.
--
-- A status is a declared value carrying platform-readable properties, which is
-- why it is its own table and not a control field: the platform computes over
-- `actionable`, `in_progress`, `closed` and `successful`, and over nothing
-- else.
--
-- FIVE VALUES, NOT SIX. The predecessor's vocabulary is `new`, `open`,
-- `planned`, `done`, `dropped`, `obsolete`. `planned` is absent here on
-- purpose: it means "in an iteration", and that is derived from the membership
-- rather than stored. A stored `planned` would be a second authority over the
-- same question, and the two would drift.
--
-- `successful` separates the two closed values that look alike from outside:
-- `done` is work carried out, `dropped` and `obsolete` are work that will not
-- be. `obsolete` exists so an agent can terminate stock without claiming
-- execution, and no agent ever writes `done`.
--
-- `rank` is the display order, not a ranking of importance.
-- ---------------------------------------------------------------------------
INSERT INTO worklist.item_status
    (tenant_id, scope_id, name, description, rank,
     actionable, in_progress, closed, successful)
SELECT :'tenant_id', :'scope_id', v.name, v.description, v.rank,
       v.actionable, v.in_progress, v.closed, v.successful
  FROM (VALUES
    ('new',
     'Roher Eingang: aufgenommen, aber noch nicht charakterisiert.',
     10, false, false, false, false),
    ('open',
     'Charakterisierte Arbeit, die noch niemand angefangen hat.',
     20, true, false, false, false),
    ('done',
     'Ausgefuehrt. Eine Aussage ueber Ausfuehrung, die nur ein Mensch trifft.',
     30, false, false, true, true),
    ('dropped',
     'Verworfen: die Arbeit wird nicht gemacht.',
     40, false, false, true, false),
    ('obsolete',
     'Gegenstandslos: die Arbeit trifft nicht mehr zu.',
     50, false, false, true, false)
  ) AS v(name, description, rank, actionable, in_progress, closed, successful)
 WHERE NOT EXISTS (
       SELECT 1 FROM worklist.item_status x
        WHERE x.tenant_id = :'tenant_id' AND x.scope_id = :'scope_id'
          AND x.name = v.name)
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------------
-- The item types, and the first version of the schema of each.
--
-- The kind of work an item is is its item type, a declared vocabulary of the
-- scope: feature, bugfix, chore, test and doc. Each type carries version 1 of
-- its schema, in force from this script on, with the same four control
-- fields, each optional: `cluster`, the strategic placement, whose rank
-- carries the weighting; `priority`, advisory on every type; `size`, a rough
-- estimate; and `component`, which parts an item concerns, a list of texts.
-- A fifth field later is a new version of a schema, put in force by
-- `activate`, and not a migration.
--
-- Each version written here is marked `seed` (V6): a provisioning wrote it,
-- not a `define`. No act is written for a type or a version here, in
-- `item_type_act` or anywhere: no caller acts, and an act carries the actor
-- the service derived from a call. The first act a call writes on such a type
-- later takes the first place of its sequence.
--
-- A field name is what a caller writes under `fields.values`; names are
-- English because everything outside the session material is.
--
-- `component` was called `Scope` in the predecessor and is renamed here:
-- the item already carries a `scope_id` as its tenancy axis. Its values are
-- an open vocabulary, lowercase tokens, so it is a list of texts and no
-- choice: declaring a closed set here would guess the list or freeze it at
-- the moment of least knowledge.
--
-- Idempotent like the rest: every row stands on a unique key, and a repeat
-- meets it and inserts nothing.
-- ---------------------------------------------------------------------------
INSERT INTO worklist.item_type (tenant_id, scope_id, name, created_at)
SELECT :'tenant_id', :'scope_id', v.name, now()
  FROM (VALUES ('feature'), ('bugfix'), ('chore'), ('test'), ('doc')) AS v(name)
ON CONFLICT DO NOTHING;

INSERT INTO worklist.type_schema_version
    (tenant_id, scope_id, item_type_id, version, state, activated_at, created_at, seed)
SELECT :'tenant_id', :'scope_id', t.id, 1, 'active', now(), now(), true
  FROM worklist.item_type t
 WHERE t.tenant_id = :'tenant_id' AND t.scope_id = :'scope_id'
   AND t.name IN ('feature', 'bugfix', 'chore', 'test', 'doc')
ON CONFLICT DO NOTHING;

-- The three enumerations of every version 1: cluster in the predecessor's
-- strategic order, which was configuration in its code and is data in the
-- scope here; priority, where P1 is absolute; size.
INSERT INTO worklist.enumeration (tenant_id, scope_id, definition_version_id, name)
SELECT :'tenant_id', :'scope_id', v.id, e.name
  FROM worklist.type_schema_version v
  JOIN worklist.item_type t ON t.tenant_id = v.tenant_id AND t.id = v.item_type_id
  JOIN (VALUES ('cluster'), ('priority'), ('size')) AS e(name) ON true
 WHERE v.tenant_id = :'tenant_id' AND v.scope_id = :'scope_id' AND v.version = 1
   AND t.name IN ('feature', 'bugfix', 'chore', 'test', 'doc')
ON CONFLICT DO NOTHING;

INSERT INTO worklist.enumeration_value (tenant_id, scope_id, enumeration_id, value, ordinal)
SELECT :'tenant_id', :'scope_id', e.id, o.value, o.ordinal
  FROM worklist.enumeration e
  JOIN worklist.type_schema_version v ON v.tenant_id = e.tenant_id
                                     AND v.id = e.definition_version_id
  JOIN worklist.item_type t ON t.tenant_id = v.tenant_id AND t.id = v.item_type_id
  JOIN (VALUES
        ('cluster',  'SEC',    1), ('cluster',  'BETA',   2), ('cluster',  'CORE',   3),
        ('cluster',  'DEPLOY', 4), ('cluster',  'CONN',   5), ('cluster',  'EE',     6),
        ('cluster',  'GTM',    7), ('cluster',  'HK',     8),
        ('priority', 'P1',     1), ('priority', 'P2',     2), ('priority', 'P3',     3),
        ('size',     'S',      1), ('size',     'M',      2), ('size',     'L',      3)
       ) AS o(enumeration, value, ordinal) ON o.enumeration = e.name
 WHERE e.tenant_id = :'tenant_id' AND e.scope_id = :'scope_id' AND v.version = 1
   AND t.name IN ('feature', 'bugfix', 'chore', 'test', 'doc')
ON CONFLICT DO NOTHING;

INSERT INTO worklist.control_field
    (tenant_id, scope_id, definition_version_id, name, type, enumeration_id, many, required)
SELECT :'tenant_id', :'scope_id', v.id, f.name, f.type, e.id, f.many, false
  FROM worklist.type_schema_version v
  JOIN worklist.item_type t ON t.tenant_id = v.tenant_id AND t.id = v.item_type_id
  JOIN (VALUES
        ('cluster',   'choice', 'cluster',  false, 1),
        ('priority',  'choice', 'priority', false, 2),
        ('size',      'choice', 'size',     false, 3),
        ('component', 'text',   NULL,       true,  4)
       ) AS f(name, type, enumeration, many, place) ON true
  LEFT JOIN worklist.enumeration e ON e.tenant_id = v.tenant_id
                                  AND e.definition_version_id = v.id
                                  AND e.name = f.enumeration
 WHERE v.tenant_id = :'tenant_id' AND v.scope_id = :'scope_id' AND v.version = 1
   AND t.name IN ('feature', 'bugfix', 'chore', 'test', 'doc')
 ORDER BY v.id, f.place
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------------
-- The relation types.
--
-- The predecessor recorded dependencies WITHOUT a type, deliberately: the
-- moment types exist, something has to interpret them. This model requires a
-- named type, and `blocks` is the property the readiness computation reads.
--
-- Two types. `depends_on`, blocking. That is the faithful reading of the
-- predecessor's `Deps` — "the target must be done first" — but it does name a
-- meaning the predecessor refused to name, and it is recorded here as such.
-- ---------------------------------------------------------------------------
INSERT INTO worklist.relation_type (tenant_id, scope_id, name, description, rank, blocks)
SELECT :'tenant_id', :'scope_id', 'depends_on',
       'Die Zeile haengt von der Zielzeile ab: das Ziel muss zuerst erledigt sein.',
       10, true
 WHERE NOT EXISTS (
       SELECT 1 FROM worklist.relation_type x
        WHERE x.tenant_id = :'tenant_id' AND x.scope_id = :'scope_id'
          AND x.name = 'depends_on')
ON CONFLICT DO NOTHING;

-- `duplicate_of`, the relation the platform reads (REA-0011 D18): setting it
-- closes the item that carries it, as closed and not successful, into the
-- target status the type names. The scope declares two such statuses,
-- `dropped` and `obsolete`, and the target is `obsolete`: a duplicate is work
-- that no longer applies, not work somebody decided against. Not blocking.
-- A scope this script ran on before the type existed gets it on the next
-- run, which the NOT EXISTS guard keeps a repeat of.
INSERT INTO worklist.relation_type
    (tenant_id, scope_id, name, description, rank, blocks, target_status_pk)
SELECT :'tenant_id', :'scope_id', 'duplicate_of',
       'Die Zeile ist ein Duplikat der Zielzeile und wird damit als gegenstandslos geschlossen.',
       20, false, s.pk
  FROM worklist.item_status s
 WHERE s.tenant_id = :'tenant_id' AND s.scope_id = :'scope_id' AND s.name = 'obsolete'
   AND NOT EXISTS (
       SELECT 1 FROM worklist.relation_type x
        WHERE x.tenant_id = :'tenant_id' AND x.scope_id = :'scope_id'
          AND x.name = 'duplicate_of')
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------------
-- What the scope uses (DEC-0037 C5).
--
-- `priority` and `severity`, so the scope keeps the two properties the
-- item's property core gave it. None of the optional predicates `reviewed`,
-- `approved` and `verified`: the status vocabulary above declares none of
-- them, and an item of this scope answers no value for them. A scope this
-- script ran on before the usage existed gets it on the next run; the key of
-- `scope_usage` keeps a repeat from declaring it twice.
-- ---------------------------------------------------------------------------
INSERT INTO worklist.scope_usage (tenant_id, scope_id, name)
VALUES
    (:'tenant_id', :'scope_id', 'priority'),
    (:'tenant_id', :'scope_id', 'severity')
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------------
-- No milestone markers.
--
-- The predecessor carried three markers for the absence of a milestone
-- (M?, M0, Mx) and the earlier bootstrap seeded them here as three
-- milestone rows with kind not_assessed / off_path / no_vision. REA-0007
-- §4 (ratified 2026-09-09) retracts them without a successor: "the
-- predecessor's three markers for the absence of a milestone all mean
-- the same thing and have no successor. A row carrying one arrives
-- without a milestone. No catch-all milestone is created: it would
-- reintroduce at a new location the ambiguity the planning layer
-- removes."
--
-- The CHECK constraint of the milestone (`kind IN ('milestone',
-- 'not_assessed', 'off_path', 'no_vision')`) still permits the three tokens for
-- compatibility with any existing row that still carries them; the
-- constants in `Milestone.java` stay for the same reason. Neither is
-- called by this bootstrap any more, and neither is issued by any verb
-- since MilestoneService.create refuses `kind` on the surface.
--
-- The milestone number_space is therefore left at 0. The service
-- allocates 1 at the first real milestone; nothing here reserves any
-- range.
-- ---------------------------------------------------------------------------

COMMIT;

-- ---------------------------------------------------------------------------
-- Read back what is actually there. A bootstrap that reports success without
-- showing its result is a bootstrap nobody checks.
-- ---------------------------------------------------------------------------
\echo ''
\echo '--- selectors ---'
SELECT token, status FROM worklist.selector
 WHERE tenant_id = :'tenant_id' AND scope_id = :'scope_id' ORDER BY token;

\echo '--- statuses ---'
SELECT name, actionable, in_progress, closed, successful FROM worklist.item_status
 WHERE tenant_id = :'tenant_id' AND scope_id = :'scope_id' ORDER BY rank;

\echo '--- item types ---'
SELECT t.name, v.version, v.state, count(f.id) AS fields
  FROM worklist.item_type t
  JOIN worklist.type_schema_version v ON v.tenant_id = t.tenant_id AND v.item_type_id = t.id
  LEFT JOIN worklist.control_field f ON f.tenant_id = v.tenant_id
                                    AND f.definition_version_id = v.id
 WHERE t.tenant_id = :'tenant_id' AND t.scope_id = :'scope_id'
 GROUP BY t.name, v.version, v.state ORDER BY t.name, v.version;

\echo '--- relation types ---'
SELECT name, blocks FROM worklist.relation_type
 WHERE tenant_id = :'tenant_id' AND scope_id = :'scope_id' ORDER BY rank;

\echo '--- usages ---'
SELECT name FROM worklist.scope_usage
 WHERE tenant_id = :'tenant_id' AND scope_id = :'scope_id' ORDER BY name;

\echo '--- milestones ---'
SELECT number, kind, title FROM worklist.milestone
 WHERE tenant_id = :'tenant_id' AND scope_id = :'scope_id' ORDER BY number;

\echo '--- counters ---'
SELECT view, high_water_mark FROM worklist.number_space
 WHERE tenant_id = :'tenant_id' AND scope_id = :'scope_id' ORDER BY view;
