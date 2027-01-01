<!--
Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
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
  <a href="#architecture">Architecture</a> ·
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
| **One verb surface, two doors** | 23 verbs, exposed over REST under `/api/{scope}` and as MCP tools `worklist_<verb>` at `/mcp`; both call the same implementation. |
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
The packages, their dependencies, the store and the extension points are
described in [docs/architecture](docs/architecture/README.md).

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

### The work surface

The verbs of the worklist scheme, on four views: `item`, `iteration`,
`milestone` and `workstream`.

| Group | Verbs |
|---|---|
| Read | `read`, `query`, `validate`, `history` |
| Write | `create`, `update`, `relate`, `unrelate`, `tag_attach`, `tag_detach`, `book`, `addendum` |
| Item transitions | `submit`, `discard`, `start`, `return`, `close` |
| Planning | `plan`, `unplan`, `advance` |
| Item types | `type_declare`, `define`, `activate` |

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
| `POST /api/{scope}/{view}:{verb}` | `validate`, `advance`; on `item` also `type_declare`, `define`, `activate` |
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

#### Item types and control fields

A scope declares the kinds of item it keeps as **item types**. Each item type
carries the schema of its **control fields** in numbered versions: typed
fields an item of that type carries beside its title, its description and its
planning. Three verbs keep them, each at the collection of the item view
(`POST /api/{scope}/item:<verb>`, or the MCP tool `worklist_<verb>`) and each
under `worklist.schema.manage`, which among the system roles the `owner`
alone holds:

| Verb | Arguments | What it does |
|---|---|---|
| `type_declare` | `name` | Declares an item type by its name: lowercase words joined by a hyphen, at most 200 characters. An item type comes into being by this call alone, never by `define` or by use; a name the scope declares already is answered with the type as it stands, and nothing is written. Withdrawing an item type is not built. |
| `define` | `type`, `fields` | Writes a complete version of the schema as a draft, at the next number of the type. `fields.schema` lists the control fields, each with `name` (a lowercase letter, then up to 62 lowercase letters, digits and underscores; once among the fields of one parent in a version, the top included), `type` (one of the table below), `enumeration` (for a `choice`, and only there, the name of an enumeration of the version), the marks `many` and `required`, both `false` where left out, and `parent`, the position from 0 of an earlier entry of the same list whose member the field is, which the community edition refuses (see *What the community edition does not carry*). `fields.schema` holds at most 1,000 entries. `fields.enumerations` lists the enumerations, each with `name` and `values`, texts of 1 to 200 characters, each once. A version is never changed; a newer version takes its place. |
| `activate` | `type`, `version` | Puts a draft in force and takes the version in force before it out of force, at one instant. It is the act of a person: a caller whose token does not name a human identity (claim `identity_kind`) is refused with `ROLE_INSUFFICIENT`. A version that is or was in force is refused with `TRANSITION_REFUSED`, its state (`active` or `retired`) under `data.state`. |

A type or a version the scope does not hold is `NOT_FOUND`, and a call at
another view is `VERB_UNCARRIED`. `define` and `activate` answer the version
with its `type`, `version`, `state`, `schema` and `enumerations`; the
administration surface reads every version of every type under `types`.

**An item keeps the version it was submitted under while it keeps its
type.** It takes the version in force of its type at its submit, or at its
intake (a REST `create` with `?submit=true`), and answers its number as
`fields.schema_version`; a later version of the same type put in force binds
only the items submitted after it. A change of the type, which an open item
alone takes, gives the item the version in force of its new type, or none
where the new type has none in force. An item of no type, or of a type
without a version in force, carries no control field.

<details>
<summary><b>The types of a control field</b></summary>

<br>

| Type | Value |
|---|---|
| `boolean` | `true` or `false` |
| `number` | a JSON number, never a string; read exactly from its literal as a decimal, never through binary floating point, with at most 131,072 digits before the point and 16,383 after it; answered in plain notation |
| `date` | a calendar day as text in ISO 8601, read as `java.time.LocalDate.parse` reads it: as a rule `YYYY-MM-DD`, and also a year with a sign and more than four digits, such as `+10000-01-01` or `-0001-01-01` |
| `text` | text of at most 4,096 characters, counted as code points |
| `choice` | one of the values of the field's enumeration, as its text |
| `ref` | the complete address of an object of the platform under the scheme `dispatch://`, `worklist://` or `document://`, such as `worklist://<scope>/item/<n>`, at most 4,096 characters; checked for its form and never resolved |
| `secret_ref` | the **name** of a secret, never the secret itself: 1 to 255 ASCII letters, digits, `.`, `_`, `/`, `:` and `-`; checked for its form and never resolved |

**A list is written whole.** A field marked `many` holds an ordered list of
values of its type, sent as a JSON array: a write replaces the list in force
and never merges into it, and no call adds, removes or moves one element. A
list holds at most 1,000 elements; a required field takes no empty list.

</details>

<details>
<summary><b>Writing, reading, filtering, sorting and the history</b></summary>

<br>

**Writing.** `create` and `update` carry the type as `fields.type`, by its
name, and the values as `fields.values`, an object from field name to value.
In a draft both go into the draft as written, unchecked and without an act.
`submit`, and an intake, write the first act: every field the draft carries,
checked against the version the item takes. In an open item or one in
progress, an `update` that names `fields.values` is one act that writes
exactly the fields it names, each whole; a field it does not name stays in
force, a field given as `null` counts as not named, and a write whose every
value equals the one in force writes no act. No call removes a field once
written; a later act replaces its value. A closed item takes no write of its
control fields.
Changing the type of an open item to a type with a version in force is an
act of its own: the item takes that version, and the values the same `update`
names are checked against it. Changing it to a type without a version in
force writes no act, and the item carries no version afterwards; a value the
same `update` names, other than `null`, is then a field no version declares,
and the write is refused with `CONTRACT_FIELD_UNDECLARED` and changes nothing,
the type included. Nothing written before is removed, and an item that
returns to a version it carried before answers again the values that version
last held.

**Reading.** `read` and `query` answer `fields.type`, `fields.schema_version`
and `fields.values`: in a draft the values as written, otherwise the value in
force of every field of the item's version that an act wrote. A field never
written is left out; an empty list in force is answered as `[]`. Every value
passes through the read filter (see the replaceable parts below): in a draft,
a value whose name the version in force of the item's type declares as that
field's, and any other value -- every value, where the item has no type or
its type no version in force -- by its name, left out of `fields.values`
where the filter withholds it. The community filter answers every value as
it stands. Reading the
control fields needs the read permission of the item, `worklist.view.read`.

**A value the read filter withholds is not written.** A write and a submit
ask the read filter as a read does, so that they tell a caller nothing of a
value the filter does not answer it whole. A value held under a declared
field is withheld where the filter answers it otherwise than as it is held,
or says that it withholds it though its answer is alike (`withholds`); a
value of a draft under a name no field declares, where the filter leaves the
name out. An `update` that gives a control
field a value, where the value held is withheld from the caller, is refused
with `ROLE_INSUFFICIENT` at `fields.values.<name>`, without the value and
whether or not the value sent equals the one held; the field sent back in the
form the read answered counts as not named. In a draft, a value under a name
no field declares is refused at `fields.values` where the filter leaves the
name out, held or not. The refusal comes after the token, the visibility and
the state and before the type check, and nothing is written. A caller to whom
a value is withheld cannot overwrite it by an `update`, except one that
changes the type of an open item, which compares nothing and takes the values
it names as before. The type an `update` names is read for this as the
write reads it: a name with blanks around it is that type, and blank text
names no type. A `submit` answers in this order: a value of the draft under a
name no field declares that the read shows the caller is
`CONTRACT_FIELD_UNDECLARED`; then the type check over the declared values,
whose refusal at a field withheld from the caller is
`CONTRACT_FIELD_MISTYPED` at that field, whatever the check found; then a
value under an undeclared name the read leaves out is
`CONTRACT_FIELD_MISTYPED` at `fields.values`, naming neither the name nor the
value, and the draft stays as it was. With the community filter nothing is
withheld.

**The due date.** An item carries an optional `fields.due_date`, one calendar
day written as `YYYY-MM-DD`, set with `create` and `update` and changed in the
phases `draft`, `open` and `in_progress`; a closed item keeps it. An empty
string removes it, as it removes a `priority`; the service derives none. A
listing of items takes three filters over it, which combine with each other and
with the other filters: `due_from` and `due_until` (a day `YYYY-MM-DD`: the
items due on or after it, on or before it) and `overdue` (`true` alone: the
items whose phase is other than `closed` and whose due date lies before today,
the day in UTC by the service's clock; an item due today is not yet overdue).
That day is fixed by the first page of a listing: its cursor carries it, and
every later page compares against it, so a walk over midnight UTC answers what
was overdue when it began. An item without a due date matches none of the
three. A day of another form is
`INVALID_VALUE` naming `fields.due_date`; a filter value of another form is
`ARGUMENT_INVALID` naming `filter.<name>`.

**Filtering.** A listing of items takes `fields.<name>` in its `filter`
(`?filter.fields.<name>=<value>` on REST) with one value. The name is read on
each item against the field of that name the item's version declares, and
the value in the type of that field: it equals the value in force of a field
of one value, and is held by the list in force of a field marked `many`. An
item whose version declares no such field, or holds no value of it, does not
match. A name no version of an item type of the scope declares is
`PREDICATE_UNKNOWN`; a value no declaring field can read is `ARGUMENT_INVALID`
naming `filter.fields.<name>`. A number with more digits before or after the
point than a `number` holds is read by no field of that type, and is refused
before it is written out in its digits. Before a value is read, the read
filter is asked whether the caller may list by each declared field the call
names under `filter` or in `sort` (see the replaceable parts below); a field
it refuses is `ROLE_INSUFFICIENT` naming `filter.fields.<name>`, or `sort` and
`fields.<name>` for a field named in the sort alone, on every page. The
community filter lets every field be listed by.

**Sorting.** `sort=fields.<name>` orders a listing of items by a control
field, admitted only where every field of that name, in every version of
every item type of the scope, holds one value and all are of one of the types
`number`, `date`, `choice` (in the order of its enumeration) and `boolean`.
The items holding a value come first in either direction, the rest follow,
and every sort ends with the item number. A sort by a field a version marks
`many`, or by a field no version projects (every version declares it with
members or with a type outside `ControlField.PROJECTED_TYPES`, with one
type or more), is `SORT_UNDECLARED` naming `sort` and the field; any other
sort the rule does not admit is `SORT_UNDECLARED` naming `sort`.

**The history.** `history` reads, under `worklist.view.read`, the acts that
wrote one control field of an item: `GET /api/{scope}/item/{n}:history?field=<name>`,
or the MCP tool `worklist_history` with the item's `address` and `field`.
It answers one entry per act, oldest first, under `objects`: `act` (its place
among the acts of the item, from 1), `kind` (`submit`, `intake`, `update` or
`retype`), `actor`, `at` and `value`, a list whole; paged by `page_size` and
`after` as a query is, with `next_cursor`. A field the item's version does not
declare -- and an item in a draft or without a version declares none -- is
`ARGUMENT_UNKNOWN` naming `field`, with the fields the version declares under
`data.accepts`.

</details>

<details>
<summary><b>Refusals of a value</b></summary>

<br>

A write whose values the check refuses writes nothing. The refusal names the
field by its path `fields.values.<field>` under `data.offenders` and the item
by its address under `data.address`, where the item stands, and never a value.
The four codes answer with HTTP 400:

| Code | When |
|---|---|
| `CONTRACT_FIELD_UNDECLARED` | The write names a field the item's version does not declare, or the item carries no version; `data.offenders` lists the fields the version declares. At `submit`, only for a value of the draft under such a name that the read shows the caller; one the read filter leaves out is `CONTRACT_FIELD_MISTYPED` at `fields.values`, after the type check. At `define`: an entry of `fields.schema` with a member beyond `name`, `type`, `enumeration`, `many`, `required`, `parent` and the members the build adds (`SchemaAdditions`, below) whose value is not `null`, named by its position, `fields.schema[<i>]`; a member given as `null` counts as not sent. The core refuses such a member itself and hands it to no type check; the community type check refuses a member the build adds the same way. |
| `CONTRACT_FIELD_MISSING` | A required field has no value at the first act, or a write gives a required field an empty list. |
| `CONTRACT_FIELD_MISTYPED` | A value is not of its field's type; one value for a field marked `many`, or a list for one that is not; a list of more than 1,000 elements, with a `null` element, or with a `choice` or a `ref` given twice. At `submit` also a refusal of the type check at a field whose value the read filter withholds from the caller, whatever the check found, and, named `fields.values` alone, a value of the draft under a name no field declares that the read filter leaves out. At `define`: an entry of a type this edition does not carry, or one that carries `parent`, named `fields.schema[<i>]`. |
| `CONTRACT_VALUE_UNENUMERATED` | The text given for a `choice` is no value of its enumeration. |

A field `define` refuses in its form -- a name outside the grammar or given
twice, an `enumeration` on a type other than `choice` or one the version does
not declare, a mark that is no boolean, a `parent` that is no position of an
earlier entry -- is `ARGUMENT_INVALID` naming its path, such as
`fields.schema[2].name` or `fields.schema[2].parent`. A version with more
than 1,000 entries in `fields.schema` is `INVALID_VALUE` naming
`fields.schema`, in every edition, before any entry is checked.

</details>

#### What the community edition does not carry

The community edition carries the control field types above and nothing
beyond them. It has:

- **No records and no lists of records.** The type `record`, a field whose
  members are fields of their own, is not carried.
- **No references with a version.** The type `versioned_ref` is not carried.
- **No protection classes.** No control field is marked confidential, and no
  read is filtered by such a class: whoever may read an item reads all its
  control fields and their history.
- **No schema register.** The versions of a schema live in the item type that
  declares them; there is no register of schemas shared between item types or
  scopes.

The store line carries the structure of a record all the same:
`control_field.parent_field_id`, the field a member belongs to, and the tree
of the list elements, `item_field_list_element.parent_element_id`,
`member_field_id` and `node_kind`, and `typed_field_id`, the column the
database generates from `member_field_id` and `control_field_id`, through
which the keys of an element point to the field that declares it (see
[docs/data-model/store-line.md](docs/data-model/store-line.md)). The core
of the service uses it: `define` reads `parent` on an entry and writes the
parent field of a member, and an act writes the value of a field with
members as the tree of its list, one element of the kind `record` per
record, `list` per member marked `many` and `value` per other member, and
reads it back as the JSON value it was sent as -- where the type check of
the build admits such a version. The community type check admits none:
`define` refuses the types `record` and `versioned_ref` and an entry that
carries `parent` with `CONTRACT_FIELD_MISTYPED`, a `parent` that is no
position of an earlier entry with `ARGUMENT_INVALID` at its path in every
build, and every member beyond the six above whose value is not `null` with
`CONTRACT_FIELD_UNDECLARED`; a member given as `null` counts as not sent. So
the community edition writes no parent field, no parent element and no
member, and every element it writes carries the default `value` in
`node_kind`.

Three parts of the service are public interfaces in `ai.kumbuka.worklist.domain`,
each with one community default, an application-scoped bean that a build
replaces with a CDI alternative with a priority:

| Interface | Community default |
|---|---|
| `ControlFieldTypeCheck` | `CommunityControlFieldTypeCheck`: checks the values of every act that writes values -- the first act, an `update` of an open item or one in progress, a change of type -- and every `define` against the seven types above, lists of at most 1,000 elements, no `parent` on an entry, and no member a build adds to an entry (`SchemaAdditions`, below); a member nobody declares never reaches it, and its entry is refused, by the core or by the check's own refusal of that entry. A write into a draft does not pass through it. `define` asks it told the technical identity of the scope and the name of the type (`definitionRefusals(DefinedType, SchemaDraft)`, which by default answers what `definitionRefusals(SchemaDraft)` answers): for a type the scope declares under the lock of the row of the type, and for a name it does not declare, which has no row to lock, without a lock; its first refusal comes before `ITEM_TYPE_UNKNOWN`. |
| `ControlFieldAdditionalStorage` | `CommunityControlFieldAdditionalStorage`: keeps nothing beyond the rows the service writes. |
| `ControlFieldReadFilter` | `CommunityControlFieldReadFilter`: answers every value as it stands and lets every field be listed by. Every question is told the facts of the call (`CallerFacts`: the subject and the names of the rights the caller holds in the scope addressed, as `CallerFactsSource`, below, answers them). `answered` is asked for every value under the declaration of its field; `answeredUndeclared`, with the scope, the item type of the draft (an empty `Optional` without one), the name and the whole value, for a value of a draft whose name the version in force of the item's type does not declare at its top, and for every value of a draft without a type or whose type has no version in force; it answers the value or an empty `Optional`, which leaves the name out of `fields.values`. `listable` is asked by `query` of items, once per control field the call names under `filter` or in `sort` that a version declares at the top of its schema, with every such declaration, before a value, the cursor's filter, the sort or a row of the items is read; a field it refuses is `ROLE_INSUFFICIENT`. An `update` of control fields and a `submit` refused by the type check ask `answered` and `answeredUndeclared` as a read does: a value answered otherwise than as it is held, one `withholds` says is withheld, or a name left out, is withheld, its write is refused with `ROLE_INSUFFICIENT` unless the field comes back in the form answered, and a refusal of the submit at it is `CONTRACT_FIELD_MISTYPED`; a `submit` also asks `answeredUndeclared` for the undeclared values of the draft, one after another, until one is shown: one shown is `CONTRACT_FIELD_UNDECLARED` before the type check, and the later ones are not asked; only where every one is left out is the submit, after the type check, `CONTRACT_FIELD_MISTYPED` at `fields.values`. `withholds`, a default method answering `false`, lets a filter say that it withholds a value under a declared field whose answer equals the value held, as a draft may hold exactly the form the filter answers in its place: the value then counts as withheld as well, with the same refusals; it is asked with the facts and the value `answered` is handed, only where the answer of `answered` is alike, and not by a read. Whether `answeredUndeclared` answers empty must not depend on the value, whether `withholds` answers true must depend on the caller, the field and which paths the value fills and never on what a withheld path holds, and no method may change the value it is handed; the service checks none of these, and holds the value it compares with before it asks. The workspace a write merges into and a submit checks is read unfiltered. |

Beside the read filter a build replaces, the same way, the source of the
facts the filter is told: `CallerFactsSource` in `ai.kumbuka.worklist.domain`,
with the community default `CommunityCallerFactsSource`, which answers the
facts the service established for the call and decided its permission check
on -- the subject, and the permissions where those facts name the scope, none
where they do not; the subject alone, with no right, for a call without facts.
A build may so name a right in the one scope it is granted in. The source is
asked at most once per call and scope, when the core first asks the read
filter a question in that scope, and not at all by a call that asks it none;
an answer that is `null` or names another subject than the caller's fails the
call as `UNEXPECTED_FAILURE`. The permission check of the doors does not read
it.

One more part belongs to the surface: `SchemaAdditions` in
`ai.kumbuka.worklist.surface`, with the community default
`CommunitySchemaAdditions`, which adds nothing, replaced the same way. It
declares the members a build adds to an entry of `fields.schema` of `define`
(each with its name, JSON type, whether it is required, and description, in
their order) and the field types it carries beyond the seven above (each with
its name and description). Every reader of the declaration is handed the one
bean: the document of `GET /api/declaration` with its version, the start-up
check of the declaration, the tool list of the MCP surface, and the form
check of `define`. The description of `fields` of `define` is generated from
the core's text followed by the added types and then the added members. It
declares as well the permissions the build checks without a call of its own
(wire names, in their order) and the forms it may answer in place of a value
(each the object answered and its description, `ValueForm`); the document
carries them under `permissions` and `value_forms`, and the answer to
`tools/list` alike, each only where the build names any. With the community
default the version of the document, and with it its canonical content, are
the ones of the community edition, and the tool list carries the tools alone. An added member
that arrives is handed to the type check unread, under its declared name, in
`SchemaDraft.added`; whether it is required, which values it takes and
whether a field of an added type is taken are the type check's to decide. An
added member named as one of the six members of the core or declared twice,
an added type named as one of the seven community types or declared twice,
and a permission that is blank, names a permission of the core's catalogue
(`WorklistPermission.CATALOGUE`) or is declared twice refuse the start of the
service.

### The administration surface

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

### How isolation is built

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
| `kumbuka_worklist` | `USAGE` on the schema; table privileges named one table at a time; `SELECT` on two platform views, `platform.scope_access` and `platform.tag_access` | The service connects as this and nothing else. Neither superuser nor `BYPASSRLS` -- either would make every policy in the schema inert. It **owns nothing anywhere.** |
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

- exactly `SELECT`, `INSERT`, `UPDATE` on the tables of the vocabulary, the
  planning and the item, with `DELETE` only where a verb genuinely deletes --
  an item's tags for `tag_detach`, and a draft with its references, criteria
  and relations for `discard` -- and never `TRUNCATE`, `TRIGGER` or
  `REFERENCES`;
- exactly `SELECT` and `INSERT` on the append-only tables -- the fulfilment
  ledger and the addenda of an item, the acts on an item and on an item type,
  and the values and lists an act wrote -- so that nothing in them can be
  changed or removed;
- exactly `SELECT` and `INSERT` as table privileges on the item types, their
  schema versions, enumerations and control fields, and on the projection of
  the values in force; `SELECT`, `INSERT` and `DELETE` on the members of the
  lists in force (`item_field_member`) and on the draft workspace of control
  field values (`item_draft_fields`); and beside them `UPDATE` of named
  columns alone, which `SchemaRelationInventoryIT` holds: the state of a
  schema version and its two instants, which `activate` moves, the projected
  value in force of a field, the document of a draft workspace, and
  `item_type.created_at`, which serves the row lock of a type and is never
  written;
- nothing whatever on `flyway_schema_history`, which belongs to the migrator;
- and that the runtime role owns nothing, so the privileges above are grants
  rather than an owner's implicit set.

The kit's `ServiceRoleConformanceProbe` then asks the whole catalog whether
the role holds anything outside its own schema but the platform's published
views, which also covers any other service sharing the database.
`SchemaRelationInventoryIT` holds which relations the schema is supposed to
have, and that the retired lease table stays gone.

</details>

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
> without it. The role password set by `V1__schema_and_roles.sql` is a
> placeholder: rotate it (`ALTER ROLE kumbuka_worklist PASSWORD ...`) on any
> deployment reachable from outside a development machine. See
> [Configuration](#configuration).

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
| [`release.yml`](.github/workflows/release.yml) | On a `vX.Y.Z` tag: the suite at the tag, then the image to `ghcr.io/kumbuka-ai/kumbuka-worklist` and the library jar `ai.kumbuka:kumbuka-worklist` with its `declaration.json` to GitHub Packages, then the GitHub release with the tag's section of [`CHANGELOG.md`](CHANGELOG.md); a tag without that section is refused before anything is built, and a published version is never published again |
| [`docs-fragment-check.yml`](.github/workflows/docs-fragment-check.yml) | Checks the release's documentation fragment when the release workflow changes |
| [`pr-trailers.yml`](.github/workflows/pr-trailers.yml) | Checks the trailers at the end of a pull request description |

## Project layout

```text
backend/
  src/main/java/ai/kumbuka/worklist/
    adapter/      REST (rest) and MCP (mcp) expositions, wire payloads (payload)
    surface/      the verb and administration surfaces, declaration, refusal catalogue
    domain/       items, planning, vocabulary, item types, control fields, number space
    repository/   database access
    tenancy/      tenant binding, RLS session setting, start-up guards
    platform/     system roles, scope directory, facts of a call
  src/main/resources/db/migration/   Flyway migrations of the worklist schema
  src/main/resources/db/bootstrap/   psql script that opens a scope
  Dockerfile
docs/             architecture, roles and permissions, the data model of the store line
migration/        psql scripts of the cut-over from the previous migration line
scripts/          SQL helpers (a read-only reporting view)
```

Every table and column of the schema, with its type, its keys and the
privileges of the runtime role, is described in
[docs/data-model/store-line.md](docs/data-model/store-line.md); a test applies
the migrations and holds the document to what the database then shows.

## Architecture

One Quarkus service with two thin adapters, REST and MCP, over one verb
surface, domain services and a repository layer, on its own PostgreSQL schema
isolated per tenant by row-level security. The architecture documentation is
in [docs/architecture](docs/architecture/README.md).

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
