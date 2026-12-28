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
  `worklist_legacy` and changes nothing else in it: owner, privileges and
  content stay as they were. Beside it, it creates the schema
  `worklist_cutover`, owned by the administrative role that runs the script,
  with two tables:
  - `cutover`, one row whose `opened_at` stays empty until the new store
    opens, and is set once;
  - `cutover_tenant`, the distinct tenant identifiers of the stock.

  It reads the tenants from every table of the renamed schema that has a
  column `tenant_id`, in the same transaction as the rename.
- `cutover-rename-reverse.sql` is its way back. It drops the trigger, both
  tables, the trigger function and the schema `worklist_cutover`, each by
  name and none with `CASCADE`, and renames `worklist_legacy` back to
  `worklist`. Until the opening this loses nothing, as long as no step writes
  the stock of the previous line after the rename. The order below keeps it
  so. No lock does: the migrator still owns the tables of the stock, and the
  runtime role keeps its grants on them.

The copy of the stock into the new schema `worklist` is the next step. Its
script is not here yet.

## Order in the cut-over

1. Stop the service and take the backup.
2. Run `cutover-rename.sql`.
3. Start the image of the store line. Its migrations build the new schema
   `worklist`, empty, beside `worklist_legacy` and `worklist_cutover`.
4. Copy the stock (the next step, not yet here).
5. Open the new store: set `worklist_cutover.cutover.opened_at`, once.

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

Directly after `BEGIN` each script sets
`SET LOCAL search_path = pg_catalog, pg_temp` for its own transaction and
names every other object with its schema, because the migrator holds
`CREATE` on the database and could otherwise plant a more specific overload
of a function or aggregate (such as `format` or `count`) in a schema of the
default path of the administrative role.

The schema `worklist_cutover`, both tables, the trigger function and so the
trigger belong to that role. The migrator here is the owner of the schema
`worklist`, the role Flyway migrated the previous line under; it stays the
owner of `worklist_legacy`, and since nothing of the cut-over lies there,
that gives it no hold on the two tables.

The rename first revokes every privilege on the schema, both tables and the
function from `PUBLIC`, the runtime role `kumbuka_worklist` and the migrator,
so that no default privilege of the administrative role
(`ALTER DEFAULT PRIVILEGES`, global or in a schema) is left on them. It then
grants exactly this, without grant option:

| Object | Migrator | Runtime role, `PUBLIC` |
|---|---|---|
| schema `worklist_cutover` | `USAGE` | nothing |
| table `cutover` | `SELECT`, and `UPDATE` of the column `opened_at` | nothing |
| table `cutover_tenant` | `SELECT` | nothing |
| function `cutover_opens_once()` | nothing | nothing |

The migrator owns nothing in `worklist_cutover` and has no `CREATE` on it, so
it can drop, rename, alter or replace none of its objects and create none
beside them. A default privilege of the administrative role towards any
further role would outlive the revokes; the rename refuses it (see Refusals).

Neither table carries `tenant_id`, `scope_id` or row level security: they
belong to no tenant and hold only tenant identifiers and a point in time.

## The opening is once

The trigger `cutover_opens_once`, `BEFORE UPDATE` on
`worklist_cutover.cutover`, with its function in `worklist_cutover` and
without `SECURITY DEFINER`, admits exactly one change: `opened_at` from
empty to a point in time. It refuses every update of the row once
`opened_at` is set (to empty, to another point in time, or to the same one
again), and every update that leaves `opened_at` empty, from empty to empty
included: such an update is no opening, and a step that writes an empty
`opened_at` is a mistake that should be heard. The messages name the reason,
not a value. That the opening is once is a promise towards the migrator and
the runtime role. The trigger binds the administrative role too, but that
role, as the owner, stands outside the promise: it could drop or disable the
trigger, or empty the table and fill it again.

## Refusals

Each script names the reason it refuses, changes nothing, and puts no value
of the stock in a message.

`cutover-rename.sql` refuses when:

- a schema `worklist_legacy` already exists;
- a schema `worklist_cutover` already exists;
- there is no schema `worklist`;
- the role running it is neither a superuser nor carries `BYPASSRLS`;
- the owner of the schema `worklist` is a superuser, carries `BYPASSRLS`, or
  is the runtime role `kumbuka_worklist`;
- `worklist.flyway_schema_history` is missing, records a failed migration, or
  its latest version is not 35;
- after its grants a role other than the administrative role and the migrator
  holds a privilege on `worklist_cutover` or on an object in it, through a
  default privilege of the administrative role. This refusal comes at the
  end; the transaction takes back what the script wrote before.

`cutover-rename-reverse.sql` refuses when:

- there is no schema `worklist_legacy`;
- a schema `worklist` exists;
- there is no schema `worklist_cutover`, or it belongs to another role than
  the one running the script;
- `worklist_cutover` has no table `cutover`, or the table belongs to another
  role;
- the trigger `cutover_opens_once` is missing, or the function it calls is
  not `worklist_cutover.cutover_opens_once` of the role running the script;
- the trigger is not enabled (`pg_trigger.tgenabled` is not `O`);
- `worklist_cutover` has no table `cutover_tenant`, or the table belongs to
  another role;
- `cutover` does not hold exactly one row;
- `cutover.opened_at` is set. The table stays locked from this check until
  the end of the transaction, so the opening cannot slip in before the drop.

## Messages

Each script ends on a notice. The rename names the time it ended
(`clock_timestamp()`), the role it ran as (`session_user`) and the number of
tenants it recorded; the way back names the time and the role.

## Tests

`CutoverRenameIT` in the package `tenancy` runs both scripts from this
directory and `ImportActMigrationIT` runs the rename, each file whole with its
own `BEGIN` and `COMMIT`, through one JDBC statement. Their database is the
previous line, applied from its copy in
`backend/src/test/resources/db/legacy-line/`, with the stock of two tenants
that `CutoverStock` plants.
