<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/Kumbuka-ai/kumbuka-designsystem/main/assets/brand/kumbuka-logo-white.svg">
    <img src="https://raw.githubusercontent.com/Kumbuka-ai/kumbuka-designsystem/main/assets/brand/kumbuka-logo-navy.svg" alt="kumbuka.ai" width="200">
  </picture>
</p>

<h1 align="center">kumbuka-worklist</h1>

<p align="center">
  <b>The governed, auditable inventory of what is to be done.</b><br>
  A self-hostable worklist service for teams and their agents: items with a lifecycle, planning, and a trail that is never rewritten, over REST and MCP.
</p>

<p align="center">
  <a href="https://github.com/Kumbuka-ai/kumbuka-worklist/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/Kumbuka-ai/kumbuka-worklist/ci.yml?branch=main&style=flat-square&label=CI&color=FF5B1F" alt="CI"></a>
  <a href="https://github.com/Kumbuka-ai/kumbuka-worklist/releases"><img src="https://img.shields.io/github/v/release/Kumbuka-ai/kumbuka-worklist?style=flat-square&color=15233F&label=release" alt="Release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-FF5B1F?style=flat-square" alt="License: AGPL-3.0-only"></a>
  <a href="https://sonarcloud.io/summary/new_code?id=Kumbuka-ai_kumbuka-worklist"><img src="https://sonarcloud.io/api/project_badges/measure?project=Kumbuka-ai_kumbuka-worklist&metric=alert_status" alt="Quality Gate Status"></a>
  <img src="https://img.shields.io/badge/Java-21-15233F?style=flat-square&logo=openjdk&logoColor=white" alt="Java 21">
  <img src="https://img.shields.io/badge/Quarkus-3.33-15233F?style=flat-square&logo=quarkus&logoColor=white" alt="Quarkus 3.33">
  <img src="https://img.shields.io/badge/PostgreSQL-row--level%20security-15233F?style=flat-square&logo=postgresql&logoColor=white" alt="PostgreSQL with row-level security">
  <a href="#how-isolation-is-built"><img src="https://img.shields.io/badge/tenant%20isolation-fails%20closed-15233F?style=flat-square&labelColor=FF5B1F" alt="Tenant isolation fails closed"></a>
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> ·
  <a href="#the-work-surface">Work surface</a> ·
  <a href="#the-administration-surface">Administration</a> ·
  <a href="#how-isolation-is-built">Isolation</a> ·
  <a href="#configuration">Configuration</a> ·
  <a href="#development">Development</a> ·
  <a href="#license">License</a>
</p>

---

## What it is

A scope states what it intends to do, as a list of items that are worked
through a process. An item is created, characterised, planned, worked and
terminated; that sequence takes weeks or months, and every step changes the
item. The worklist service holds that list, and records every step in a form
that can be audited afterwards.

The service does not know what an item is *about*. In one estate an item is a
task; in another it is an application, a defect, a fruit tree, an insurance
case. The service fixes the **form** of a list and the meaning of a small
number of questions about it. Everything else -- statuses, item types with
the schemas of their control fields, relation types, workstreams -- is
declared by the scope.

It is the sibling of the [dispatch service](https://github.com/Kumbuka-ai/kumbuka-dispatch)
and the opposite of it in one property: **a worklist item stays plannable
through its open and in-progress phases until it is closed, while a dispatch
object freezes when it is sent.** What an item says -- its content -- freezes
when it is submitted, and is corrected from then on by an addendum beside it.

## Highlights

| | |
|---|---|
| **One verb surface, two doors** | 22 verbs, exposed over REST under `/api/{scope}` and as MCP tools `worklist_<verb>` at `/mcp`; both call the same implementation. |
| **A lifecycle in four phases** | `draft`, `open`, `in_progress`, `closed`, moved by explicit transitions only; every declared status belongs to one phase. |
| **Content freezes, history stays** | An item's content is fixed at submit; corrections are append-only addenda. Relations and references are cancelled with a reason, never deleted. |
| **Planning built in** | Iterations, milestones and workstreams, with `plan` / `unplan` memberships and `advance`. |
| **Every answer says what comes next** | Each answer names under `next` the calls open to the caller in the object's current state, each once by its name on the caller's surface (`call`) with a sentence of what it does (`does`); where a call is made at another address than the answer's -- `plan` of an item, `advance` -- the sentence names that address. A refusal names the state and those calls. |
| **Tenant isolation that fails closed** | ORM filter plus PostgreSQL row-level security with `FORCE`; an unbound session sees nothing. |
| **Operator boundary as a missing grant** | The provider's database role holds no privilege on this schema, and a probe watches that refusal. |
| **Self-hostable** | One container image, configured entirely by `WORKLIST_*` environment variables; no hostname or credential baked in. |

## How it works

```mermaid
flowchart LR
    subgraph Callers
        A["MCP client"]
        R["REST client"]
    end
    A -- "JSON-RPC, POST /mcp" --> M["MCP adapter"]
    R -- "/api/{scope}/..." --> W["REST adapter"]
    M --> V["Verb surface"]
    W --> V
    V --> D["Domain services"]
    D --> DB[("PostgreSQL schema worklist, row-level security")]
    I["OIDC issuer (tenant realm)"] -. "token validation" .-> W
    I -. "token validation" .-> M
```

Both adapters are thin expositions of one verb surface: an omission there is
an omission for both, and neither can add an act the other lacks. Every call
is authenticated against the tenant realm's issuer and bound to the
deployment's tenant before it touches the database.

### The item lifecycle

```mermaid
stateDiagram-v2
    [*] --> draft: create
    [*] --> open: create with submit=true (REST)
    draft --> open: submit
    draft --> [*]: discard
    open --> in_progress: start
    in_progress --> open: return (reason required)
    open --> closed: close
    in_progress --> closed: close (reason required)
    closed --> [*]
```

`create` makes a draft on every surface. The REST create takes
`?submit=true` to submit in the same act; the MCP surface does not carry that
argument and submits in a second call. `discard` deletes a draft, `start` and
`return` move an item into and out of the phase in progress, and `close` ends
it for good. `update` moves an item's status within its phase only; a closed
item takes no write but a booking.

## Quick start

The release workflow publishes a public image for `linux/amd64` to GHCR,
tagged `vX.Y.Z`, `X.Y.Z` and `latest`. The service needs a PostgreSQL
database, a migrating role that is not a superuser, and an OIDC issuer for
the tenant realm:

```bash
docker run --rm -p 8080:8080 \
  -e WORKLIST_DB_JDBC_URL=jdbc:postgresql://db.example:5432/kumbuka \
  -e WORKLIST_DB_PASSWORD=... \
  -e WORKLIST_MIGRATOR_USERNAME=worklist_migrator \
  -e WORKLIST_MIGRATOR_PASSWORD=... \
  -e WORKLIST_OIDC_ISSUER=https://id.example/realms/kumbuka \
  -e WORKLIST_TENANT_ID=00000000-0000-0000-0000-000000000000 \
  ghcr.io/kumbuka-ai/kumbuka-worklist:latest
```

Flyway migrates the `worklist` schema at start-up and creates the runtime
role. Then:

- `GET /q/health` -- health
- `GET /api/declaration` -- the service's declaration of its verbs, arguments and refusals
- `GET /api/whoami` -- who the token says you are
- `POST /mcp` -- the MCP endpoint (JSON-RPC 2.0, protocol `2025-06-18`)

> [!IMPORTANT]
> `WORKLIST_TENANT_ID` has no default, and the service refuses to start
> without it. The role password set by `V2__service_role.sql` is a
> placeholder: rotate it (`ALTER ROLE kumbuka_worklist PASSWORD ...`) on any
> deployment reachable from outside a development machine. See
> [Configuration](#configuration).

## The work surface

The verbs of the worklist scheme, on four views: `item`, `iteration`,
`milestone` and `workstream`.

| Group | Verbs |
|---|---|
| Read | `read`, `query`, `validate`, `history` |
| Write | `create`, `update`, `relate`, `unrelate`, `tag_attach`, `tag_detach`, `book`, `addendum` |
| Item transitions | `submit`, `discard`, `start`, `return`, `close` |
| Planning | `plan`, `unplan`, `advance` |

On MCP each verb is the tool `worklist_<verb>`. On REST the verb is expressed
by method and path:

| REST form | Verb |
|---|---|
| `POST /api/{scope}/{view}` | `create` (`Idempotency-Key` header; `?submit=true` on items) |
| `GET /api/{scope}/{view}` | `query` (filters as query parameters, `filter.fields.<name>` for a control field, plus `page_size`, `after`, `sort`, `direction`; `sort=fields.<name>` on items) |
| `GET /api/{scope}/{view}/{id}` | `read` |
| `GET /api/{scope}/item/{id}:history` | `history` of one control field (`field`, `page_size`, `after`) |
| `PATCH /api/{scope}/{view}/{id}` | `update`, with `If-Match` |
| `POST /api/{scope}/{view}/{id}:{verb}` | the transitions and the other item verbs |
| `POST /api/{scope}/{view}:{verb}` | `validate`, `advance` |
| `POST` / `DELETE /api/{scope}/{view}/{id}/{member}` | `plan` / `unplan` |

Verbs that belong to other services (`send`, `append`, `digest`, `abandon`,
`block`, `resume`, `consume`) are not offered, but a call naming one is
answered with a typed refusal rather than "unknown".

Every verb call into a scope requires a permission granted by the realm roles
of the caller's token. Which role grants which permission, and how a refused
call is answered, is in
[docs/roles-and-permissions.md](docs/roles-and-permissions.md).

<details>
<summary><b>Fields by phase, addenda, and cancelled edges</b></summary>

The phase decides which fields `update` may change. An item's content -- its
title, its description and its acceptance criteria -- is written in a draft
alone; its classification -- its item type and its workstream -- in a draft
and an open item; everything else, its status within
the phase included, until it closes. A change to a frozen field is refused by
state, and the refusal names `addendum` among the open calls; a value sent
back as it is held is taken in every phase, so a read answer may go back as it
came.

`addendum` writes an append-only text on an open item or one in progress,
with its author and time, and `read` answers the addenda under `addenda` in
the order they were written. Like the tag calls and `book`, it presents no
conflict token and moves neither the item's token nor its change time.

References and relations are cancelled, never deleted. `unrelate` takes a
mandatory `reason` and cancels the edge: the row stays, with its end time,
the caller as the one who ended it, and the reason. An `update` whose
`references` or `relations` leave an entry out cancels that entry the same
way, without a reason; references are matched by their content, label and
target, so no entry is ever rewritten into another. Cancelling is open on a
draft and an open item; in progress the two lists only grow, `unrelate` is
refused by state, and whoever needs to cancel returns the item first.
`relate` on a cancelled edge makes the same row active again.

`read` and `query` answer the active entries alone, with
`cancelled_references_count` and `cancelled_relations_count`; `read` with
`cancelled=all` answers the cancelled entries too, under
`cancelled_references` and `cancelled_relations`, each with `ended_at`,
`ended_by` and `end_reason` where recorded. A cancelled blocking edge counts
nowhere: `validate` walks the active edges only.

</details>

## The administration surface

Where a scope is modelled: its statuses with their phase and predicates, the
optional predicates and properties it uses, its item types with every version
of their schemas (read here; declared, defined and put in force by the calls
`type_declare`, `define` and `activate` under `worklist.schema.manage`), its
relation types, its workstreams and its default column set. It is **not part
of the work surface**: no MCP tool reaches it, no verb names its calls, and
`GET /api/declaration` does not carry them. An agent working a scope does not
change the scope's model through the surface it works on.

It is REST only, under the literal segment `admin` after the scope. Resources,
not verbs: GET reads a collection, POST declares into it, DELETE withdraws,
PATCH changes under `If-Match`.

| Path under `/api/{scope}/admin/` | Calls |
|---|---|
| `statuses`, `statuses/{name}` | GET, POST; DELETE withdraws a status |
| `usages` | GET, POST (`reviewed`, `approved`, `verified`, `priority`, `severity`) |
| `types` | GET: every item type with every version of its schema |
| `relation-types`, `relation-types/{name}` | GET, POST (`duplicate_of` with its `target_status`); DELETE withdraws |
| `workstreams`, `workstreams/{number}` | POST; PATCH changes the description or renames the token; DELETE withdraws |
| `settings` | GET; POST opens the scope in this service with its views; PATCH writes `default_columns` |

<details>
<summary><b>Validation and permissions</b></summary>

Every call goes through the same domain services the verbs use. A status
whose predicates contradict each other is refused and nothing is written;
`duplicate_of` takes a target status that is declared, not withdrawn, closed
and not successful; a workstream is renamed only while nothing points at it.
No call changes a declared status or renames a relation type: a declared
value in use is withdrawn, never retyped.

Every call of this surface, a read of the model included, needs
**`worklist.vocabulary.manage`**, which among the system roles the `owner`
alone holds. A caller holding other permissions of the worklist is refused
with `ROLE_INSUFFICIENT`, one holding the read permission alone with
`SCOPE_READ_ONLY`; a write into a locked scope is refused with
`SCOPE_LOCKED`. A caller who cannot see the scope gets `NOT_FOUND`, as on the
work surface. See [docs/roles-and-permissions.md](docs/roles-and-permissions.md).

</details>

## How isolation is built

Five mechanisms, each of which can be removed independently and each of which
has a probe that watches it fail.

- **Two enforcement layers.** The ORM filters every statement it builds on
  the tenant. PostgreSQL's row-level security filters everything else: raw
  SQL, native queries, any path around the ORM. `OrmTenantFilterAloneIT`
  observes the ORM filter working with the policy switched off, and the
  conformance kit's `RowLevelSecurityProbe` and `FailClosedProbe` observe the
  policy on every tenant-bound table, so neither can be quietly inert.
- **The policy fails closed.** The predicate compares `tenant_id` against
  `current_setting('app.tenant_id', true)`. When nothing bound it, the
  comparison is against NULL and matches no row: a transaction that forgot to
  bind a tenant sees nothing rather than everything, and a write it attempts
  is refused rather than silently dropped.
- **`FORCE`, not just `ENABLE`.** `ENABLE ROW LEVEL SECURITY` exempts the
  table's owner, and the owner here is the migrating role every DML migration
  runs as. Without `FORCE` a backfill would read and write across every
  tenant. The conformance kit's `RowLevelSecurityProbe` measures every
  tenant-bound table for a forced policy against the image.
- **The runtime role's privileges are enumerated, not implied.** See below.
- **The operator boundary is a missing GRANT.** No privilege exists that
  would let the provider's role read an item: the enforcing artifact is a
  line that does not exist. The conformance kit's `MissingGrantProbe`
  observes the refusal against the image, from the catalogue, so it cannot be
  attributed to row-level security.

<details>
<summary><b>Roles, and why the runtime role owns nothing</b></summary>

| Role | Holds | Why |
| --- | --- | --- |
| `kumbuka_worklist` | `USAGE` on the schema; table privileges named one table at a time; `SELECT` on one platform view | The service connects as this and nothing else. Neither superuser nor `BYPASSRLS` -- either would make every policy in the schema inert. It **owns nothing anywhere.** |
| the migrating role | `CREATEROLE`, `CREATE` on the database, and ownership of the schema and everything in it | Creating the service role is the one privileged act the migration set performs. Superuser would additionally confer `BYPASSRLS` and make a migration's own DML untestable. |
| the provider role | nothing here | The operator boundary. |

Ownership would hand the runtime role the full privilege set on every relation
it owns -- `DELETE`, `INSERT`, `REFERENCES`, `SELECT`, `TRIGGER`, `TRUNCATE`,
`UPDATE` -- implicitly, with no grant anywhere to show for it, the Flyway
history table included.

**`TRUNCATE` is why that matters.** It bypasses row-level security
completely, independently of every policy and of whether `app.tenant_id` is
bound. A runtime role holding it could empty a tenant-scoped table across the
tenant boundary, and no part of the isolation apparatus would see it happen.

So this service enumerates instead. A table added by a later migration
receives no privilege automatically; a migration that forgets its grant
produces a service that cannot read its own new table, which is loud and
immediate. Drift is caught by the conformance kit's `ServiceRolePrivilegeProbe`,
which reads the catalog against the image and holds it, in both directions,
against the privileges the probe fixture names per table
(`backend/src/test/resources/kumbuka-guards-probe.yaml`, `database.grants`):

- exactly `SELECT`, `INSERT`, `UPDATE` on every domain table, with `DELETE`
  only where a verb genuinely deletes -- an item's tags for `tag_detach`, and
  a draft with its references, criteria and relations for `discard` -- and
  never `TRUNCATE`, `TRIGGER` or `REFERENCES`;
- exactly `SELECT` and `INSERT` on the two append-only tables, the fulfilment
  ledger and the addenda of an item, so that nothing in them can be changed
  or removed;
- nothing whatever on `flyway_schema_history`, which belongs to the migrator;
- and that the runtime role owns nothing, so the privileges above are grants
  rather than an owner's implicit set.

The kit's `ServiceRoleConformanceProbe` then asks the whole catalog whether
the role holds anything outside its own schema but the platform's published
views, which also covers any other service sharing the database.
`SchemaRelationInventoryIT` holds which relations the schema is supposed to
have, and that the retired lease table stays gone.

</details>

## Configuration

Configuration is environment variables with a `WORKLIST_` prefix; the full
set and its development defaults are in
[`backend/src/main/resources/application.properties`](backend/src/main/resources/application.properties).
The image contains no hostname and no credential beyond development
placeholders.

| Variable | Default | Meaning |
|---|---|---|
| `WORKLIST_DB_JDBC_URL` | `jdbc:postgresql://localhost:5432/kumbuka` | The database, for the service and for Flyway |
| `WORKLIST_DB_USERNAME` | `kumbuka_worklist` | The runtime role |
| `WORKLIST_DB_PASSWORD` | development placeholder | Its password |
| `WORKLIST_MIGRATOR_USERNAME` | `postgres` | The migrating role (needs `CREATEROLE` and `CREATE` on the database, must not be a superuser in a real deployment) |
| `WORKLIST_MIGRATOR_PASSWORD` | `postgres` | Its password |
| `WORKLIST_OIDC_ISSUER` | `http://localhost:8180/realms/kumbuka` | The tenant realm's issuer URL |
| `WORKLIST_OIDC_CLIENT_ID` | `kumbuka-worklist` | The OIDC client id |
| `WORKLIST_OIDC_AUDIENCE` | `kumbuka-worklist` | The audience tokens must carry; set and empty, the service refuses to start |
| `WORKLIST_TENANT_ID` | **none** | The tenancy axis of this deployment; unset or empty, the service refuses to start |

The service listens on port `8080`.

<details>
<summary><b>Why the tenant id and the audience are refused when empty</b></summary>

**`WORKLIST_TENANT_ID` has no default and the service will not guess one.**
It is the one value in this configuration that no later layer can check: the
ORM filter, the session binding and the row-level-security policy all enforce
the axis they are handed, so a guessed tenant id is enforced perfectly, on
somebody else's data. An unset variable and an empty one are both refused at
start-up with a message naming the variable -- an empty one explicitly,
because `docker compose` substitutes the empty string for a variable that is
not set, and an expression default does not apply to it.

**`WORKLIST_OIDC_AUDIENCE` set and empty is refused too.** Its default
applies only where the variable is absent; an empty audience validates no
token, so the start-up check refuses it.

</details>

**Logging.** One line per completed write at INFO, naming the verb and the
address; every refusal at DEBUG, by its code; ERROR only for an unexpected
failure, with the reference the caller is given. No line carries what a
caller sent. Every line carries the call's request id, taken from
`Kumbuka-Request-Id` where it is a UUID, minted otherwise, and returned in the
same header.

## Development

Requirements: JDK 21, Maven 3.9, and Docker for the integration suite.

The build resolves the permission-check libraries
(`ai.kumbuka:kumbuka-security-*`) from the GitHub Packages registry of
[kumbuka-server](https://github.com/Kumbuka-ai/kumbuka-server). GitHub
Packages requires authentication even for public packages, so your Maven
`settings.xml` needs a server with the id `github` and a token with
`read:packages`.

```bash
cd backend
mvn verify                       # unit tests and the full integration suite
docker build --build-context app=target/quarkus-app -t kumbuka-worklist .
```

The `--build-context app=...` form packages the build you just tested, as CI
and the release do; without it, the Dockerfile compiles in its own Maven
stage.

The suite has three kinds of test, told apart by the class name's suffix and
enforced by the conformance kit's `TestTaxonomyProbe`:

| Suffix | Runs under | What it is |
|---|---|---|
| `*Test` | Surefire | One class or a few plain classes; no container, no CDI, no mocks |
| `*ModuleTest` | Surefire | A component against mocked interfaces |
| `*IT` | Failsafe | Against a real PostgreSQL in a Testcontainers container, either the running service as a `@QuarkusTest` or a probe that drives the database directly |

The integration suite starts PostgreSQL 16 and Keycloak containers of its own
through Testcontainers. It is **not** behind a profile: every guarantee this
service makes is a statement about a running database or a running identity
provider, and a gate that has to be switched on is one that will be found
switched off. Coverage from both plugins is merged by JaCoCo into
`target/site/jacoco`.

The rules every Kumbuka service shares are checked by the conformance kit
[kumbuka-guards](https://github.com/Kumbuka-ai/kumbuka-guards), pinned in
`backend/pom.xml` in test scope and never part of the image. Surefire finds its
static probes in the kit's artefact and runs them against the guard profile
`backend/src/test/resources/kumbuka-guards.yaml`, which names every departure
the service declares with its reason; the probes that read the declaration run
after the integration tests, and the probe of the packaged program after
`package`. The code that has to be the same in every service -- the tenancy
template, the types of the log facades, the page, the canonical JSON of the
declaration's version -- is a copy the kit's sync tool writes and the kit's
drift probe holds to its source:

```bash
cd backend
mvn org.codehaus.mojo:exec-maven-plugin:3.5.0:java \
    -Dexec.mainClass=ai.kumbuka.guards.templates.TemplateSync \
    -Dexec.classpathScope=test
```

Such a copy is never changed by hand.

### CI and releases

| Workflow | What it does |
|---|---|
| [`ci.yml`](.github/workflows/ci.yml) | `mvn verify`, image build from the tested build, image scan, code quality |
| [`security.yml`](.github/workflows/security.yml) | The shared security gates of [workflows](https://github.com/Kumbuka-ai/workflows) |
| [`release.yml`](.github/workflows/release.yml) | On a `vX.Y.Z` tag: the suite at the tag, then the image to `ghcr.io/kumbuka-ai/kumbuka-worklist` and the library jar `ai.kumbuka:kumbuka-worklist` with its `declaration.json` to GitHub Packages; a published version is never published again |
| [`docs-fragment-check.yml`](.github/workflows/docs-fragment-check.yml) | Checks the release's documentation fragment when the release workflow changes |

## Project layout

```text
backend/
  src/main/java/ai/kumbuka/worklist/
    adapter/      REST and MCP expositions, wire payloads
    surface/      the verb surface, declaration, refusal catalogue
    domain/       items, planning, vocabulary, number space
    repository/   database access
    tenancy/      tenant binding, RLS session setting, start-up guards
    platform/     system roles, scope directory
  src/main/resources/db/migration/   Flyway migrations of the worklist schema
  Dockerfile
docs/             roles and permissions, the data model of the store line
scripts/          SQL helpers (a read-only reporting view)
```

Every table and column of the schema, with its type, its keys and the
privileges of the runtime role, is described in
[docs/data-model/store-line.md](docs/data-model/store-line.md); a test applies
the migrations and holds the document to what the database then shows.

## Part of Kumbuka

| Repository | What it is |
|---|---|
| [kumbuka](https://github.com/Kumbuka-ai/kumbuka) | Start here: what Kumbuka is, its concepts and documentation |
| [kumbuka-server](https://github.com/Kumbuka-ai/kumbuka-server) | The core management service: scopes, members, settings and the tenancy directory |
| [kumbuka-memory](https://github.com/Kumbuka-ai/kumbuka-memory) | Memory service: curated rules, decisions and conventions |
| [kumbuka-dispatch](https://github.com/Kumbuka-ai/kumbuka-dispatch) | Dispatch service: commissioned work and its returns |
| [kumbuka-worklist](https://github.com/Kumbuka-ai/kumbuka-worklist) **(this repository)** | Worklist service: the inventory of what is to be done |
| [kumbuka-documents](https://github.com/Kumbuka-ai/kumbuka-documents) | Documents service: documents filed in the folders of a scope |
| [kumbuka-guards](https://github.com/Kumbuka-ai/kumbuka-guards) | Conformance kit: one set of guards run against every service |
| [kumbuka-designsystem](https://github.com/Kumbuka-ai/kumbuka-designsystem) | Design tokens, components and rules for the Kumbuka interfaces |
| [cimd-proxy](https://github.com/Kumbuka-ai/cimd-proxy) | OAuth 2.1 server that lets MCP clients connect by URL alone |
| [workflows](https://github.com/Kumbuka-ai/workflows) | Shared CI security gates as reusable GitHub workflows |

## License

Licensed under the GNU Affero General Public License v3.0 only
(AGPL-3.0-only). See [LICENSE](LICENSE).

© 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
