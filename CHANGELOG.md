<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# Changelog

## Unreleased

### Changes on the wire

- **`next` names each call once, by its name.** A step of `next` carries
  under `call` the name of the call on the caller's surface alone -- the verb
  over REST, the tool name over MCP and under `Kumbuka-Surface: assistant` --
  and no address; it carried the verb and the address. A call made at the
  answer's own address says so in `does`; a call made elsewhere names its
  address at the end of `does`: `plan` of an item names its membership under
  each open iteration with room for it, ascending, in one step where it stood
  once per iteration, and `advance` names the iteration collection. The
  `next` of a refusal is named against the address the refused call named.
- **A reader's refusal carries no offenders.** `SCOPE_READ_ONLY` answers with
  `attempted` alone in `data`; it named the argument `scope` under `offenders`.
- **A POST an object does not carry is `VERB_NOT_CARRIED`.** A colon verb no
  route declares at an object (`POST /api/<scope>/<view>/<n>:<verb>`), and a
  POST on an object without a verb, answer `VERB_NOT_CARRIED` 405 with `Allow`
  and the verbs carried at an object under `data.accepts`; they answered
  `ADDRESS_TRUNCATED` 405. A verb of an object sent to a collection still
  answers `ADDRESS_TRUNCATED`.
- **A path below an object without members is `NOT_FOUND`.** `GET
  /api/<scope>/<view>/<n>/<anything>` under any view but `iteration` answers
  `NOT_FOUND` 404 without `data`, as an absent object does; it answered
  `ADDRESS_MALFORMED` 400.
- **The paging's form before the scope.** On `query`, the form of the paging
  and of the filter is decided before the scope is resolved, so each of these
  answers alike on every scope, a scope the caller cannot see included, where
  it answered `NOT_FOUND` there:
  - A page size that is no number, no whole number (such as `2.5`), or lies
    outside 1 to 200 answers `PAGE_SIZE_REJECTED`.
  - A direction other than `asc` and `desc` answers `ARGUMENT_INVALID` naming
    `direction`.
  - A filter that is no object, or a filter value that is an object or a
    list, answers `ARGUMENT_INVALID` naming `filter` or the filter's member.
  - A cursor of no form the service writes answers `CURSOR_MALFORMED`. That
    now includes a cursor of the right version and field count whose position
    the sort it names cannot lead with (a leading field that is no number
    under `id`, a number below 1, a lead other than the number under `id`).
    Such a cursor answered `NOT_FOUND` on a scope the caller cannot see and
    `CURSOR_MALFORMED` on one it can; where it also came from another query,
    it answers `CURSOR_MALFORMED` where it answered `CURSOR_FOREIGN`.
- **An MCP write without its token is `CONFLICT_TOKEN_MISSING`.** A tool call
  that leaves `conflict_token` out answers `CONFLICT_TOKEN_MISSING`, as REST
  answers a write without `If-Match`; it answered `ARGUMENT_MISSING`.
  The refusal carries no `data.offenders`; the `ARGUMENT_MISSING` it replaces
  named `conflict_token` there.
- **An undeclared argument first.** A query parameter a REST call does not
  declare is `ARGUMENT_UNKNOWN` 400 with the arguments the verb declares under
  `data.accepts`, on every route of the verbs; only `query` refused one before,
  every other route dropped it. A member of `fields` that the view does not declare is
  refused before a missing conflict token.
- **An MCP request that is no JSON gets the JSON-RPC parse error.** `POST
  /mcp` with a body that is no JSON answers the error -32700 under an `id` of
  `null`; the framework answered a bare 400.
- **An idempotency key belongs to its caller.** Two callers who send the same
  `Idempotency-Key` (or `idempotency_key`) in one scope no longer collide: the
  second call creates its own object, where it was refused
  `IDEMPOTENCY_KEY_REUSED`.

- **`define` reads `parent`, and a name is unique under its parent.** An
  entry of `fields.schema` may carry `parent`, the position from 0 of an
  earlier entry of the same list that it is a member of; any other value is
  refused as `ARGUMENT_INVALID` at `fields.schema[<i>].parent`. A name is
  unique among the entries of one parent, the top included, where it was
  unique in the whole list. The community edition refuses an entry with
  `parent` as `CONTRACT_FIELD_MISTYPED` at `fields.schema[<i>]`, as it refuses
  a type outside its catalogue; it answered such an entry as
  `CONTRACT_FIELD_UNDECLARED`. Nothing else changes on its wire: it still
  writes no member and refuses `record` and `versioned_ref`.
- **A decimal `parent` beyond every position is refused at once.** A `parent`
  sent as a decimal whose magnitude cannot be a position of the list, such as
  `1e999999999`, is refused as `ARGUMENT_INVALID` at
  `fields.schema[<i>].parent` without being expanded into its digits; it was
  expanded first, and such a value ended in an internal error or held the call
  while a number of up to a billion digits was built.
- **A draft answers its values through the read filter.** The values of an
  item in phase draft whose names the version in force of its type declares
  are answered through the read filter, as the values of a submitted item
  are. A value whose name the version does not declare, and every value of a
  draft without a type or whose type has no version in force, is asked of the
  read filter by its name, and left out of `fields.values` where the filter
  withholds it. The community filter answers every value as it is, so nothing
  changes in the community edition. A submit still writes the workspace as
  written.

### Library

- **The type check hands over a tree.** `CheckedField` holds the value of a
  field as a `CheckedNode` -- a value, the members of a record by their
  declared names, or a list of nodes -- in place of a list of typed values;
  `CheckedField(field, values)`, `value()` and `values()` stay for a field
  without members. A build whose type check admits fields with members
  (`parent` on an entry, which `SchemaDraft.Entry` now carries) hands over
  their trees from `checked`; the core writes them as the elements of a list
  of the act, one element of the kind record per record, list per member
  marked many and value per other member, decided from the declaration and
  never from a type name, reads them back as JSON objects and arrays, projects
  none of them, and passes the whole value of the field to the read filter. A
  tree that does not fit the declaration stops the act as an internal error
  and writes nothing. `DeclaredVersion` answers `membersOf`, `hasMembers` and
  `heldAsList`. No migration: the columns stand since V3 and V5.
- **The read filter is asked about undeclared draft values.**
  `ControlFieldReadFilter` has a second method, `answeredUndeclared(caller,
  name, value)`, asked for every value of a draft whose name the version in
  force of the item's type does not declare, and for every value of a draft
  without a type or whose type has no version in force; it answers the value
  to show or an empty `Optional` to withhold the name. A build that replaces
  the filter implements it; `CommunityControlFieldReadFilter` answers every
  value as it is.

### Conformance kit

- **Kit 0.1.7.** The pin of `kumbuka-guards` moves from 0.1.5 to 0.1.7; the
  copy `tenancy/TenantRequestFilter.java` is taken in by `TemplateSync`: a
  technical failure of the tenant resolver now reaches the adapter and is
  answered as `UNEXPECTED_FAILURE`, where a `WebApplicationException` of the
  resolver is still thrown at the HTTP boundary.
- **Two applied migrations are declared departures.** `V9` and `V12` reset
  the tenant binding in their own text and run DDL after it; as applied
  migrations they stay unchanged and stand in the profile as departures of
  `MigrationCallbackWitnessProbe`, named by their files (C18.1). Every later
  migration stays bound.
- **The board checks.** The board entry runs with `--check`: a bound probe
  that fails or left no report fails the build. The deploy of the profile
  `declaration`, which runs no tests, skips the board.

### Deployment

- **V6 of the store line records who changed a schema.** Every committed
  `type_declare`, `define` and `activate` appends one row to the new table
  `worklist.item_type_act`: the item type, the version it defined or put in
  force (none for a declaration), its place among the acts of the type, the
  kind, the subject of the caller's token, the permission the call was
  checked for, the path, and the instant the call wrote. A refused call and a
  repeated declaration append none. Row level security is forced with the
  isolation policy of the line, and the runtime role holds `SELECT` and
  `INSERT` on the table only. `worklist.item_act` gains
  `actor_owner_subject`, `permission` and `authentication_level`, all
  nullable, with a check that an authentication level stands on the path
  `console` alone; every act on an item now records the permission its call
  was checked for. `worklist.type_schema_version` gains `seed`, `false` by
  default and `true` on the versions the bootstrap script writes, which
  writes no act. Additive: no column, table or check is dropped, renamed or
  narrowed, and every earlier row satisfies the new checks. No answer of the
  service changes.
- **The migrator is checked.** V36 refuses to migrate under a role carrying
  `SUPERUSER` or `BYPASSRLS`. A deployment migrates as a role created with
  `CREATEROLE` and neither attribute; the default of
  `WORKLIST_MIGRATOR_USERNAME` for development, `postgres`, is such a
  superuser and is refused.
- **V37** adds `caller_digest` to `worklist.idempotency_key` and makes a key
  unique per tenant, scope, caller and key. Additive: every earlier row
  satisfies the new constraint, and an image before it writes as before.
  A row written before V37 carries no caller and answers for its key to every
  caller in its scope until it expires, as before; the caller that spends the
  key after it has expired writes over it. During the rollout, an image
  before this one reads the ledger by key alone and may take either row where
  a key has a row without a caller and one with a caller.
