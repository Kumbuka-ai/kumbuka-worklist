-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The last file of database.after: rows of both tenants in every tenant-bound
-- table of the schema worklist, so that the database probes tell a policy
-- apart from an empty table. The scopes were opened before this file by the
-- service's own bootstrap script (probe/open/*.sql, written by the build), which
-- laid down the settings, views, number spaces, default workstream, statuses,
-- item types with their schema versions, relation types and usages of each
-- scope; this file adds what only work in a scope leaves behind: items of the
-- type feature, the first act of the first with its values, their projections,
-- a draft with its workspace, and an act on the schema of a type. Tenant A's
-- rows stand in its scope seed-worklist, tenant B's in other-worklist, where
-- item 1 is the object addresses.invisible names and no member of tenant A
-- sees.
--
-- Written as the superuser, which no policy binds, so that the rows of both
-- tenants land in one file. The number spaces are moved past every number laid
-- down here, as the service's allocation would have left them.

BEGIN;
CREATE TEMPORARY TABLE seed_scope (tenant_id uuid, scope_id uuid, author text) ON COMMIT DROP;
INSERT INTO seed_scope VALUES
    ('{tenant.a}', '5c0be000-0000-4000-8000-00000000a003', '{subject.writer}'),
    ('{tenant.b}', '5c0be000-0000-4000-8000-00000000b001', '{subject.other}');

INSERT INTO worklist.item (tenant_id, scope_id, number, title, status_pk, workstream_number, creator,
                           changed_at, phase, item_type_id, type_schema_version_id)
SELECT s.tenant_id, s.scope_id, n.number, n.title, st.pk, 1, s.author, now(), n.phase, t.id,
       CASE WHEN n.phase = 'draft' THEN NULL ELSE v.id END
  FROM seed_scope s
 CROSS JOIN (VALUES (1, 'A seed item.', 'open'), (2, 'A second seed item.', 'open'),
                    (3, 'A seed draft.', 'draft')) AS n(number, title, phase)
  JOIN worklist.item_status st
    ON st.tenant_id = s.tenant_id AND st.scope_id = s.scope_id AND st.name = 'open'
  JOIN worklist.item_type t
    ON t.tenant_id = s.tenant_id AND t.scope_id = s.scope_id AND t.name = 'feature'
  JOIN worklist.type_schema_version v
    ON v.tenant_id = t.tenant_id AND v.item_type_id = t.id AND v.version = 1;

-- The first act of item 1, with a value of its choice field cluster and its
-- list of components, and the projections of both.
INSERT INTO worklist.item_act (tenant_id, scope_id, item_id, kind, actor_subject, permission, path, at)
SELECT i.tenant_id, i.scope_id, i.id, 'submit', s.author, 'worklist.item.update', 'interface', now()
  FROM seed_scope s
  JOIN worklist.item i ON i.tenant_id = s.tenant_id AND i.scope_id = s.scope_id AND i.number = 1;

INSERT INTO worklist.field_value
    (tenant_id, scope_id, act_id, control_field_id, value_type, enumeration_id, choice_value_id)
SELECT a.tenant_id, a.scope_id, a.id, f.id, 'choice', f.enumeration_id, ev.id
  FROM seed_scope s
  JOIN worklist.item i ON i.tenant_id = s.tenant_id AND i.scope_id = s.scope_id AND i.number = 1
  JOIN worklist.item_act a ON a.tenant_id = i.tenant_id AND a.item_id = i.id
  JOIN worklist.control_field f
    ON f.tenant_id = i.tenant_id AND f.definition_version_id = i.type_schema_version_id
   AND f.name = 'cluster'
  JOIN worklist.enumeration_value ev
    ON ev.tenant_id = f.tenant_id AND ev.enumeration_id = f.enumeration_id AND ev.value = 'SEC';

INSERT INTO worklist.item_field_value
    (tenant_id, scope_id, item_id, control_field_id, field_value_id, act_id, choice_value_id,
     choice_ordinal, item_type_id, item_number, field_name)
SELECT i.tenant_id, i.scope_id, i.id, fv.control_field_id, fv.id, fv.act_id, fv.choice_value_id,
       1, i.item_type_id, i.number, 'cluster'
  FROM seed_scope s
  JOIN worklist.item i ON i.tenant_id = s.tenant_id AND i.scope_id = s.scope_id AND i.number = 1
  JOIN worklist.item_act a ON a.tenant_id = i.tenant_id AND a.item_id = i.id
  JOIN worklist.field_value fv ON fv.tenant_id = a.tenant_id AND fv.act_id = a.id;

INSERT INTO worklist.item_field_list (tenant_id, scope_id, act_id, control_field_id, value_type)
SELECT a.tenant_id, a.scope_id, a.id, f.id, 'text'
  FROM seed_scope s
  JOIN worklist.item i ON i.tenant_id = s.tenant_id AND i.scope_id = s.scope_id AND i.number = 1
  JOIN worklist.item_act a ON a.tenant_id = i.tenant_id AND a.item_id = i.id
  JOIN worklist.control_field f
    ON f.tenant_id = i.tenant_id AND f.definition_version_id = i.type_schema_version_id
   AND f.name = 'component';

INSERT INTO worklist.item_field_list_element
    (tenant_id, scope_id, field_list_id, control_field_id, ordinal, value_type, text_value)
SELECT l.tenant_id, l.scope_id, l.id, l.control_field_id, 0, 'text', 'seed-component'
  FROM seed_scope s
  JOIN worklist.item_field_list l ON l.tenant_id = s.tenant_id AND l.scope_id = s.scope_id;

INSERT INTO worklist.item_field_member
    (tenant_id, scope_id, item_id, control_field_id, field_list_id, ordinal, value_type, text_value,
     item_type_id, item_number, field_name)
SELECT i.tenant_id, i.scope_id, i.id, l.control_field_id, l.id, 0, 'text', 'seed-component',
       i.item_type_id, i.number, 'component'
  FROM seed_scope s
  JOIN worklist.item i ON i.tenant_id = s.tenant_id AND i.scope_id = s.scope_id AND i.number = 1
  JOIN worklist.item_field_list l ON l.tenant_id = i.tenant_id AND l.scope_id = i.scope_id;

-- An act on the schema of the type bugfix, which the bootstrap script declared
-- without one: the first place of its sequence, a define of a version 2 that a
-- call would have written, its draft beside it.
INSERT INTO worklist.type_schema_version (tenant_id, scope_id, item_type_id, version, state, created_at)
SELECT t.tenant_id, t.scope_id, t.id, 2, 'draft', now()
  FROM seed_scope s
  JOIN worklist.item_type t
    ON t.tenant_id = s.tenant_id AND t.scope_id = s.scope_id AND t.name = 'bugfix';

INSERT INTO worklist.item_type_act (tenant_id, scope_id, item_type_id, definition_version_id, sequence,
                                    kind, actor_subject, permission, path, at)
SELECT v.tenant_id, v.scope_id, v.item_type_id, v.id, 1, 'define', s.author, 'worklist.schema.manage',
       'interface', v.created_at
  FROM seed_scope s
  JOIN worklist.item_type t
    ON t.tenant_id = s.tenant_id AND t.scope_id = s.scope_id AND t.name = 'bugfix'
  JOIN worklist.type_schema_version v
    ON v.tenant_id = t.tenant_id AND v.item_type_id = t.id AND v.version = 2;

-- The workspace of the draft, item 3.
INSERT INTO worklist.item_draft_fields (tenant_id, scope_id, item_id, document)
SELECT i.tenant_id, i.scope_id, i.id, '{"cluster": "CORE"}'::jsonb
  FROM seed_scope s
  JOIN worklist.item i ON i.tenant_id = s.tenant_id AND i.scope_id = s.scope_id AND i.number = 3;

INSERT INTO worklist.item_relation (tenant_id, scope_id, from_item_number, to_item_number, relation_type_pk)
SELECT s.tenant_id, s.scope_id, 1, 2, rt.pk
  FROM seed_scope s
  JOIN worklist.relation_type rt
    ON rt.tenant_id = s.tenant_id AND rt.scope_id = s.scope_id AND rt.name = 'depends_on';

INSERT INTO worklist.item_reference (tenant_id, scope_id, item_number, ordinal, label, target)
SELECT s.tenant_id, s.scope_id, 1, 0, 'seed', 'https://worklist-probe.invalid/seed'
  FROM seed_scope s;

INSERT INTO worklist.item_tag (tenant_id, scope_id, item_number, tag_id, attached_by)
SELECT s.tenant_id, s.scope_id, 1, t.id, s.author
  FROM seed_scope s
  JOIN platform.tag t ON t.scope_id = s.scope_id AND t.token = 'seed';

INSERT INTO worklist.item_criterion (tenant_id, scope_id, item_number, number, text, created_at, updated_at)
SELECT s.tenant_id, s.scope_id, 1, 1, 'The seed criterion holds.', now(), now()
  FROM seed_scope s;

INSERT INTO worklist.item_fulfilment
    (tenant_id, scope_id, item_number, criterion_number, instance, status, evidence, actor, booked_at)
SELECT s.tenant_id, s.scope_id, 1, 1, 'seed-instance', 'met', 'seed-evidence', s.author, now()
  FROM seed_scope s;

INSERT INTO worklist.item_addendum (tenant_id, scope_id, item_number, text, author, written_at)
SELECT s.tenant_id, s.scope_id, 1, 'A seed addendum.', s.author, now()
  FROM seed_scope s;

INSERT INTO worklist.milestone (tenant_id, scope_id, number, title, updated_at)
SELECT s.tenant_id, s.scope_id, 1, 'A seed milestone', now()
  FROM seed_scope s;

INSERT INTO worklist.iteration (tenant_id, scope_id, number, title, motto, description, updated_at)
SELECT s.tenant_id, s.scope_id, 1, 'A seed iteration', 'seed', 'The iteration of the seed.', now()
  FROM seed_scope s;

INSERT INTO worklist.iteration_membership (tenant_id, scope_id, iteration_number, item_number, position)
SELECT s.tenant_id, s.scope_id, 1, 2, 1
  FROM seed_scope s;

INSERT INTO worklist.idempotency_key
    (tenant_id, scope_id, idempotency_key, call_name, argument_digest, produced_view, produced_number, first_seen_at)
SELECT s.tenant_id, s.scope_id, 'seed-key', 'worklist_create', 'sha256:seed', 'item', 1, now()
  FROM seed_scope s;

INSERT INTO worklist.view_preference (tenant_id, scope_id, actor, columns)
SELECT s.tenant_id, s.scope_id, s.author, ARRAY['title']::text[]
  FROM seed_scope s;

UPDATE worklist.number_space ns
   SET high_water_mark = GREATEST(ns.high_water_mark, CASE ns.view WHEN 'item' THEN 3 ELSE 1 END)
  FROM seed_scope s
 WHERE ns.tenant_id = s.tenant_id AND ns.scope_id = s.scope_id
   AND ns.view IN ('item', 'iteration', 'milestone');
COMMIT;
