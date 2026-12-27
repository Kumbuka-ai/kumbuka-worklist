<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# The cut-over of the previous line

An installation that runs 0.16.0 holds its stock in the schema `worklist` of
the previous migration line, `V1__init.sql` to `V35__cancelled_edges.sql`.
The store line under `backend/src/main/resources/db/migration/` starts on an
empty schema `worklist` and does not upgrade that line. The cut-over moves the
stock across. This directory holds its scripts. They are psql scripts, not
migrations: no service runs them and no image contains them. The tests of
the build run them against databases of their own (see Tests).

## The scripts

- `cutover-rename.sql` renames the schema `worklist` of the previous line to
  `worklist_legacy` and adds two tables to it:
  - `cutover`, one row whose `opened_at` stays empty until the new store
    opens;
  - `cutover_tenant`, the distinct tenant identifiers of the stock.

  It reads the tenants from every table of the renamed schema that has a
  column `tenant_id`, in the same transaction as the rename.
- `cutover-rename-reverse.sql` is its way back. It drops the two tables and
  renames `worklist_legacy` back to `worklist`. Until the opening this loses
  nothing, as long as no step writes the stock of the previous line after the
  rename. The order below keeps it so. No lock does: the migrator still owns
  the tables of the stock, and the runtime role keeps its grants on them.

The copy of the stock into the new schema `worklist` is the next step. Its
script is not here yet.

## Order in the cut-over

1. Stop the service and take the backup.
2. Run `cutover-rename.sql`.
3. Start the image of the store line. Its migrations build the new schema
   `worklist`, empty, beside `worklist_legacy`.
4. Copy the stock (the next step, not yet here).
5. Open the new store: set `worklist_legacy.cutover.opened_at`.

The way back is open until step 5: drop the schema `worklist` of the store
line (a step of the runbook, not of a script here), then run
`cutover-rename-reverse.sql`, then start the previous image. After step 5 the
way back refuses. `worklist_legacy` is not dropped as part of the cut-over.

## Roles

Both scripts run as the administrative role of the installation, the role
the backup runs as, in one transaction each:

    psql -v ON_ERROR_STOP=1 -U <administrative role> -d <database> -f cutover-rename.sql
    psql -v ON_ERROR_STOP=1 -U <administrative role> -d <database> -f cutover-rename-reverse.sql

The role has to be a superuser or carry `BYPASSRLS`. Every table of the stock
forces row level security, so under any other role the read of the tenants
would answer no row.

The two tables belong to that role. The migrator gets `SELECT` on both and
`UPDATE` of `cutover.opened_at`, and nothing else; the migrator here is the
owner of the schema `worklist`, the role Flyway migrated the previous line
under. The runtime role `kumbuka_worklist` and `PUBLIC` get nothing. Neither
table carries `tenant_id`, `scope_id` or row level security: they belong to no
tenant and are removed together with `worklist_legacy`.

As owner of the schema, the migrator could still drop either table: PostgreSQL
lets the owner of a schema drop any object in it. The grants above do not stop
that.

## Refusals

Each script names the reason it refuses, changes nothing, and puts no value
of the stock in a message.

`cutover-rename.sql` refuses when:

- a schema `worklist_legacy` already exists;
- there is no schema `worklist`;
- the role running it is neither a superuser nor carries `BYPASSRLS`;
- the owner of the schema `worklist` is a superuser, carries `BYPASSRLS`, or
  is the runtime role `kumbuka_worklist`;
- `worklist.flyway_schema_history` is missing, records a failed migration, or
  its latest version is not 35.

`cutover-rename-reverse.sql` refuses when:

- there is no schema `worklist_legacy`;
- a schema `worklist` exists;
- `worklist_legacy` has no table `cutover`, or the table does not hold exactly
  one row;
- `cutover.opened_at` is set. The table stays locked from this check until
  the end of the transaction, so the opening cannot slip in before the drop.

## Tests

`CutoverRenameIT` and `ImportActMigrationIT` in the package `tenancy` run both
scripts from this directory, as they are run with psql. Their database is the
previous line, applied from its copy in
`backend/src/test/resources/db/legacy-line/`, with the stock of two tenants
that `CutoverStock` plants.
