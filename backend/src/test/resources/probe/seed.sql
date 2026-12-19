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
-- attributes, relation types and usages of each scope; this file adds what
-- only work in a scope leaves behind. Tenant A's rows stand in its scope
-- seed-worklist, tenant B's in other-worklist, where item 1 is the object
-- addresses.invisible names and no member of tenant A sees.
--
-- Written as the superuser, which no policy binds, so that the rows of both
-- tenants land in one file. The number spaces are moved past every number laid
-- down here, as the service's allocation would have left them.

BEGIN;
CREATE TEMPORARY TABLE seed_scope (tenant_id uuid, scope_id uuid, author text) ON COMMIT DROP;
INSERT INTO seed_scope VALUES
    ('{tenant.a}', '5c0be000-0000-4000-8000-00000000a003', '{subject.writer}'),
    ('{tenant.b}', '5c0be000-0000-4000-8000-00000000b001', '{subject.other}');

INSERT INTO worklist.item (tenant_id, scope_id, number, title, status_pk, workstream_number, creator)
SELECT s.tenant_id, s.scope_id, n.number, n.title, st.pk, 1, s.author
  FROM seed_scope s
 CROSS JOIN (VALUES (1, 'A seed item.'), (2, 'A second seed item.')) AS n(number, title)
  JOIN worklist.item_status st
    ON st.tenant_id = s.tenant_id AND st.scope_id = s.scope_id AND st.name = 'open';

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

INSERT INTO worklist.milestone (tenant_id, scope_id, number, title)
SELECT s.tenant_id, s.scope_id, 1, 'A seed milestone'
  FROM seed_scope s;

INSERT INTO worklist.iteration (tenant_id, scope_id, number, title, motto, description)
SELECT s.tenant_id, s.scope_id, 1, 'A seed iteration', 'seed', 'The iteration of the seed.'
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
   SET high_water_mark = GREATEST(ns.high_water_mark, CASE ns.view WHEN 'item' THEN 2 ELSE 1 END)
  FROM seed_scope s
 WHERE ns.tenant_id = s.tenant_id AND ns.scope_id = s.scope_id
   AND ns.view IN ('item', 'iteration', 'milestone');
COMMIT;
