<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# The previous migration line, as production carries it

`migration/` holds the 35 migrations `V1__init.sql` to
`V35__cancelled_edges.sql` of the migration line the schema `worklist` of a
deployed installation carries today, byte for byte as they lie in

- repository: `Kumbuka-ai/kumbuka-worklist`
- tag: `v0.16.0` (commit `7928de6cf7df59c33b970c89e103a127cdd2e9a5`)
- path: `backend/src/main/resources/db/migration/`

They are never changed here: a file that does not apply as it is would be a
finding about the line, not something to repair in the copy.
`TemplateLinePinTest` holds every file to its git blob hash at that tag and
fails on a changed, a missing or an extra file under `migration/`.

The copy lies in the test tree only. It is no location of the service's
Flyway (`classpath:db/migration`), so it is never in the image and no start
applies it. The cut-over probes of the package `tenancy` apply it with Flyway
the way v0.16.0 did: into the schema `worklist`, created by Flyway, under a
migrator with `CREATEROLE` and without `SUPERUSER` and `BYPASSRLS`, with
`TenantMigrationCallback` binding the configured tenant before every
migration (`CutoverStock.legacyLine`). On top of it they plant the stock of
two tenants (`CutoverStock.stage`) and run the scripts under `migration/` of
the repository root against it.
