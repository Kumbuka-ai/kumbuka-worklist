<!--
Copyright (c) 2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->

# Architecture of kumbuka-worklist

This document describes the worklist service as its code stands in this
repository. Every statement names its source: a path in this repository, in
parentheses, or a public document. Paths of Java classes are given below
`backend/src/main/java/ai/kumbuka/worklist/` as `<package>/<Class>.java`;
paths of migrations below `backend/src/main/resources/db/migration/`; paths of
tests below `backend/src/test/java/ai/kumbuka/worklist/`. The diagrams are
rendered from [workspace.dsl](workspace.dsl) and are never edited by hand.

## Purpose and state

The service holds what a scope intends to do as a list of **items**, each
moved through four phases -- `draft`, `open`, `in_progress`, `closed` -- by
explicit transitions (`domain/Phase.java`, `domain/ItemService.java`). Around
the items it keeps the planning of a scope -- workstreams, milestones and
iterations (`domain/PlanningService.java`, `domain/WorkstreamService.java`,
`V2__vocabulary_and_planning.sql`) -- and the vocabulary a scope declares:
statuses with their phase, relation types, optional properties, item types
with the versions of their schemas (`domain/VocabularyRegistry.java`,
`domain/ItemTypeService.java`, `V3__item_types_and_schema_versions.sql`).

What is built at this commit:

- **23 verbs**, each declared once with its name, arguments, refusals and
  effect class (`surface/SurfaceDeclaration.java`), served on REST and on MCP
  through one entry (`surface/VerbSurface.java`). Seven verbs of other
  services (`send`, `append`, `digest`, `abandon`, `block`, `resume`,
  `consume`) are answered with a typed refusal instead of "unknown"
  (`surface/SurfaceDeclaration.java`, the list beside the verbs).
- **The life of an item**: `create` writes a draft; `submit` makes it open;
  `discard` deletes a draft; `start`, `return` and `close` move it on
  (`domain/ItemService.java`). The content of an item freezes at submit and is
  supplemented by append-only addenda (`domain/AddendumService.java`,
  `V4__items.sql`, table `item_addendum`). References and relations are
  cancelled with an end time and a reason, never deleted (`V4__items.sql`,
  columns `ended_at`, `ended_by`, `end_reason`).
- **Control fields** of seven types on items, typed by the version of the
  item's type in force at its submit, written as acts and never changed
  (`domain/ControlFieldService.java`, `domain/CommunityControlFieldTypeCheck.java`,
  `V5__acts_and_control_field_values.sql`), each write of an item recorded as
  an act with its actor, path, permission and authentication level
  (`V6__schema_acts_and_act_provenance.sql`).
- **Planning**: `plan`, `unplan` and `advance` of items in iterations, at most
  100 open iterations per scope and 1,000 memberships per iteration, both
  constants of the code (`domain/PlanningService.java`,
  `OPEN_ITERATIONS_PER_SCOPE`, `MEMBERSHIPS_PER_ITERATION`).
- **An administration surface** on REST alone for the vocabulary of a scope
  (`surface/AdministrationSurface.java`, `adapter/rest/AdministrationResource.java`).
- **Six extension points**: interfaces with one default each, which a build
  that composes this service may replace (see [Interfaces](#interfaces)).

This is the community edition. Its type check refuses the field types
`record` and `versioned_ref` and every schema entry that names a parent
(`domain/CommunityControlFieldTypeCheck.java`); the store carries the columns
of such a tree all the same (see [Data model](#data-model)). It knows no
protection class of a field and no role per scope: permissions come from a
fixed mapping of realm roles, tenant-wide (`platform/SystemRoles.java`,
[docs/roles-and-permissions.md](../roles-and-permissions.md), section 6).

The service holds no scope table of its own: scopes and tags are the
platform's, read through two views (`platform/ScopeDirectory.java`,
`repository/ScopeAccessRepository.java`, `repository/TagRepository.java`).

## Context

![Context](diagrams/context.svg)

| Neighbour | What it does with the service | Protocol | Source |
|---|---|---|---|
| Person | keeps, plans and works items and models a scope, through a console or a program | REST, JSON | `adapter/rest/WorklistResource.java`, `adapter/rest/AdministrationResource.java` |
| Assistant or agent | reads, files and works items as the tools `worklist_<verb>` | MCP (JSON-RPC 2.0), or REST with the header `Kumbuka-Surface: assistant` | `adapter/mcp/McpAdapter.java`, `adapter/rest/SurfaceHeaderFilter.java` |
| Operator | configures and starts the image, opens a scope before anyone can call it, moves a stock of the previous migration line | environment variables; `psql` | `backend/src/main/resources/application.properties`, `backend/src/main/resources/db/bootstrap/bootstrap-scope.sql`, [migration/README.md](../../migration/README.md) |
| OIDC issuer | issues the bearer tokens of the tenant realm; the service checks issuer and audience and takes the subject as principal | OIDC | `application.properties` (`quarkus.oidc.*`) |
| kumbuka-server | publishes the views `platform.scope_access` and `platform.tag_access` in the database the service shares; the service holds `SELECT` on them and nothing else of the platform | SQL over JDBC | `repository/ScopeAccessRepository.java`, `repository/TagRepository.java`, `backend/src/test/resources/kumbuka-guards-probe.yaml` (`database.grants` and the comment above it: the probe database applies the platform's migration chain of kumbuka-server, which `backend/pom.xml` unpacks in the execution `unpack-platform-chain`) |

Beyond the token check, in which the OIDC extension of Quarkus fetches the
issuer's metadata and keys, the service calls no other service over HTTP and
emits or consumes no events: `backend/pom.xml` carries no messaging
extension, and no main source or the POM names an HTTP client, a queue or a
broker (`backend/src/main` and
`backend/pom.xml`, searched for `RestClient`, `java.net.http`, `HttpClient`,
`kafka`, `amqp`, `rabbit`, `jms`, `reactive-messaging`, `@Incoming`,
`@Outgoing` and `pg_notify`).

## Container

![Containers](diagrams/container.svg)

| Container | What it is | Source |
|---|---|---|
| kumbuka-worklist | one Quarkus 3.33 application on Java 21, shipped as the container image `ghcr.io/kumbuka-ai/kumbuka-worklist` on `eclipse-temurin:21-jre-alpine`, listening on port 8080, running as user 1000 | `backend/pom.xml` (`quarkus.platform.version`), `backend/Dockerfile`, `.github/workflows/release.yml` |
| worklist schema | the PostgreSQL schema `worklist`, migrated by the service at start under a migrating role of its own | `application.properties` (`quarkus.flyway.*`), `backend/src/main/resources/db/migration/` |

The Dockerfile takes the tested build as a named context
(`--build-context app=...`), so CI and the release ship the build the suite
ran on; without that context it compiles in its own Maven stage
(`backend/Dockerfile`, stage `app`). Each release also publishes the
application as the library `ai.kumbuka:kumbuka-worklist` with its declaration
as the attached artefact `json:declaration`, for builds that compose on top of
the service (`.github/workflows/release.yml`, `backend/pom.xml`, profile
`declaration`).

The service connects at run time as the role `kumbuka_worklist`, which `V1`
creates where it is absent, with a placeholder password, and refuses where it
carries superuser or `BYPASSRLS`; it migrates as a separate role that `V1`
refuses when it carries superuser or `BYPASSRLS` (`V1__schema_and_roles.sql`,
`application.properties`).

## Components

![Components](diagrams/components.svg)

One component per package of `backend/src/main/java/ai/kumbuka/worklist/`.
The arrows of the diagram are the imports between the packages at this commit.

| Package | What it holds | Depends on |
|---|---|---|
| `adapter.rest` | the REST resources under `/api`: the verbs, the administration surface, the declaration and whoami; the request id, the surface header, the reserved scope names and the mapping of refusals to HTTP | `adapter.payload`, `surface`, `domain`, `tenancy` |
| `adapter.mcp` | the MCP endpoint `POST /mcp`, JSON-RPC 2.0 without an MCP library, and the tool list | `adapter.payload`, `surface`, `domain`, `tenancy` |
| `adapter.payload` | one record per answer and refusal body and per part of the JSON-RPC envelope, and the configuration of the JSON mapper | `surface`, `domain` |
| `surface` | the two entries the adapters call (verbs and administration); the declaration of the verbs, the doors with their permissions, the refusal catalogue, the texts and the start-up guards | `domain`, `platform`, `tenancy` |
| `domain` | the services, the entities, the replaceable parts and their community defaults | `repository`, `tenancy` |
| `repository` | the statements of the services against the store and the reads of the platform views | `domain`, `tenancy` |
| `platform` | the scope directory, the system roles and the facts of a call | `domain`, `repository`, `tenancy` |
| `tenancy` | the configured tenant, its binding to every transaction and migration, and the guard that refuses a start without it | nothing of this service |

The direction is acyclic except for `domain` and `repository`, which import
each other: the repository maps the entities of the domain, and the domain
services call the repositories. `tenancy` imports no package of the service,
and `surface` imports no adapter (the imports in
`backend/src/main/java/ai/kumbuka/worklist/`). The probe
`PackageDirectionProbe` of the conformance kit
[kumbuka-guards](https://github.com/Kumbuka-ai/kumbuka-guards), in the version
0.1.7 that `backend/pom.xml` pins (`kumbuka-guards.version`), runs on every
build and rejects three things: a cycle between packages of any length other
than the one of `domain` with `repository`, a dependency of `tenancy` on any
package of the service, and a dependency of `surface` on an adapter (the kit's
[CATALOGUE.md](https://github.com/Kumbuka-ai/kumbuka-guards/blob/v0.1.7/CATALOGUE.md),
row `layers.PackageDirectionProbe`). It does not check that the other arrows of
the diagram exist.

## Interfaces

**The verbs.** All 23 verbs are declared in `surface/SurfaceDeclaration.java`;
the permission each door checks is in `surface/ScopeEntrance.java`, and the
catalogue of permissions in `domain/WorklistPermission.java`. The service
serves the complete, machine-readable declaration at `GET /api/declaration`
(`adapter/rest/DeclarationResource.java`, `surface/DeclarationDocument.java`,
`shape_version` `"3"`); it is the reference of every argument, answer and
refusal, and this document does not copy it. A declaration that is incomplete
refuses the start (`surface/DeclarationGuard.java`). Which role grants which
permission, and how a refused call is answered, is
[docs/roles-and-permissions.md](../roles-and-permissions.md).

**REST**, under `/api/{scope}` (`adapter/rest/WorklistResource.java`): object
paths `/api/{scope}/{view}` and `/api/{scope}/{view}/{id}` on the four views
`item`, `iteration`, `milestone` and `workstream` (`domain/Selector.java`), a
verb that is not plain CRUD as a colon segment
(`adapter/rest/CustomMethod.java`), the conflict token in `If-Match` and the
idempotency key in `Idempotency-Key`. `create` of an item takes `?submit=true`
on REST alone; the MCP surface does not carry that argument
(`surface/SurfaceDeclaration.java`, `SUBMIT_ARGUMENT`), so an assistant
submits in a second call after reading back what it wrote. The route table is
in the [README](../../README.md#the-work-surface).

**The administration surface**, under `/api/{scope}/admin`
(`adapter/rest/AdministrationResource.java`, `surface/AdministrationSurface.java`):
statuses, usages, item types (read), relation types, workstreams and
settings, as resources. No MCP tool reaches it and the declaration does not
carry it. The kit's probes of row C1.6 reject a class of `adapter.mcp` that
reaches `AdministrationSurface` (the kit's
[CATALOGUE.md](https://github.com/Kumbuka-ai/kumbuka-guards/blob/v0.1.7/CATALOGUE.md),
row C1.6, probes `EntryPathProbe` and `VerbSurfaceConformanceProbe`). Every call needs `worklist.vocabulary.manage`
([docs/roles-and-permissions.md](../roles-and-permissions.md), section 2).

**MCP**, `POST /mcp` (`adapter/mcp/McpAdapter.java`): JSON-RPC 2.0, protocol
version `2025-06-18`, the methods `initialize`, `ping`, `tools/list` and
`tools/call`, one tool `worklist_<verb>` per verb, generated from the
declaration (`adapter/mcp/McpTools.java`). The endpoint exists unless the build
sets `kumbuka.local-mcp.enabled=false` (`@IfBuildProperty` on `McpAdapter`).

**Self-description.** Beside the declaration the service answers
`GET /api/whoami`, the caller as the service sees it
(`adapter/rest/WhoamiResource.java`), and `/q/health`, served by the SmallRye
Health extension without checks of the service's own
(`application.properties`, `quarkus.smallrye-health.root-path`;
`backend/pom.xml`). The two literal names `declaration` and `whoami` are
refused as scope names (`adapter/rest/ReservedScopeFilter.java`).

**Refusals.** One envelope on both surfaces, from one catalogue
(`surface/RefusalCode.java`, `surface/RefusalCatalogue.java`), mapped to HTTP
in `adapter/rest/RefusalMapper.java` and to a tool result in
`adapter/mcp/McpAdapter.java`. A catalogue without a message or remedy for a
code refuses the start (`surface/RefusalCatalogueGuard.java`).

**Request id.** `Kumbuka-Request-Id` is taken where it is a UUID and minted
otherwise, put into the logging context under `request_id` for the call, and
returned (`adapter/rest/RequestIdFilter.java`; `application.properties`,
`quarkus.log.console.format`).

**Extension points.** Five interfaces of this repository have one default
each, a plain `@ApplicationScoped` bean; a build that composes the service
replaces one with a CDI alternative with a priority, which Quarkus resolves
when the application is built
([Quarkus CDI reference](https://quarkus.io/guides/cdi-reference); for
example the documentation of `domain/ControlFieldTypeCheck.java`). The sixth is
an interface of the shared security library `ai.kumbuka:kumbuka-security-contract`
(`backend/pom.xml`), for which this repository carries a `@DefaultBean`.

| Interface | What it decides | Default here |
|---|---|---|
| `domain/ControlFieldTypeCheck.java` | whether the values of an act and a version `define` would write are admissible | `domain/CommunityControlFieldTypeCheck.java`: the seven types, lists of at most 1,000 elements, no entry with a parent, no member a build adds |
| `domain/ControlFieldReadFilter.java` | how a control field value is answered to a caller, and whether a caller may list by a field | `domain/CommunityControlFieldReadFilter.java`: every value as it stands, every field listable |
| `domain/ControlFieldAdditionalStorage.java` | what a build stores beside an act or a version, in its transaction | `domain/CommunityControlFieldAdditionalStorage.java`: nothing |
| `domain/CallerFactsSource.java` | the subject and the rights the read filter is told for one scope | `domain/CommunityCallerFactsSource.java`: the subject and the permissions the call was decided on |
| `surface/SchemaAdditions.java` | the members, field types, permissions and value forms a build adds to the declaration of `define` | `surface/CommunitySchemaAdditions.java`: none |
| `CallFactsSource` of `ai.kumbuka.security.contract` | the facts of a call the permission check decides on: subject, roles, permissions, scopes, tenant | `platform/CommunityCallFacts.java` (`@DefaultBean`): from the verified token and the platform's scope view |

The replacement is exercised by the tests: `domain/ReplaceablePartsIT.java`
runs the service with `domain/ReplacedTypeCheck.java`,
`domain/ReplacedReadFilter.java` and `domain/ReplacedAdditionalStorage.java`;
`domain/CallerFactsSourceIT.java` with `domain/ScopedCallerFactsSource.java`;
`domain/SchemaAdditionsIT.java` with `domain/AddedSchemaMembers.java`;
`domain/ReadFilterFactsIT.java` with `domain/NamedCallFacts.java`. The full
contract of each part, as it stands today, is written out in the
[README](../../README.md#what-the-community-edition-does-not-carry).

## Data model

The store is the schema `worklist`. Its tables, columns, keys, policies and
grants are written by the migration line `V1` to `V9` in
`backend/src/main/resources/db/migration/`; Hibernate only validates the
mapping (`application.properties`,
`quarkus.hibernate-orm.database.generation=validate`). After `V9` it holds 32
tables in groups:

| Group | Tables | Created in |
|---|---|---|
| views and numbers | `selector`, `number_space` | `V2` |
| vocabulary | `item_status`, `relation_type`, `scope_usage`, `scope_setting`, `view_preference` | `V2` |
| planning | `workstream`, `milestone`, `iteration` | `V2` |
| idempotency | `idempotency_key` | `V2` |
| item types and schemas | `item_type`, `type_schema_version`, `enumeration`, `enumeration_value`, `control_field` | `V3` |
| item | `item`, `item_reference`, `item_relation`, `item_criterion`, `item_fulfilment`, `item_addendum`, `item_tag`, `iteration_membership` | `V4` |
| acts and values | `item_act`, `field_value`, `item_field_list`, `item_field_list_element`, `item_field_value`, `item_field_member`, `item_draft_fields` | `V5` |
| acts on a schema | `item_type_act` | `V6` |

`V1` checks the migrating role, creates the runtime role where it is absent,
grants it `USAGE` on the schema and creates the trigger functions; it creates
no table (`V1__schema_and_roles.sql`). `V7` drops two partial unique indexes of `V5`
and creates them again under their names with `member_field_id` in the key,
an exception to the additive rule named in its header
(`V7__member_keyed_parent_uniqueness.sql`). `V8` widens four checks by the act
kind and path `import`, which the cut-over copy writes and no call of the
service does (`V8__import_act.sql`, `architecture/ImportActLiteralTest.java`).
`V9` adds the nullable column `item.due_date` and a partial index
(`V9__item_due_date.sql`). The header of `V1` states that the line's
migrations are additive and N-1 compatible from its first deployment on.

**Why values are kept twice.** The values of control fields are written with
their act and never changed (`field_value`, `item_field_list`,
`item_field_list_element`); a projection per item holds the values in force
(`item_field_value`, `item_field_member`), written in the transaction of the
act, so that a listing filters and sorts on the projection instead of reading
every act (`V5__acts_and_control_field_values.sql`, header). Acts on one item
are ordered by their id under a lock on the row of the item
(`V5__acts_and_control_field_values.sql`, header; `repository/ItemRepository.java`,
`PESSIMISTIC_WRITE`). Two first uses of one idempotency key are serialised by
`pg_advisory_xact_lock`, because no row exists yet to lock
(`repository/SpentKeyRepository.java`).

**The tables of control fields follow the store of the dispatch service.**
`control_field`, `enumeration`, `enumeration_value`, `field_value`,
`item_field_list` and `item_field_list_element` carry the names, columns,
checks and keys of the store line of
[kumbuka-dispatch](https://github.com/Kumbuka-ai/kumbuka-dispatch) at a
pinned commit, with the differences named in the headers of `V3` and `V5`;
`store/StoreLineParityIT.java` applies both lines and fails on any
difference its list does not admit, and `store/TemplateLinePinTest.java`
holds the copy of the dispatch line byte for byte to that commit. The
structure of a record (`control_field.parent_field_id`,
`item_field_list_element.parent_element_id`, `node_kind`, `member_field_id`,
`typed_field_id`) stands in the store although the community type check
refuses records (`V3`, `V5`; `domain/CommunityControlFieldTypeCheck.java`).

**Columns without effect.** `scope_setting` carries
`max_planned_iterations`, `warn_planned_iterations`,
`max_memberships_per_iteration` and `warn_memberships_per_iteration`
(`V2__vocabulary_and_planning.sql`); the bounds of planning are constants of
`domain/PlanningService.java`, and no main source reads the four columns
(`backend/src/main/java`, searched for the column names; `domain/ScopeSetting.java`
names them in its documentation alone).

**Tenancy in the store.** Every table carries `tenant_id` and `scope_id`;
row-level security is enabled and forced on all 32 tables, each with one
policy that compares `tenant_id` with `current_setting('app.tenant_id', true)`
and so matches no row when nothing bound a tenant (`V1__schema_and_roles.sql`,
header, and the policy beside each table in `V2` to `V6`). The ORM filters on
the tenant as a second layer (`application.properties`,
`quarkus.hibernate-orm.multitenant=DISCRIMINATOR`;
`tenancy/HibernateTenantResolver.java`).

**Who executes statements.** `repository` holds the statements of the
services. `tenancy` executes one statement of its own in two places: it binds
the tenant with `set_config('app.tenant_id', ...)` on the transaction
(`tenancy/TenantDatabaseBinding.java`) and on the connection of each
migration (`tenancy/TenantMigrationCallback.java`); these are the two native
statements outside `repository` that the guard profile declares
(`backend/src/test/resources/kumbuka-guards.yaml`, `RawSqlArchitectureProbe`).

**Grants.** The runtime role holds `USAGE` on the schema and the table
privileges each migration writes out beside its table, never `TRUNCATE`,
`REFERENCES` or `TRIGGER`, nothing on `flyway_schema_history`, and owns
nothing (`V1__schema_and_roles.sql`, header; the `GRANT` statements in `V2`
to `V6`). The expected table privileges, per table, are listed in
`backend/src/test/resources/kumbuka-guards-probe.yaml` (`database.grants`).

**The bootstrap of a scope.** `backend/src/main/resources/db/bootstrap/bootstrap-scope.sql`
lies outside the migration path on purpose: it opens one scope with a
starting vocabulary before anyone holds the permission to do so through the
administration surface, takes scope and tenant as psql variables and runs
only under a bound `app.tenant_id` (its header;
`domain/BootstrapScopeScriptIT.java`).

Every table and column, with its type, keys and the privileges of the runtime
role, is described in [docs/data-model/store-line.md](../data-model/store-line.md);
`store/DataModelDocumentIT.java` applies the line and compares that document
with the catalogue of the database.

## Configuration and operation

| Setting | Default | Meaning | Source |
|---|---|---|---|
| `WORKLIST_DB_JDBC_URL` | `jdbc:postgresql://localhost:5432/kumbuka` | the database of the service and the migrations | `application.properties` |
| `WORKLIST_DB_USERNAME`, `WORKLIST_DB_PASSWORD` | `kumbuka_worklist`, a development placeholder | the runtime role | `application.properties` |
| `WORKLIST_MIGRATOR_USERNAME`, `WORKLIST_MIGRATOR_PASSWORD` | `postgres`, `postgres` | the migrating role; `V1` refuses a superuser or a role with `BYPASSRLS` | `application.properties`, `V1__schema_and_roles.sql` |
| `WORKLIST_OIDC_ISSUER`, `WORKLIST_OIDC_CLIENT_ID`, `WORKLIST_OIDC_AUDIENCE` | localhost realm, `kumbuka-worklist`, `kumbuka-worklist` | the tenant realm and the audience a token must carry | `application.properties` |
| `WORKLIST_TENANT_ID` | none | the tenant of the deployment; the start is refused without it, and when it is empty | `tenancy/TenancyConfigurationGuard.java` |
| `kumbuka.local-mcp.enabled` (build property) | on | whether the build carries the MCP endpoint | `adapter/mcp/McpAdapter.java` |

**Start.** On start the service migrates its schema with the migrating role
and binds the tenant before every migration
(`application.properties`, `quarkus.flyway.migrate-at-start`;
`tenancy/TenantMigrationCallback.java`). It refuses to start without a
tenant, when the principal would not be the token's subject or no audience is
checked (`surface/IdentityConfigurationGuard.java`), and on an incomplete
declaration or refusal catalogue (`surface/DeclarationGuard.java`,
`surface/RefusalCatalogueGuard.java`).

**Logs.** Every line has the form
`HH:mm:ss LEVEL [category] (thread) [request id] message`
(`application.properties`, `quarkus.log.console.format`). The packages that
serve a caller log through one class whose methods take no text a caller
chose (`surface/PlatformLog.java`). The loggers of Hibernate and the
PostgreSQL driver are set to INFO; below that level they write the
parameters a statement binds (`application.properties`, comment above
`quarkus.log.category."org.hibernate".level`).

**Release.** A tag `vX.Y.Z` runs the suite at the tag and publishes, from that
one build, the image under the tag, the bare version and `latest`, the library
with its declaration to GitHub Packages, and a GitHub release with the tag's
section of [CHANGELOG.md](../../CHANGELOG.md); a tag without that section is
refused before anything is built (`.github/workflows/release.yml`).

**The cut-over of the previous line.** The directory [migration/](../../migration/README.md)
holds the psql scripts that move a stock of the previous migration line of
the schema `worklist` into this store line: `cutover-rename.sql` renames the
old schema to `worklist_legacy` and creates a schema `worklist_cutover` with
the time of the rename and the tenants of the stock;
`cutover-rename-reverse.sql` is its way back until the new store is opened;
`cutover-copy.sql` copies the stock tenant by tenant into the schema
`worklist` by the rules of `migration/cutover-rules.md`. No service runs them
and no image contains them; the order of the steps, the roles they run
under and their refusals are in [migration/README.md](../../migration/README.md).
The tests `tenancy/CutoverRenameIT.java`, `tenancy/CutoverCopyIT.java`,
`tenancy/CutoverCopyRefusalIT.java`, `tenancy/CutoverRulesIT.java`,
`tenancy/ImportActMigrationIT.java` and `surface/CutoverCopyCallsIT.java` run
them against databases of their own (migration/README.md, section Tests).

## Quality and tests

| Level | What it proves | Where |
|---|---|---|
| Unit tests (Surefire, 54 classes `*Test`) | logic, forms, the declaration, the architecture rules, without a database | `backend/src/test/java/ai/kumbuka/worklist/` |
| Integration tests (Failsafe, 140 classes `*IT`) | calls and stores against a real PostgreSQL 16 and, for the realm binding, a real Keycloak, started through Testcontainers | `backend/src/test/java/ai/kumbuka/worklist/` (`tenancy/SubstrateDatabaseResource.java`, `realm/TwoRealmKeycloakResource.java`) |
| Conformance kit | the static, declaration and black-box probes of `ai.kumbuka:kumbuka-guards-service` 0.1.7, with every departure declared and reasoned | `backend/pom.xml`, `backend/src/test/resources/kumbuka-guards.yaml`, `backend/src/test/resources/kumbuka-guards-probe.yaml` |
| Compiler | NullAway as an error on every main source | `backend/pom.xml` (`maven-compiler-plugin`) |

What is proven against a real database, by the tests named:

- the ORM filter keeps another tenant's rows unread with row-level security
  switched off (`tenancy/OrmTenantFilterAloneIT.java`); the policy on every
  tenant-bound table and its refusal on a session without a binding are
  measured by the kit's `RowLevelSecurityProbe` and `FailClosedProbe`
  (named in that test's documentation);
- the table privileges of the runtime role, that it owns nothing and that it
  holds nothing outside its schema but the two platform views are measured by
  the kit's `ServiceRolePrivilegeProbe`, `ServiceRoleConformanceProbe` and
  `MigratorAttributeProbe` against `database.grants` in
  `kumbuka-guards-probe.yaml`; which relations the schema holds and which
  columns carry a privilege of their own is held by
  `boundary/SchemaRelationInventoryIT.java`;
- a token of another realm of the same identity provider, valid in every
  other respect, is refused (`realm/RealmBindingIT.java`);
- `V7` and `V9` each run on a database migrated to the version before and
  filled with rows the image before writes (`store/StoreLineV7IT.java`,
  `store/StoreLineV9IT.java`);
- the data model document matches the catalogue after the line is applied
  (`store/DataModelDocumentIT.java`), and the tables of control fields match
  the dispatch line within the admitted differences
  (`store/StoreLineParityIT.java`).

Three tests of this repository read the main sources for the paths between
the packages: `architecture/ScopeDirectoryReachTest.java` rejects a class of
the main tree other than the doors of `surface/ScopeEntrance.java` and the
facts of a call that names the scope directory;
`architecture/SelectorTableAccessTest.java` rejects any naming of the table
`selector` beyond one `INSERT INTO` in one class and any entity mapping it;
`architecture/ImportActLiteralTest.java` rejects an enumeration constant or a
string literal `import` for the kind or path of an act.

CI runs `mvn verify`, the image build from the tested build, the image scan
and the code-quality analysis on every pull request against `main` and on
every push to it (`.github/workflows/ci.yml`), the shared security gates of
the organisation (`.github/workflows/security.yml`) and the check of the
trailers of a pull request description (`.github/workflows/pr-trailers.yml`).
The probes of the kit and what each holds are listed in the kit's
[CATALOGUE.md](https://github.com/Kumbuka-ai/kumbuka-guards/blob/v0.1.7/CATALOGUE.md).

## Open points and risks

- **Permissions from realm roles.** The community edition maps fixed realm
  roles to permissions, tenant-wide (`platform/SystemRoles.java`). The
  transitions of an item have no permission of their own yet and borrow
  `worklist.item.update` and `worklist.item.withdraw`
  ([docs/roles-and-permissions.md](../roles-and-permissions.md), section 2).
  When does each transition get its own?
- **One tenant per deployment.** The tenant comes from configuration, not
  from the token (`tenancy/ConfiguredTenantResolver.java`). How a deployment
  serving several tenants resolves them is not answered in this repository.
- **The placeholder password.** `V1` creates `kumbuka_worklist` with a fixed
  placeholder password so that a cold start needs no manual step
  (`V1__schema_and_roles.sql`); a deployment has to replace it. Nothing in
  the service checks that it was replaced.
- **The table `selector`.** It is still written by one statement and read by
  none, so that the image before finds its rows after a rollback; its
  removal with that statement is left to a later release
  (`architecture/SelectorTableAccessTest.java`). When?
- **Columns without effect.** The four planning bounds in `scope_setting`
  bound nothing (see [Data model](#data-model)). Are they dropped, and in
  which release?
- **No old-data test of `V8`.** `V8` widens four checks;
  `tenancy/ImportActMigrationIT.java` holds the widened checks on an empty
  store line, but no test runs `V8` over the rows of a database at `V7`, as
  `store/StoreLineV7IT.java` and `store/StoreLineV9IT.java` do for their
  migrations. That `V8` leaves such rows as they were is therefore not
  observed.
- **The reporting view under `scripts/`.** `scripts/data-model/worklist_overview.sql`
  selects `item.attributes`, a column the store line does not create
  (`V1__schema_and_roles.sql`, header; `V4__items.sql`), so the view cannot be
  created against this line. Is it rewritten or removed?
- **The previous line's length.** `V1__schema_and_roles.sql` says the line
  replaces "the line V1 to V37", while [migration/README.md](../../migration/README.md)
  and `store/TemplateLinePinTest.java` name the line of the release 0.16.0 as
  `V1` to `V35`. Which line does an installation run before the cut-over?
