-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The first file of database.after: the platform's directory, as the platform
-- keeps it for an installation, written into the tables of the platform chain
-- once the service has migrated. The service reads it through
-- platform.scope_access and platform.tag_access and writes none of it.
--
-- Two tenants, each a team under the alias its kit realm's tokens carry.
-- Tenant A holds probe-worklist, the visible scope; locked-worklist, locked;
-- and seed-worklist, which holds tenant A's seed for the database probes.
-- Every member of the kit realm kumbuka-probe is an active member of tenant A
-- and so sees all three. Tenant B holds other-worklist, which its one member
-- sees and no member of tenant A does. What a member may do in a scope is not
-- written here: the community edition reads it from the realm roles of the
-- token (settings.Identity of the guard profile).
--
-- Written as the superuser, which no policy binds: these rows are the
-- platform's.

INSERT INTO platform.team (tenant_id, name, alias) VALUES
    ('{tenant.a}', 'Worklist probe A', '{organization.a}'),
    ('{tenant.b}', 'Worklist probe B', '{organization.b}');

INSERT INTO platform.scope (id, tenant_id, name, slug, kind, locked) VALUES
    ('5c0be000-0000-4000-8000-00000000a001', '{tenant.a}', 'probe-worklist',  'probe-worklist',  'project', false),
    ('5c0be000-0000-4000-8000-00000000a002', '{tenant.a}', 'locked-worklist', 'locked-worklist', 'project', true),
    ('5c0be000-0000-4000-8000-00000000a003', '{tenant.a}', 'seed-worklist',   'seed-worklist',   'project', false),
    ('5c0be000-0000-4000-8000-00000000b001', '{tenant.b}', 'other-worklist',  'other-worklist',  'project', false);

INSERT INTO platform.user_account (tenant_id, subject, email, role, status) VALUES
    ('{tenant.a}', '{subject.writer}',   'writer@worklist-probe.invalid',   'member', 'active'),
    ('{tenant.a}', '{subject.second}',   'second@worklist-probe.invalid',   'member', 'active'),
    ('{tenant.a}', '{subject.reader}',   'reader@worklist-probe.invalid',   'member', 'active'),
    ('{tenant.a}', '{subject.roleless}', 'roleless@worklist-probe.invalid', 'member', 'active'),
    ('{tenant.b}', '{subject.other}',    'other@worklist-probe.invalid',    'member', 'active');

-- One declared tag in the seed scope of each tenant, which the seed's
-- item_tag rows carry.
INSERT INTO platform.tag (id, tenant_id, scope_id, token, status, created_by) VALUES
    ('5c0be000-0000-4000-8000-0000000ca001', '{tenant.a}', '5c0be000-0000-4000-8000-00000000a003', 'seed', 'declared', 'probe-fixture'),
    ('5c0be000-0000-4000-8000-0000000cb001', '{tenant.b}', '5c0be000-0000-4000-8000-00000000b001', 'seed', 'declared', 'probe-fixture');
