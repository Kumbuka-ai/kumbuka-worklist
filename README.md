<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->

# kumbuka-worklist

The worklist service.

A scope states what it intends to do, as a list of items that are worked
through a process. An item is created, characterised, planned, worked and
terminated; that sequence takes weeks or months and every step changes the
item.

The service does not know what an item is *about*. In one estate an item is a
task; in another it is an application, a defect, a fruit tree, an insurance
case. The service fixes the **form** of a list and the meaning of a small
number of questions about it. Everything else is the scope's.

It is the sibling of the dispatch service and the opposite of it in one
property: **a worklist item stays plannable through its open and in-progress
phases until it is closed, while a dispatch object freezes when it is sent.**
What an item says -- its content -- freezes when it is submitted, and is
corrected from then on by an addendum beside it.

## What is here today

The **substrate**: the schema, its own database role, its own migration
sequence, row-level security on the tenancy axis, the binding to the tenant
realm, the read of the platform's scope directory, and the operator boundary.

The **domain** stands on that substrate: the declared vocabulary of
selectors, customer-defined attributes, items with typed relations between
them, milestones, workstreams and iterations, and the number space.

The **caller surface** carries the verbs of the worklist scheme -- `create`,
`read`, `update`, `query`, `relate`, `unrelate`, `validate`, `tag_attach`,
`tag_detach`, `book`, `addendum`, `close`, `advance`, `plan` and `unplan`, and the
transitions of an item `submit`, `discard`, `start` and `return` -- over REST
under `/api/{scope}` and over MCP at `/mcp`, both through the one verb surface.

An item is in one of four **phases**, `draft`, `open`, `in_progress` and
`closed`, held in a column of its own and moved by the transitions alone:
`create` makes a draft on every surface (the REST create takes `?submit=true`
to submit in the same act; the assistant surface submits in a second act),
`submit` opens it, `discard` deletes a draft, `start` and `return` move it into
and out of the phase in progress, and `close` ends it for good. Every declared
status is bound to one phase, and `update` moves an item's status within its
phase only; a closed item takes no write but a booking.

The phase also decides which fields `update` may change. An item's content --
its title, its description and its acceptance criteria -- is written in a
draft alone; its classification -- its type, the attribute `type`, and its
workstream -- in a draft and an open item; everything else, its status within
the phase included, until it closes. A change to a frozen field is refused by
state, and the refusal names `addendum` among the open calls; a value sent back
as it is held is taken in every phase, so a read answer may go back as it came.
`addendum` writes an append-only text on an open item or one in progress, with
its author and time, and `read` answers the addenda under `addenda` in the
order they were written; like the tag calls and `book`, it presents no conflict
token and moves neither the item's token nor its change time.

References and relations are cancelled, never deleted. `unrelate` takes a
mandatory `reason` and cancels the edge: the row stays, with its end time, the
caller as the one who ended it, and the reason. An `update` whose
`references` or `relations` leave an entry out cancels that entry the same
way, without a reason, which `update` does not carry; references are matched
by their content, label and target, so no entry is ever rewritten into
another. Cancelling is open on a draft and an open item; in progress the two
lists only grow, `unrelate` is refused by state and not named among the open
calls, and whoever needs to cancel returns the item first. `relate` on a
cancelled edge makes the same row active again. `read` and `query` answer
the active entries alone, with `cancelled_references_count` and
`cancelled_relations_count`; `read` with `cancelled=all` answers the
cancelled entries too, under `cancelled_references` and `cancelled_relations`,
each with `ended_at`, `ended_by` and `end_reason` where recorded. A cancelled
blocking edge counts nowhere: `validate` walks the active edges only.

Every answer about an object names
under `next` the calls open to the caller on it in its state, and a refusal by
state names the state and those calls. Beside them stand the service's
declaration at `GET /api/declaration`, `GET /api/whoami` and the health
endpoint.

Every verb call into a scope requires a permission, granted by the realm
roles of the caller's token; which role grants which permission, and how a
refused call is answered, is in
[docs/roles-and-permissions.md](docs/roles-and-permissions.md).

The lease (`claim`, `claim_next`, `release`) has left the surface: no answer
carries a holder or a receipt. Its table `claim` left the schema one release
later (V31): the image before that step no longer read or wrote it, so it
runs against the schema without the table.

## The administration surface

Where a scope is modelled: its statuses with their phase and predicates, the
optional predicates and properties it uses, its attribute definitions with
their options (the type of an item is an option of the attribute `type`), its
relation types, its workstreams and its default column set. It is **not part of
the work surface**: no MCP tool reaches it, no verb names its calls, and
`GET /api/declaration` does not carry them. An agent working a scope does not
change the scope's model through the surface it works on.

It is REST only, under the literal segment `admin` after the scope; `admin` is
never a selector, and no scope name is reserved for it. Resources, not verbs:
GET reads a collection, POST declares into it, DELETE withdraws, PATCH changes
under `If-Match`.

| Path under `/api/{scope}/admin/` | Calls |
|---|---|
| `statuses`, `statuses/{name}` | GET, POST; DELETE withdraws a status |
| `usages` | GET, POST (`reviewed`, `approved`, `verified`, `priority`, `severity`) |
| `attributes`, `attributes/{key}`, `attributes/{key}/options` | GET, POST; DELETE withdraws an attribute; POST declares an option |
| `relation-types`, `relation-types/{name}` | GET, POST (`duplicate_of` with its `target_status`); DELETE withdraws |
| `workstreams`, `workstreams/{number}` | POST; PATCH changes the description or renames the token; DELETE withdraws |
| `settings` | GET; POST opens the scope in this service with its views; PATCH writes `default_columns` |

Every call goes through the same domain services the verbs use, so the
surface writes the rows the migrations and the import wrote before. A status
whose predicates contradict each other is refused and nothing is written;
`duplicate_of` takes a target status that is declared, not withdrawn, closed
and not successful; a workstream is renamed only while nothing points at it.
No call changes a declared status or renames a relation type: a declared value
in use is withdrawn, never retyped.

**The permission.** Every call of this surface, a read of the model
included, needs **`worklist.vocabulary.manage`**, which of the system roles
the `owner` alone holds. A caller holding other permissions of the worklist is
refused with `ROLE_INSUFFICIENT`, one holding the read permission alone with
`SCOPE_READ_ONLY`; a write into a locked scope is refused with `SCOPE_LOCKED`.
A caller who cannot see the scope gets `NOT_FOUND`, as on the work surface.
See [docs/roles-and-permissions.md](docs/roles-and-permissions.md).

## How isolation is built

Five mechanisms, each of which can be removed independently and each of which
has a probe that watches it fail.

**Two enforcement layers.** The ORM filters every statement it builds on the
tenant. PostgreSQL's row-level security filters everything else — raw SQL,
native queries, any path around the ORM. Either layer alone would carry the
guarantee; both together are the seam. `FailClosedProbeIT` observes each layer
working with the other one switched off, so neither can be quietly inert.

**The policy fails closed.** The predicate compares `tenant_id` against a
session setting read with `current_setting('app.tenant_id', true)`. When
nothing bound it, the comparison is against NULL and matches no row. A
transaction that forgot to bind a tenant therefore sees nothing rather than
everything, and a write it attempts is refused rather than silently dropped.

**`FORCE`, not just `ENABLE`.** `ENABLE ROW LEVEL SECURITY` exempts the
table's owner. Here the owner is the *migrator*, which is the role every
migration carrying DML runs as — so without `FORCE` a backfill would read and
write across every tenant in the table and report success.
`RowLevelSecurityProbeIT` removes `FORCE`, watches the owner walk past the
policy, and puts it back.

**The runtime role's privileges are enumerated, not implied.** See below; this
is the one place the service departs from the substrate template it is
otherwise a copy of.

**The operator boundary is a missing GRANT.** No privilege exists that would
let the provider's role read an item. It is not a rule in application code and
not a policy: the enforcing artifact is a line that does not exist.
`MissingGrantProbeIT` observes the refusal, then grants the privilege, watches
the access succeed, and revokes it — because an absence that was never seen to
matter is not a boundary. The role it uses carries `BYPASSRLS` on purpose, so
the refusal cannot be attributed to row-level security.

## Roles, and why the runtime role owns nothing

| Role | Holds | Why |
| --- | --- | --- |
| `kumbuka_worklist` | `USAGE` on the schema; `SELECT, INSERT, UPDATE` on each domain table, named one at a time; `SELECT` on one platform view | The service connects as this and nothing else. Neither superuser nor `BYPASSRLS` — either would make every policy in the schema inert. It **owns nothing anywhere.** |
| the migrating role | `CREATEROLE`, `CREATE` on the database, and ownership of the schema and everything in it | Creating the service role is the one privileged act the migration set performs. Superuser would additionally confer `BYPASSRLS` and make a migration's own DML untestable. |
| the provider role | nothing here | The operator boundary. |

The sibling service arranges the runtime role's access by **ownership**: its
migration issues no table grant at all, and a Flyway callback hands the schema
and every relation in it to the runtime role, on the reasoning that an owner
needs no GRANT and a grant list is a thing that drifts.

What that arrangement also does, by PostgreSQL's rules rather than by
anyone's intent, is hand the runtime role the full privilege set — `DELETE`,
`INSERT`, `REFERENCES`, `SELECT`, `TRIGGER`, `TRUNCATE`, `UPDATE` — on every
relation it owns, implicitly, with no grant anywhere to show for it. A sweep
over a schema includes the Flyway history table, because that table lives in
the schema too.

**`TRUNCATE` is why that matters.** It bypasses row-level security completely,
independently of every policy and of whether `app.tenant_id` is bound. A
runtime role holding it can empty a tenant-scoped table across the tenant
boundary, and no part of the isolation apparatus sees it happen.

So this service enumerates instead. The cost is real and is accepted: a table
added by a later migration receives no privilege automatically, and a
migration that forgets its grant produces a service that cannot read its own
new table. That failure is loud and immediate; the one it replaces is silent
and permanent. The drift the ownership arrangement was guarding against is
answered by `ServiceRolePrivilegeIT`, which reads the catalog rather than a
maintained list and requires, per table and per privilege:

- exactly `SELECT`, `INSERT`, `UPDATE` on every domain table, with `DELETE`
  only where a verb genuinely deletes -- an item's tags for `tag_detach`, and
  a draft with its references, criteria and relations for `discard` -- and
  never `TRUNCATE`, `TRIGGER` or `REFERENCES`;
- exactly `SELECT` and `INSERT` on the two append-only tables, the fulfilment
  ledger and the addenda of an item, so that nothing in them can be changed or
  removed;
- nothing whatever on `flyway_schema_history`, which belongs to the migrator;
- and that the runtime role owns nothing, so the privileges above are grants
  rather than an owner's implicit set.

`ServiceRoleConformanceIT` then asks the whole catalog whether the role holds
anything outside its own schema — so it also covers the neighbouring service
that does not exist yet.

## Running it

Configuration is environment variables with a `WORKLIST_` prefix; see
`backend/src/main/resources/application.properties` for the full set and its
development defaults. There is no deployment hostname in this repository and
no credential beyond placeholders: the development defaults of the two
passwords in `application.properties`, and the password `V2__service_role.sql`
gives a role it creates, which a deployment beyond a development machine
replaces from its own secret store.

```
WORKLIST_DB_JDBC_URL        jdbc:postgresql://<host>:5432/<database>
WORKLIST_DB_USERNAME        the service role         (default kumbuka_worklist)
WORKLIST_DB_PASSWORD        its password
WORKLIST_MIGRATOR_USERNAME  the migrating role
WORKLIST_MIGRATOR_PASSWORD  its password
WORKLIST_OIDC_ISSUER        the tenant realm's issuer URL
WORKLIST_OIDC_AUDIENCE      the platform's audience  (default kumbuka-worklist);
                            set and empty, the service refuses to start
WORKLIST_TENANT_ID          the tenancy axis for this deployment — MANDATORY,
                            no default, the service refuses to start without it
```

**`WORKLIST_TENANT_ID` has no default and the service will not guess one.** It
is the one value in this configuration that no later layer can check: the ORM
filter, the session binding and the row-level-security policy all enforce the
axis they are handed, so a guessed tenant id is enforced perfectly, on somebody
else's data. An unset variable and an empty one are both refused at start-up,
with a message naming the variable — an empty one is refused explicitly because
`docker compose config` substitutes the empty string for a variable that is not
set, and an expression default does not apply to it.

**`WORKLIST_OIDC_AUDIENCE` set and empty is refused too.** Its default applies
only where the variable is absent; the empty string `docker compose` hands
over for a variable the shell lacks resolves to an empty audience, and an
empty audience validates none, so the start-up check refuses it.

**The service role's password must be rotated.** `V2__service_role.sql`
creates the role with a placeholder so that a cold start against an empty
database needs no manual step. Any deployment reachable from outside a
development machine replaces it with `ALTER ROLE kumbuka_worklist PASSWORD …`
from its own secret store.

**The migrating role must exist and must not be a superuser.** It needs
`CREATEROLE` and `CREATE` on the database, and nothing more.

### Logging

One line per completed write at INFO, naming the verb and the address; every
refusal at DEBUG, by its code; ERROR only for an unexpected failure, with the
reference the caller is given. No line carries what a caller sent. Every line
carries the call's request id, taken from `Kumbuka-Request-Id` where it is a
UUID, minted otherwise, and returned in the same header.

### Build and test

```
cd backend
mvn verify          # unit tests and the full integration suite
docker build -t kumbuka-worklist .
```

The integration suite starts PostgreSQL and Keycloak containers of its own
through Testcontainers, so Docker must be available. It is **not** behind a
profile: every guarantee this service makes is a statement about a running
database or a running identity provider, and a gate that has to be switched on
is one that will be found switched off.

The Keycloak probe binds host port **38280** — fixed, because the issuer URL
must be known at build time, and different from the sibling service's 38180 so
the two suites can run side by side.

## Licence

AGPL-3.0-only. See `LICENSE`.
