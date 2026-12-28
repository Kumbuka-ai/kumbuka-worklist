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
  - `cutover`, one row: `renamed_at`, the time of the rename (the start of
    its transaction), which nothing changes afterwards, and `opened_at`,
    which stays empty until the new store opens, and is set once;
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

- `cutover-copy.sql` copies the stock from `worklist_legacy` into the schema
  `worklist` of the store line, tenant by tenant, by the rules of
  `cutover-rules.md` (see The copy below). It writes `worklist` alone; it
  reads `worklist_legacy` and `worklist_cutover` and changes nothing in them.

## Order in the cut-over

1. Stop the service and take the backup.
2. Run `cutover-rename.sql`.
3. Start the image of the store line. Its migrations build the new schema
   `worklist`, empty, beside `worklist_legacy` and `worklist_cutover`.
4. Run `cutover-copy.sql`, as the migrator, with the identity of the person
   who runs the cut-over and the file of the scope names (see The scope
   names). It may run again until step 5; each run empties what the run
   before wrote.
5. Open the new store: set `worklist_cutover.cutover.opened_at`, once.

The way back is open until step 5: drop the schema `worklist` of the store
line (a step of the runbook, not of a script here), then run
`cutover-rename-reverse.sql`, then start the previous image. After step 5 the
way back refuses. `worklist_legacy` is not dropped as part of the cut-over.

## Roles

The rename and its way back run as the administrative role of the
installation, the role the backup runs as, in one transaction each:

    psql -v ON_ERROR_STOP=1 -U <administrative role> -d <database> -f cutover-rename.sql
    psql -v ON_ERROR_STOP=1 -U <administrative role> -d <database> -f cutover-rename-reverse.sql

The role has to be a superuser or carry `BYPASSRLS`. Every table of the stock
forces row level security, so under any other role the read of the tenants
would answer no row.

Directly after `BEGIN` each of the two sets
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
| table `cutover` | `SELECT`, and `UPDATE` of the column `opened_at` (none of `renamed_at`) | nothing |
| table `cutover_tenant` | `SELECT` | nothing |
| function `cutover_opens_once()` | nothing | nothing |

The migrator owns nothing in `worklist_cutover` and has no `CREATE` on it, so
it can drop, rename, alter or replace none of its objects and create none
beside them. A default privilege of the administrative role towards any
further role would outlive the revokes; the rename refuses it (see Refusals).

Neither table carries `tenant_id`, `scope_id` or row level security: they
belong to no tenant and hold only tenant identifiers and two points in time.

## The opening is once

The trigger `cutover_opens_once`, `BEFORE UPDATE` on
`worklist_cutover.cutover`, with its function in `worklist_cutover` and
without `SECURITY DEFINER`, admits exactly one change: `opened_at` from
empty to a point in time. It refuses every update of the row once
`opened_at` is set (to empty, to another point in time, or to the same one
again), and every update that leaves `opened_at` empty, from empty to empty
included: such an update is no opening, and a step that writes an empty
`opened_at` is a mistake that should be heard. Before all that it refuses
every update that changes `renamed_at`, whoever writes it: the copy counts
the idempotency keys of the 24 hours before the rename from it, and a moved
time would move that count. The messages name the reason,
not a value. That the opening is once is a promise towards the migrator and
the runtime role. The trigger binds the administrative role too, but that
role, as the owner, stands outside the promise: it could drop or disable the
trigger, or empty the table and fill it again.

## Refusals

The rename and its way back each name the reason they refuse, change
nothing, and put no value of the stock in a message. The refusals of the copy
stand under The copy.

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

The rename and its way back end on a notice. The rename names the time it ended
(`clock_timestamp()`), the role it ran as (`session_user`) and the number of
tenants it recorded; the way back names the time and the role.

## The copy

`cutover-copy.sql` runs as the migrator of the worklist, the owner of
`worklist_legacy` and of `worklist`, which carries neither `SUPERUSER` nor
`BYPASSRLS`; forced row level security binds every read of the stock and
every write of the new store to the tenant it binds. The copy refuses to run
under a role that carries either: the first thing it reads is the attributes
of `current_user` in `pg_catalog.pg_roles`, before it reads the stock or
writes anything. It reads them again as the first statement of its first
transaction, and again in every tenant transaction before it reads or
writes anything of the tenant. A role set for one transaction alone (`BEGIN;
SET LOCAL ROLE ...` in the session before the script) passes the check at
the start and ends with the commit of the first transaction; the tenant
transactions would then run under the role of the session, so the check
there refuses it. What runs between the transactions reads only the
temporary tables of the copy and `worklist_cutover.cutover_tenant`.

    psql -v ON_ERROR_STOP=1 -v actor=<identity of the person> -v scopes=<file of the scope names> -U <migrator> -d <database> -f cutover-copy.sql

It reads the tenants from `worklist_cutover.cutover_tenant`, the one read
across tenants of the cut-over, which the rename made under the
administrative role. Then psql runs, per tenant in the order of its
identifier, one transaction (`\gexec`): it binds the tenant
(`SET LOCAL app.tenant_id`) and fixes the search path (`SET LOCAL
search_path = pg_catalog, pg_temp`) before anything else, checks the role
again, takes a share lock
on the row of `cutover` and checks again that the store is not opened,
empties every table of the store line for the tenant, copies the tenant's
stock and writes its part of the report. The copy creates no function,
procedure or other object outside `pg_temp`, and nothing with `SECURITY
DEFINER`; its steps and its report lie in temporary tables that end with the
session. A tenant that fails stops the run: the tenants before it stay
copied, it is rolled back. A second run writes the same rows, with new keys
and with the times of its own acts.

### The scope names

The value of an `item_reference` becomes an address
`worklist://<name of the scope>/item/<n>`, and the scope directory that holds
the names belongs to the platform: neither the migrator nor the
administrative role of the worklist database reads it. So the names come in
a file, written from the scope directory of the platform before the copy and
named with `-v scopes=<path>`; psql reads it on the machine it runs on. The
file holds one line per scope of the stock, three fields separated by a tab:

    <tenant_id> <TAB> <scope_id> <TAB> <name>

as `COPY` reads text, and nothing else: no title, text or value of a tenant.
A name is a DNS label: 1 to 63 characters of `a-z`, `0-9` and `-`, neither
beginning nor ending with `-`. The copy reads the file into a temporary
table before it writes anything (psql does not interpolate a variable in the
arguments of `\copy`, so the script composes that line in a variable of
psql and runs it from there; whether the file is readable it asks the shell
with `test -f` and `test -r` first). For a tenant only the lines of that
tenant count. Whether the scope a reference names exists, the copy does not
check.

### Refusals

Before it reads anything, the copy refuses a role that is a superuser or
carries `BYPASSRLS`: `cutover copy refused: the role running it is a
superuser or carries BYPASSRLS, so row level security would not bind the
copy; run it as the migrator`. It refuses such a role with the same message
again as the first statement of its first transaction and, before it reads
or writes anything of the tenant, in every tenant transaction.

Before it writes anything, the copy refuses, with one line that names the
reason and no value of the stock, when:

- the variable `scopes` is missing or blank: `cutover copy refused: no
  scopes; run psql with -v scopes=<file of the scope names, one line per
  scope: tenant_id, scope_id and name, separated by a tab>`;
- the file it names is not a readable file: `cutover copy refused: the file
  of the scope names given by -v scopes is not a readable file`;
- a line of the file holds no tenant and scope identifier: `cutover copy
  refused: line <n> of the file of the scope names holds no tenant and scope
  identifier`;
- a name lies outside the grammar of a scope name: `cutover copy refused:
  line <n> of the file of the scope names gives a name outside the grammar of
  a scope name (1 to 63 characters of a-z, 0-9 and -, neither beginning nor
  ending with -)`;
- two lines name the same `scope_id`: `cutover copy refused: line <n> of the
  file of the scope names names a scope_id an earlier line names`;
- a line holds another number of fields than three, or cannot be read as
  `COPY` reads text: `COPY` itself refuses it, with its own message (such as
  `missing data for column` or `extra data after last expected column`) and
  a context line that names the line of the file and may quote it;
- the variable `actor` is missing or blank: `cutover copy refused: no actor;
  run psql with -v actor=<identity of the person running the cut-over>`;
- the variable `actor` contains a control character, a character of the
  class `[[:cntrl:]]` of PostgreSQL's regular expressions (the tab, the line
  feed and the carriage return among them), which would break the lines of
  the report:
  `cutover copy refused: the actor contains a control character, which would
  break the lines of the report; run psql with -v actor=<identity of the
  person running the cut-over> without one`; the copy refuses it rather than
  removing or replacing the character;
- `worklist_cutover.cutover` does not hold exactly one row, or its
  `opened_at` is set: `cutover copy refused: the store is opened
  (worklist_cutover.cutover.opened_at is set)`;
- `worklist_legacy.flyway_schema_history` records a failed migration, or its
  latest version is not 35: `cutover copy refused: the schema
  worklist_legacy stands at version <v>, expected 35`;
- `worklist.flyway_schema_history` records a failed migration, or its latest
  version is not 9, the version the copy is built and tested against (a
  constant in the script, raised with the next migration of the store line
  together with `cutover-rules.md`): `cutover copy refused: the schema
  worklist stands at version <v>, expected 9`;
- `worklist_cutover.cutover_tenant` holds no tenant: `cutover copy refused:
  worklist_cutover.cutover_tenant holds no tenant`;
- the schema `worklist_cutover` with its two tables, or the history of
  either line, is missing: the rename or the start of the image has not
  run.

Before it writes anything of a tenant, the copy refuses the tenant when one
of its scopes in `worklist_legacy` (a `scope_id` in any table of the stock
that has one) has no line of that tenant in the file: `cutover copy refused:
the file of the scope names has no line of the tenant <tenant> for <n> of
its scopes in worklist_legacy`. Like every failing tenant, it stops the run;
the tenants before it stay copied.

### The rules

`cutover-rules.md` names the rule of every column of the previous line at
V35 and the treatment of every table and column of the store line at V9. In
short:

- every table both lines carry under the same name is copied row by row,
  column by column, but `idempotency_key`, which starts empty, and
  `flyway_schema_history`, which each line keeps for itself and the copy
  reads for the versions it admits; every surrogate key is mapped to a new
  one, none is carried;
- per scope one item type per distinct value of the attribute `type`, and the
  type `item` for the items without one, with one of blanks only or over 200
  characters, and for a scope that declares attributes and holds no item;
  per type one schema version 1, in force, marked `seed`, with every
  declared attribute and every withdrawn one an item of the scope holds a
  value for as optional control fields, never `type` and never an attribute
  whose key lies outside the name grammar of `control_field.name`; per type one act
  `import`. A value of `type` that names an option the copy does not carry
  (of another scope, repeated after trimming, over 200 characters) names no
  type: it is reported, and the item comes to the type `item`;
- per item outside phase draft that held in the stock at least one value of
  a carried attribute one act `import` on the path `import`, its actor the
  identity given, without permission and authentication level, with its
  values, lists and projections, even where every such value is refused and
  the act writes none; every item outside draft is bound to version 1 of its
  type, the closed ones included; a draft keeps its type, no version, and
  its carried values in `item_draft_fields`, by field name;
- `text`, `number`, `date`, `boolean`, `choice` keep their type,
  `multi_choice` becomes `choice` marked many (a repeated value once),
  `text_list` becomes `text` marked many in its order, `item_reference`
  becomes `ref`; an empty multi-choice or text list is carried as the empty
  list: a list without element in the act, `[]` in the workspace of a draft;
- an `item_reference` of the form `worklist://<name>/item/<n>` (the name a
  DNS label, `<n>` a positive integer without a leading zero) is carried as
  it stands; `item/<n>` and `<n>` become `worklist://<name of the scope of
  the item>/item/<n>`, by the file of the scope names (see The scope names);
- a value is not carried, and is reported, when it is not of its type, names
  no option of its definition or one the copy does not carry, repeats a value
  of its list, belongs to no definition of its scope or to a key outside the
  name grammar of `control_field.name`, is an `item_reference` in none of the
  three forms above, or is a value of `type` that names no type.

### The report

The copy writes its report to standard output, one line per entry, five
fields separated by a tab:

    cutover copy <TAB> <tenant, or run> <TAB> <section> <TAB> <subject> <TAB> <count>

It opens with its head, two lines of the run in the section `head` whose
last field is a value, not a count:

    cutover copy <TAB> run <TAB> head <TAB> started <TAB> <start of the run, UTC, ISO 8601>
    cutover copy <TAB> run <TAB> head <TAB> actor <TAB> <the value of actor>

The value of `actor` holds no tab, line feed or carriage return: the copy
refuses a control character (see Refusals), so the head stays two lines of
five fields.

The entries of each tenant follow the commit of that tenant; the entries of
the run, each summed over the tenants, close the report. The sections:

| Section | Subject | Count |
|---|---|---|
| `table old` | a table of the previous line | its rows |
| `table new` | a table of the store line | its rows after the copy |
| `rule` | a rule: `D4 same`, `D4 mapped`, `D5 item type`, `D5 control field`, `D5 withdrawn carried`, `D5 withdrawn not carried`, `D6 item act`, `D6 item type act`, `D7 draft`, `D8 closed with act`, `D9 idempotency key not carried`, `D12 type taken as item`, `D14 <source type>`, `D14 empty list`, `D15` (the references `item/<n>` and `<n>` made whole by the name of their scope) | the rows, keys, types, fields, acts, items, lists or values it carried |
| `idempotency key younger than 24 hours` | `idempotency_key` | the spent keys first seen less than 24 hours before the rename, `worklist_cutover.cutover.renamed_at` (D9, D16) |
| `refusals` | a reason | the values refused for it |
| `refused value <reason>` | `worklist://<scope id>/item/<number> definition <surrogate key>` (`definition none` for a key no definition of the scope has) | the values of that item and definition refused for that reason |
| `withdrawn definition carried`, `withdrawn definition not carried` | `definition <surrogate key>` | the items of its scope that hold a value for it |
| `definition not carried key outside grammar` | `definition <surrogate key>` | 1 |
| `withdrawn option carried`, `option not carried <reason>` | `definition <surrogate key> option <surrogate key>` | 1 |
| `tenants copied` | `cutover_tenant` | the tenants of the run |

The reasons are `duplicate`, `not an option`, `option over 200`, `option name
repeated`, `option of another scope`, `key outside grammar`, `no definition`,
`not of its type`, `ref not an address`, `type blank`, `type over 200`,
`type not a name`, and `type option over 200`, `type option name repeated`
and `type option of another scope` for a value of `type` that names an
option the copy does not carry. The options reported one by one are the
withdrawn and the refused options of the definitions the copy carries; the
options of a definition it does not carry are not, since the definition
stands in the report itself. An item is named by the identifier of its
scope, never by the name. The report holds, beside its head, counts, item
addresses and surrogate keys of the previous line, and never a title, a
text, a description, an attribute key, an option name, the name of a scope
or a value of the stock.

## Tests

`CutoverRenameIT` in the package `tenancy` runs the rename and its way back
from this directory and `ImportActMigrationIT` runs the rename, each file
whole with its own `BEGIN` and `COMMIT`, through one JDBC statement. Their
database is the previous line, applied from its copy in
`backend/src/test/resources/db/legacy-line/`, with the stock of two tenants
that `CutoverStock` plants.

`CutoverCopyIT`, `CutoverCopyRefusalIT` and `CutoverRulesIT` in the same
package run the copy with psql inside the database container, as the
migrator, on that stock renamed and the store line built beside it, with a
file of the scope names that `CutoverStock` writes into the container from
the scopes it plants;
`CutoverRulesIT` reads `cutover-rules.md` against the catalogue of each
line. `CutoverCopyCallsIT` in the package `surface` starts the service on a
copied stock and calls it over REST and MCP.
