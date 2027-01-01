<!--
Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# Changelog

What changes for an operator, a caller or a consumer of the library, per
release: one section `## X.Y.Z` per version, newest first, in plain language;
what is merged and not yet released stands under `## Unreleased`.

Before the tag, the pull request that prepares the release drafts the section
with `scripts/changelog/generate.sh --kind public` of Kumbuka-ai/workflows from
the titles of the merged pull requests and rewrites the draft for its readers.
The release workflow refuses a tag without its section, and the section becomes
the text of the GitHub release.

## Unreleased

## 0.26.1

### Documentation

- **The documentation is reorganised.** The README now follows the sections
  of the documentation standard: what it is, highlights, how it works, quick
  start, configuration, development, project layout, architecture, part of
  Kumbuka and licence.
- **A new architecture documentation** under `docs/architecture/`: a
  description of the service, a Structurizr model (`workspace.dsl`) and three
  diagrams rendered from it, of the context, the containers and the
  components.

Code, behaviour, migrations, configuration and API are unchanged from 0.26.0.

## 0.26.0

This section names every change since 0.17.0, because 0.18.0 to 0.25.0 were
released without a section of their own.

### Deployment

- **A new store line, V1 to V9, in place of V1 to V37.** The migrations of
  the schema `worklist` start again on an empty schema:
  `V1__schema_and_roles.sql` to `V9__item_due_date.sql`
  replace the line `V1` to `V37` of 0.17.0, and nothing bridges the two. The
  new line carries every table, column, check, key, index, policy and grant
  of the old line in its end state, except the attribute declarations
  (`attribute_definition`, `attribute_option`) and the column
  `item.attributes`, and adds the item types, the versions of their schemas
  and the control fields of an item. **A database migrated by 0.17.0 or
  earlier is not upgraded by this line**; the tools that move an existing
  stock onto it, the rename, its way back and the copy, are the next
  entries. From the first deployment of the line on, its migrations are
  additive.
- **The rename of the cut-over and its way back.** `migration/` of the
  repository holds two psql scripts, run by the administrative role of the
  installation. No service runs them and no image contains them. `cutover-rename.sql` renames the
  schema `worklist` of the previous line (0.16.0, V1 to V35) to
  `worklist_legacy`, which changes in nothing but its name, and creates the
  schema `worklist_cutover`, owned by the administrative role, with the table
  `cutover` (one row: `renamed_at`, the time of the rename, which nothing
  changes afterwards, and `opened_at`, empty until the new store opens) and the
  table `cutover_tenant` (the distinct tenant identifiers of the stock). The
  script first revokes every privilege on that schema, its tables and its
  function from `PUBLIC`, the runtime role and the migrator, so no default
  privilege of the administrative role is left, and then grants the migrator
  `USAGE` on the schema, `SELECT` on both tables and `UPDATE` of
  `cutover.opened_at`; the runtime role gets nothing. It refuses a default
  privilege towards any further role. A trigger owned by the administrative
  role admits exactly one change of `opened_at`, from empty to a point in
  time, and no change of `renamed_at`, whoever writes it, so neither the
  migrator nor the runtime role can take an opening back or rewrite it or
  the time of the rename; the migrator can neither drop, disable nor replace the
  trigger, its function or the tables. The administrative role, as their
  owner, stands outside this promise: it could drop or disable the trigger,
  or empty the table and fill it again.
  `cutover-rename-reverse.sql` drops trigger, tables, function and schema by
  name and renames the schema back; it refuses once `opened_at` is set, and
  when what holds the mark belongs to another role, or the trigger is
  missing or not enabled. Both scripts set
  `SET LOCAL search_path = pg_catalog, pg_temp` directly after `BEGIN` and
  name every other object with its schema, so an overload the migrator
  plants in the default path of the administrative role is not called.
  Both refuse, without writing, a database that does not stand as they
  expect, end on a notice with the time and the role they ran as, and
  `migration/README.md` names every refusal and the order of the cut-over.
- **The copy of the cut-over.** `migration/cutover-copy.sql`, a psql script
  run by the migrator of the worklist with the identity of the person who
  runs the cut-over (`-v actor=...`) and a file of the scope names
  (`-v scopes=...`, one line per scope: tenant, scope and name, separated by
  a tab, taken from the scope directory of the platform), copies the stock of `worklist_legacy`
  into the schema `worklist` of the store line, tenant by tenant in the
  order of `cutover_tenant`, each tenant in one transaction that binds it
  before anything else, so forced row level security holds for every read
  and write; it creates no function and nothing with `SECURITY DEFINER`.
  Every table both lines carry under the same name is copied column by
  column with new keys, but the ledger of spent idempotency keys, which
  starts empty (the keys first seen less than 24 hours before the rename,
  by `cutover.renamed_at`, are counted in the report), and Flyway's history
  of each line, which the copy reads for the versions it admits; the
  attribute declarations become per scope the item types the values of the
  attribute `type` name (and `item`; a value naming an option the copy does
  not carry names no type), each with a version 1 in force marked
  `seed` and an act `import`; the values of an item become one act `import`
  on the path `import` without permission, or the workspace of a draft. An
  item outside draft that held a value of a carried attribute gets its act
  even where every such value is refused. An empty multi-choice or text list
  is carried as the empty list. A value the rules cannot carry is
  left out and reported. Each tenant run first empties the tenant in the
  store line, so a second run writes the same rows; a failing tenant stops
  the run and stays untouched. It refuses, before reading anything, a role
  that is a superuser or carries `BYPASSRLS`, and checks the role again at
  the start of its first transaction and in every tenant transaction, so a
  role set for one transaction alone cannot leave the tenants to the role of
  the session; before writing, a run without an actor, with a control
  character in the actor or without a readable file of scope names, a name outside the
  grammar of a scope name or a scope named twice, an opened store, a
  previous line not at V35, a store line not at V9 and an empty
  `cutover_tenant`; and before writing a tenant, a tenant one of whose
  scopes the file does not name. Its report, one line per entry on
  standard output, opens with the start of the run and its actor, and names
  counts per table, rule and refusal, item addresses and surrogate keys,
  never a text, key, option name, scope name or value of the stock.
  `migration/cutover-rules.md` gives every column of the previous line its
  rule and every table and column of the store line its treatment, and two
  catalogue tests hold both against the catalogues; `migration/README.md`
  describes the copy. A value of `item_reference` that already is a full
  item address (scheme, scope name and `item/<n>`, in the form
  `migration/README.md` gives) is carried as it stands; `item/<n>` and `<n>`
  become the address in the scope of the item, by the name the file gives
  it; every other one is reported.
- **Store line V8.** `V8__import_act.sql` widens the checks of the kind and
  the path of `item_act` and `item_type_act` by `import`, and changes nothing
  else. Such an act is reserved for the copy of the cut-over.
  That its permission stays empty and that an imported item type names
  version 1 of its schema is a convention the copy keeps; the database
  enforces neither.
  The service writes the kinds and paths of its acts from enumerations, and
  none of them names `import`; no answer of the service changes.
- **The runtime role is created by `V1__schema_and_roles.sql`**, which also
  sets its placeholder password, the same one the previous line set in its
  migration `V2__service_role.sql`, absent from this line; rotate it as
  before. The refusal of a migrator carrying `SUPERUSER` or `BYPASSRLS`
  stands in `V1__schema_and_roles.sql` too. The runtime role holds `SELECT`
  and `INSERT` alone on the acts and the values they wrote, `SELECT`,
  `INSERT` and `DELETE` on the members of the lists in force and on the draft
  workspace of control fields, and `UPDATE` of named columns alone on a
  schema version, the projection of the values in force, the draft workspace
  and the item type.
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
- **Store line V7.** `V7__member_keyed_parent_uniqueness.sql` drops the
  two partial unique indexes `uq_item_field_list_element_choice_parent` and
  `uq_item_field_list_element_ref_parent` and creates them again under the
  same names with `member_field_id` in the key, right after
  `parent_element_id`; predicates and the SHA-256 digest of the ref are
  unchanged. A record can now hold two members with the same ref or the same
  choice, where the write ended as a database error before; the community
  edition takes no record, so none of its answers changes. The writer of a
  tree gives every child of a list the member of the list, so a repetition
  in a list stays refused; that a child fits its parent is kept by the writer,
  not by the store. The new key is the old key with one column more, so every existing
  row satisfies the new index. Dropping and creating the two indexes again is
  an exception to the additive rule of the line, admitted for exactly this
  case. The copy of the dispatch store line that the parity test compares
  against stands at Kumbuka-ai/kumbuka-dispatch
  e0788ffeffb013953e7708c1d8a28a22c3c86751 (V1 to V13), where V13 makes the
  same change.
- **Store line V9.** `V9__item_due_date.sql` adds the column
  `worklist.item.due_date`, a nullable `date` without a default, and the
  partial index `idx_item_due_date` on (`tenant_id`, `scope_id`, `due_date`)
  over the items that carry one. Additive: every existing row carries no due
  date, and the image before it inserts and updates items as before. The copy
  of the cut-over admits the store line at V9 and leaves the due date of
  every item it carries empty.
- **The bootstrap script declares item types, not attributes.**
  `bootstrap-scope.sql` declares the item types `feature`, `bugfix`,
  `chore`, `test` and `doc`, each with version 1 of its schema in force and
  marked `seed`, with four optional control fields: `cluster`, `priority`
  and `size`, each a `choice`, and `component`, a list of texts.
- **Two loggers stay at INFO.** `org.hibernate` and `org.postgresql` are
  held at `INFO` whatever level the root logger is raised to, because at
  `DEBUG` they would write the values of control fields and the texts of an
  item.
- Quarkus is raised from 3.33.4 to the patch release 3.33.5.1, which brings
  brotli4j 1.24.0 and parsson 1.1.9 and so removes a critical vulnerability in
  brotli4j (GHSA-x524-jrqf-vwq6) and a high one in parsson (CVE-2026-9563).

### Changes on the wire

- **A due date on the item.** An item carries the optional field
  `due_date`, one calendar day `YYYY-MM-DD`, written with `create` and
  `update` on REST and MCP, changed in the phases `draft`, `open` and
  `in_progress` and kept once the item is closed; an empty string removes
  it. Every answer about an item names it where it is set. A listing of items
  takes three new filters, `due_from`, `due_until` (both a day, both
  inclusive) and `overdue` (`true` alone: due before today in UTC, in a phase
  other than `closed`), which combine with each other and with the other
  filters; an item without a due date matches none of them. A listing by
  `overdue` compares every page against the day its first page began on, which
  its cursor carries, so that paging over midnight UTC neither repeats nor
  misses an item; a cursor of such a listing without that day, or with a
  changed one, is refused as `CURSOR_MALFORMED` or `CURSOR_FOREIGN`. A day of another
  form is `INVALID_VALUE`, a filter value of another form `ARGUMENT_INVALID`,
  each naming its argument.
- **No attributes.** An item no longer carries `fields.attributes`, and the
  administration surface no longer has the resources `attributes`,
  `attributes/{key}` and `attributes/{key}/options`. The type of an item is
  `fields.type`, the name of an item type the scope declares, where it was an
  option of the attribute `type`; a type the scope does not declare is
  `NOT_FOUND`. `start` still needs an item that carries a type. The
  administration surface reads the item types with every version of their
  schemas under `GET /api/{scope}/admin/types`.
- **Item types and their schemas: `type_declare`, `define`, `activate`.**
  Three new verbs at the collection of the item view, `POST
  /api/{scope}/item:<verb>` and the MCP tools `worklist_type_declare`,
  `worklist_define` and `worklist_activate`, under the new permission
  `worklist.schema.manage`, which among the system roles the `owner` alone
  holds. `type_declare` (`name`) declares an item type; `define` (`type`,
  `fields`) writes a complete version of its schema as a draft at the next
  number; `activate` (`type`, `version`) puts a draft in force and takes the
  version before it out of force. `activate` is refused with
  `ROLE_INSUFFICIENT` for a caller whose token does not name a human
  identity (claim `identity_kind`), and with `TRANSITION_REFUSED`, the state
  under `data.state`, for a version that is or was in force. A type or a
  version the scope does not hold is `NOT_FOUND`; one of these calls at
  another view is `VERB_UNCARRIED`. The declaration and the tool list carry
  23 verbs.
- **Control fields on an item.** An item answers `fields.type`,
  `fields.schema_version`, the number of the version of its type's schema it
  took at its submit or its intake and keeps when a later version of that
  type is put in force (a change of the type of an open item gives it the
  version in force of the new type, or none), and `fields.values`, an object
  from field name to value. `create` and `update` write them in the same
  members: in a draft unchecked and without an act; at `submit` and at an
  intake as the first act, checked against the version in force; in an open
  item or one in progress as one act that writes exactly the fields named,
  each whole, a list replaced and never merged. A field given as `null` is
  not named, and no call removes a field once written. A control field takes
  `boolean`, `number`, `date`, `text`, `choice`, `ref` or `secret_ref`, one
  value or, marked `many`, a list of at most 1,000.
- **`history`.** A new verb reads the acts that wrote one control field of
  an item, oldest first, under `worklist.view.read`: `GET
  /api/{scope}/item/{n}:history` with `field`, `page_size` and `after`, and
  the MCP tool `worklist_history`. Each entry carries `act`, `kind`, `actor`,
  `at` and `value`. A field the item's version does not declare is
  `ARGUMENT_UNKNOWN` naming `field`; a POST of `:history` is
  `VERB_NOT_CARRIED`; a parameter sent twice is refused as the MCP argument
  of that form is. `next` names `history` on an item whose version declares a
  field.
- **Filter and sort by a control field.** A listing of items takes
  `fields.<name>` in `filter` (`filter.fields.<name>` on REST), compared on
  each item in the type of its own field, and `sort=fields.<name>` for a
  field of one value and one type of `number`, `date`, `choice` or `boolean`
  across the scope. A name no version declares is `PREDICATE_UNKNOWN`, a
  value no declaring field can read `ARGUMENT_INVALID` naming
  `filter.fields.<name>`, and a sort the rule does not admit
  `SORT_UNDECLARED`. The `sort` of `query` is declared with a pattern beside
  its values, and the MCP tool carries the pattern alone. The cursor of such
  a listing is bound to the value read in its field's type, so two spellings
  of one value are one filter.
- **Four new refusal codes.** `CONTRACT_FIELD_UNDECLARED`,
  `CONTRACT_FIELD_MISSING`, `CONTRACT_FIELD_MISTYPED` and
  `CONTRACT_VALUE_UNENUMERATED`, each HTTP 400, refuse a write of control
  fields and a `define`. A refusal of a write names the field as
  `fields.values.<field>` under `data.offenders` and the item under
  `data.address`, and never a value.
- **Exact numbers.** A JSON number with a fraction or an exponent is read as
  an exact decimal from its literal, never through binary floating point,
  and a decimal is answered as a JSON number in plain notation with its
  scale.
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
- **A filter by a number beyond what the store holds is refused at once.** A
  value of `filter.fields.<name>` that is a number with more than 131,072
  digits before the point or 16,383 after it, such as `1e100000000` or
  `1e-100000000`, as a JSON number or as text, is read by no field of the
  type number and, where no other field reads it, refused as
  `ARGUMENT_INVALID` at `filter.fields.<name>` before it is written out in its
  digits; it was written out first. A number within the bound keeps its
  filter and its cursor.
- **A draft answers its values through the read filter.** The values of an
  item in phase draft whose names the version in force of its type declares
  are answered through the read filter, as the values of a submitted item
  are. A value whose name the version does not declare, and every value of a
  draft without a type or whose type has no version in force, is asked of the
  read filter by its name, and left out of `fields.values` where the filter
  withholds it. The community filter answers every value as it is, so nothing
  changes in the community edition. A submit still writes the workspace as
  written.
- **A write and a submit tell nothing of a value the read filter withholds.**
  An `update` of a draft, an open item or one in progress that gives a control
  field a value, where the read filter does not answer the caller the value
  held whole or says that it withholds it (`withholds`, see the library
  changes), is refused with `ROLE_INSUFFICIENT` (403) at
  `fields.values.<name>`, with a message and a remedy of their own and without
  the value, whether the value sent equals the one held or not; nothing is
  written. The field sent back in the form the read answered counts as not
  named, so a read sent back is still taken and writes nothing. In a draft, a
  value under a name no field declares is refused at `fields.values` alone
  where the filter leaves the name out, whether a value is held under it or
  not. The refusal comes after the token, the visibility and the state, and
  before the type check of the values; it names the first name refused in the
  order of the call. **A caller to whom a value is withheld cannot overwrite
  it by an `update`, except one that changes the type of an open item**: that
  change, which may carry values, stays as it was and compares nothing. The
  type an `update` names is read for this as the write reads it: a name with
  blanks around it is that type, and blank text names no type. A `submit`
  answers in this order: a value of the draft under a name no field declares
  that the read shows the caller is `CONTRACT_FIELD_UNDECLARED`, as before;
  then the type check over the declared values, whose refusal at a field whose
  value in the draft the filter withholds from the caller is
  `CONTRACT_FIELD_MISTYPED` at that field, whatever the check found; then a
  value under an undeclared name the read leaves out is
  `CONTRACT_FIELD_MISTYPED` at `fields.values`, naming neither the name nor
  the value, and the draft stays as it was. Before, that value answered
  `CONTRACT_FIELD_UNDECLARED` ahead of every other fault. Each log line names
  the same code as its answer.
  Creating an item, an intake and a change of the type of an open item are
  not affected. The community filter withholds nothing, so no answer of the
  community edition changes. The declaration lists the new message beside the
  code's own under `ROLE_INSUFFICIENT`, so the version of the declaration
  document moves, in the community build as well.
- **A listing by a control field asks the read filter first.** Before
  `query` of items reads a value, the filter of its cursor, its sort or a row,
  it asks the read filter whether the caller may list by each control field
  the call names under `filter` or in `sort`, once per name, on every page. A
  field the filter refuses is answered `ROLE_INSUFFICIENT` (403) with a message
  and a remedy of its own, naming `filter.fields.<name>`, or `sort` and
  `fields.<name>` for a field named in the sort alone, and nothing of the value.
  The community filter lets every field be listed by, so no answer of the
  community edition changes; every other `ROLE_INSUFFICIENT` keeps its words.
  The declaration lists the new message beside the code's own under
  `ROLE_INSUFFICIENT`. The declarations of the scope are read once per
  listing, by that question, and the filter and the sort by a control field
  take that read alone: a version put in force while a listing runs adds no
  name to its sort, no alternative to its filter and no value to its sort; an
  item whose value stands under such a version is listed among the items
  without a value.
- **A schema declaration holds at most 1,000 entries.** `define` refuses a
  version with more than 1,000 entries in `fields.schema` as `INVALID_VALUE`
  at `fields.schema`, naming no value, before anything is written and before
  the type check is asked about any entry; a version of exactly 1,000 is
  taken. The bound is `ItemTypeService.DECLARATION_BOUND`, a constant of the
  core that holds in every build: a build's type check may refuse smaller
  versions, and replacing the check does not raise the bound. The wire
  declaration of `define` names `INVALID_VALUE` among its refusal codes.

### Library

- **Three replaceable parts.** `ControlFieldTypeCheck`,
  `ControlFieldAdditionalStorage` and `ControlFieldReadFilter` in
  `ai.kumbuka.worklist.domain` are public interfaces, each with a community
  default (`CommunityControlFieldTypeCheck`,
  `CommunityControlFieldAdditionalStorage`,
  `CommunityControlFieldReadFilter`) that a build replaces with a CDI
  alternative with a priority. The public types of their signatures are
  `ControlField`, `CheckedField`, `DeclaredVersion`, `DefinitionRefusal`,
  `FieldContract`, `FieldRefusal`, `ItemAct`, `SchemaDraft` and
  `TypedValue`. `WorklistPermission.SCHEMA_MANAGE` names the new permission.
- **`AttributeDefinition` and `AttributeOption` are removed.**
- **A build declares what it adds to `define`.** `SchemaAdditions` in
  `ai.kumbuka.worklist.surface` is a public interface with the community
  default `CommunitySchemaAdditions`, which adds nothing, and a build
  replaces it with a CDI alternative with a priority. It declares the members
  a build adds to an entry of `fields.schema` (name, JSON type, required or
  not, description) and the field types it carries beyond the community
  catalogue (name, description). The document of `GET /api/declaration`, the
  start-up check, the MCP tool list and the form check of `define` all read
  the one bean; the description of `fields` of `define` is the core's text
  followed by the added types and members. An added member reaches the type
  check unread under its name in `SchemaDraft.added`; a member neither the
  core nor the build declares no longer reaches it, the core refuses its entry
  as `CONTRACT_FIELD_UNDECLARED` at `fields.schema[<i>]`, the answer the
  community type check gave, and the check's own refusal of an entry still
  stands at that entry. Additions that repeat a core member, a community type
  or themselves refuse the start. With the community default the version of
  the declaration, and with it its canonical content, are the ones of the
  community edition, and `define` answers an entry with a member nobody
  declares as it did. `ItemTypeService.define` takes the names of the added
  members.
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
- **Only the projected types are projected.** `ControlField.PROJECTED_TYPES`
  names the types whose values the core projects for a listing to compare:
  `boolean`, `number`, `date`, `text`, `choice`, `ref` and `secret_ref`, the
  set of `COMMUNITY_TYPES`. The core writes rows of `item_field_member` only
  for a field without members whose type is in the set; a field of any other
  type that a build's type check admits keeps no row there, and its list and
  its elements are written and read as before. A filter by such a field is
  `ARGUMENT_INVALID` at `filter.fields.<name>` and a sort by it
  `SORT_UNDECLARED`, the answers a filter and a sort by a field without a
  projection gave already. Before, the act that wrote the list of such a
  field marked many was refused by the store's check of the projection and
  answered as an internal failure. For the seven types no row and no answer
  changes. No migration.
- **A sort by a field no version projects names the field.** A sort by a
  field without `many` that every version of the scope declares with members
  or with a type outside `ControlField.PROJECTED_TYPES`, with one type or
  more, is still `SORT_UNDECLARED`, and now names `sort` and `fields.<name>`
  instead of `sort` alone (REA-0027 D5), as the sort by a field marked `many`
  does. A name one version projects and another does not, a name a version
  projects that is declared with two types or with a type without an order,
  and an undeclared name still name `sort` alone. No other answer changes.
  No migration.
- **The read filter is asked about undeclared draft values.**
  `ControlFieldReadFilter` has a second method, `answeredUndeclared(caller,
  name, value)`, asked at a read of a draft for every value whose name the
  version in force of the item's type does not declare, and for every value
  of a draft without a type or whose type has no version in force; it answers
  the value to show or an empty `Optional` to withhold the name. A build that
  replaces the filter implements it; `CommunityControlFieldReadFilter`
  answers every value as it is.
- **A write and a submit ask the read filter as a read does.** `answered`
  and `answeredUndeclared` are asked at an `update` of control fields and at
  a `submit` refused by the type check, with the same facts and the value in
  the same form as at a read; a value they answer otherwise than as it is
  held, a value `withholds` says is withheld (below), or a name
  `answeredUndeclared` leaves out, is withheld, and the core
  refuses a write of it (see the changes on the wire). A `submit` of a draft
  that carries values under names no field declares asks
  `answeredUndeclared` for them one after another, until one is shown: one
  shown is `CONTRACT_FIELD_UNDECLARED` before the type check, and the later
  ones are not asked; only where every one is left out is the submit, after
  the type check, `CONTRACT_FIELD_MISTYPED` at `fields.values`. Two duties
  of an implementation are now written on the interface, and the service
  does not check them: whether `answeredUndeclared` answers empty does not
  depend on the value, and neither method changes the value it is handed; the
  service holds the value it compares with before it asks. The interface
  gains no method; a filter that compiled before compiles as it is.
- **The read filter is told the facts of the call, and asked about
  listings. This breaks a build that replaces the filter.** `answered` and
  `answeredUndeclared` take a `CallerFacts` in place of the subject as a
  `String`: the subject and the names of the rights the caller holds in the
  scope addressed, filled from the facts the service established for the
  call and decided its permission check on, handed on without reading a name.
  A new method, `listable(declarations, caller)`, answers whether the caller
  may list items by a field, given every declaration of its name at the top
  of a schema. A build that replaces `ControlFieldReadFilter` has to take the
  new signatures and implement `listable`; `CommunityControlFieldReadFilter`
  answers every value as it is and every listing with yes.
- **A stored tree is read against its declaration.** Reading the elements of
  a field held as a list checks every element against the declaration of the
  version: a child of a record holds a member declared under that record, a
  child of a list the member of the list, an element at the top no member,
  each of the kind the writer gives its declaration, and every element is
  reached from the top. Any other element stops the read as an internal
  error that names no value; nothing is skipped or repaired. Trees the core
  wrote read as before.
- **The type check of `define` is asked under the lock of the type, told
  the scope and the type.** `ItemTypeService.define` takes the lock of the
  row of the item type first, without refusing a name the scope does not
  declare, then reads the form of the version and asks the type check, so
  that, for a type the scope declares, a check that compares earlier versions
  of the type sees every version committed before it and two `define` of one
  type are asked one after the other. A name the scope does not declare has
  no row to lock; the check is asked for it as well, without a lock. `ControlFieldTypeCheck` has a second form,
  `definitionRefusals(DefinedType, SchemaDraft)`, told the technical identity
  of the scope and the name of the type (`DefinedType`), which the service
  asks; by default it answers what `definitionRefusals(SchemaDraft)` answers,
  so a check that overrides only that form keeps its answer. The order and the
  content of every refusal stay: a refusal of the check still comes before
  `ITEM_TYPE_UNKNOWN`. No community answer changes. No migration.
- **A build names the permissions it checks and the forms it answers.**
  `SchemaAdditions` has two more methods, `permissions()` (wire names, in
  their order) and `forms()` (each a `ValueForm`: the object answered in
  place of a value and its description), both empty by default. The document
  of `GET /api/declaration` carries them under `permissions` and
  `value_forms`, and the answer to `tools/list` alike, each only where the
  build names any; the community document and tool list are unchanged. A
  permission that is blank, names a permission of the core's catalogue
  (`WorklistPermission.CATALOGUE`) or is named twice refuses the start. No
  migration.
- **The facts the read filter is told come from a replaceable source.**
  `CallerFactsSource` in `ai.kumbuka.worklist.domain` is a public interface
  with the community default `CommunityCallerFactsSource`, which answers what
  `CallerFacts.of` answered; a build replaces it with a CDI alternative with a
  priority, and may so name a right in the one scope it is granted in. The
  source is asked at most once per call and scope (`CallerFactsOnce`), by a
  listing of many items as by the read of one. An answer that is `null` or
  names another subject than the caller's fails the call as
  `UNEXPECTED_FAILURE`, carrying nothing of the answer. The permission check
  of the doors does not read it. No community answer changes. No migration.
- **The read filter is told the scope and the item type of an undeclared
  draft value.** `ControlFieldReadFilter` has a second form of
  `answeredUndeclared`, told the technical identity of the scope of the draft
  and that of its item type, an empty `Optional` for a draft without one,
  which the service asks; by default it answers what
  `answeredUndeclared(caller, name, value)` answers, so a filter that
  overrides only that form keeps its answer. The community filter still
  withholds nothing. No migration.
- **A read filter can say that it withholds a value.**
  `ControlFieldReadFilter` has a default method `withholds(field, caller,
  value)`, answering `false`. The core counts a value held under a declared
  field as withheld where `answered` answers it otherwise than as it is
  held, as before, or `withholds` answers true, so a filter can withhold a
  value whose answer equals it, as a draft may hold exactly the form the
  filter answers in its place; a write and a submit then answer as for every
  withheld value. It is asked with the facts and the value `answered` is
  handed, only where the answer of `answered` is alike, at a write and a
  submit and not at a read. A third duty of an implementation is written on
  the interface: whether `withholds` answers true depends on the caller, the
  field and which paths the value fills, never on what a withheld path
  holds. A filter that compiled before compiles and answers as it is; the
  community filter does not override it, so no answer of the community
  edition changes. No migration.

### Documentation

- **The data model of the store line.** `docs/data-model/store-line.md`
  describes every table and column of V1 to V9, with its type, its keys and
  the privileges of the runtime role.

## 0.17.0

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
