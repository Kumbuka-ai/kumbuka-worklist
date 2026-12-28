<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# The data model of the store line

The tables of the schema `worklist` as the migrations V1 to V9 under
`backend/src/main/resources/db/migration/` create them, and a proposal of how
the attribute tables of the line before them map onto this schema.

Part 1 describes every table and every column the line creates, in a fixed
form per table, so that a copy script can be written against this document
without reading the migrations. Part 2 is a proposal and binds nothing.

The document is held to the migrations by `DataModelDocumentIT`, which applies
the line to an empty database and compares every table and column, with its
type and whether it is required, the keys of every table and the privileges of
the runtime role, with what the catalogue of the database shows; and by `AttributeMappingTest`, which
reads the attribute tables of the line before and checks that Part 2 gives
every column and every type of them a destination.

## How to read Part 1

Each table has a heading with its name and a sentence of what a row is,
followed by three parts in this order:

- a table of its columns in the order the migration declares them: the name,
  the type as PostgreSQL names it, whether the column is required (`NOT NULL`),
  and what it means;
- its keys: the primary key, the unique constraints and unique indexes, and
  the foreign keys with the columns they reference;
- a table of the privileges the runtime role `kumbuka_worklist` holds on the
  table and, where it holds privileges on single columns only, on those.

Every table carries `tenant_id` and `scope_id`, has row-level security enabled
and forced, and one policy `<table>_tenant_isolation` that admits a row only
when its `tenant_id` is the tenant the session bound. The migrator owns every
table; the runtime role owns none and never holds `TRUNCATE`, `REFERENCES` or
`TRIGGER`. Times are `timestamp with time zone`.

## Part 1: the tables

### V1: The schema and its roles

V1 creates the schema `worklist`, the runtime role `kumbuka_worklist` and the trigger functions the later migrations attach. It creates no table.

### V2: Vocabulary and planning

What a scope declares and its planning layer: the selectors and number spaces of its views, its status words and relation types, the optional properties it uses, its workstreams, milestones and iterations, its settings, the column preferences of an actor and the ledger of spent idempotency keys.

#### `selector`

The declared head of an address, one per view of a scope; its token is the name of the view.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `pk` | `bigint` | yes | The surrogate key of the selector. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `token` | `text` | yes | The name of the view the selector heads (`item`, `iteration`, `milestone`, `workstream`); never changes. |
| `status` | `text` | yes | Whether the selector is `declared` or `withdrawn`. Default `'declared'::text`. |
| `created_at` | `timestamp with time zone` | yes | When the selector was declared. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the row last changed. Default `now()`. |

Keys:

- primary key (`pk`);
- unique (`tenant_id`, `pk`);
- unique (`tenant_id`, `scope_id`, `token`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

#### `number_space`

The high-water mark of the numbers of one view of a scope; a number once handed out is never handed out again.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `pk` | `bigint` | yes | The surrogate key of the number space. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `selector_pk` | `bigint` | yes | The selector of the view this number space belongs to. |
| `view` | `text` | yes | The view whose numbers this space hands out, filled from the selector where the insert names only the selector. |
| `high_water_mark` | `bigint` | yes | The highest number handed out so far; it never moves back. Default `0`. |
| `created_at` | `timestamp with time zone` | yes | When the number space was opened. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the mark last moved. Default `now()`. |

Keys:

- primary key (`pk`);
- unique (`tenant_id`, `pk`);
- foreign key (`tenant_id`, `selector_pk`) to `selector` (`tenant_id`, `pk`);
- unique index over (`tenant_id, scope_id, selector_pk`);
- unique index over (`tenant_id, scope_id, view`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

#### `item_status`

A status word a scope declares, with its predicates and the phase they bind it to.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `pk` | `bigint` | yes | The surrogate key of the status. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `name` | `text` | yes | The status word. |
| `description` | `text` | no | A free description of the status. |
| `rank` | `integer` | yes | The place of the status in the order of the scope. Default `0`. |
| `actionable` | `boolean` | yes | Whether an item in this status can be worked on. |
| `in_progress` | `boolean` | yes | Whether this status means the work is under way; binds the phase `in_progress`. |
| `closed` | `boolean` | yes | Whether this status ends the item; binds the phase `closed`. |
| `successful` | `boolean` | yes | Whether a closed item in this status was done successfully. Default `false`. |
| `reviewed` | `boolean` | yes | Whether this status says the item was reviewed. Default `false`. |
| `approved` | `boolean` | yes | Whether this status says the item was approved. Default `false`. |
| `verified` | `boolean` | yes | Whether this status says the item was verified. Default `false`. |
| `phase` | `text` | yes | The phase the status is bound to, generated from `closed` and `in_progress`. Generated and stored: `CASE WHEN closed THEN 'closed'::text WHEN in_progress THEN 'in_progress'::text ELSE 'open'::text END`. |
| `status` | `text` | yes | Whether the status is `declared` or `withdrawn`; a used status is withdrawn, never retyped. Default `'declared'::text`. |
| `created_at` | `timestamp with time zone` | yes | When the status was declared. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the row last changed. Default `now()`. |

Keys:

- primary key (`pk`);
- unique (`tenant_id`, `pk`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

#### `relation_type`

A type of edge between two items that a scope declares.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `pk` | `bigint` | yes | The surrogate key of the relation type. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `name` | `text` | yes | The name of the relation type. |
| `description` | `text` | no | A free description of the relation type. |
| `rank` | `integer` | yes | The place of the relation type in the order of the scope. Default `0`. |
| `blocks` | `boolean` | yes | Whether an edge of this type blocks its target. Default `false`. |
| `target_status_pk` | `bigint` | no | The status the item an edge closes takes; only `duplicate_of` carries one. |
| `status` | `text` | yes | Whether the relation type is `declared` or `withdrawn`. Default `'declared'::text`. |
| `created_at` | `timestamp with time zone` | yes | When the relation type was declared. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the row last changed. Default `now()`. |

Keys:

- primary key (`pk`);
- unique (`tenant_id`, `pk`);
- foreign key (`tenant_id`, `target_status_pk`) to `item_status` (`tenant_id`, `pk`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

#### `scope_usage`

An optional predicate or property that a scope declares it uses.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `name` | `text` | yes | The predicate or property used: `reviewed`, `approved`, `verified`, `priority` or `severity`. |
| `created_at` | `timestamp with time zone` | yes | When the scope declared the usage. Default `now()`. |

Keys:

- primary key (`tenant_id`, `scope_id`, `name`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

#### `workstream`

A body of work of a scope; one per scope is the default every item lands in that names none.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `uuid` | yes | The identity of the workstream. Default `gen_random_uuid()`. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `number` | `bigint` | yes | The number of the workstream in its scope, part of its address; never changes. |
| `token` | `text` | yes | The name of the workstream in its scope. |
| `description` | `text` | yes | What the body of work is about. |
| `status` | `text` | yes | Whether the workstream is `declared` or `withdrawn`. Default `'declared'::text`. |
| `is_default` | `boolean` | yes | Whether this is the default workstream of its scope. Default `false`. |
| `conflict_token` | `text` | yes | The conflict token as text, for the image one release older, which compared against this column: the service writes it with every change, as the time of the change in ISO-8601, in `AggregateRoot.born` and `AggregateRoot.stamp` (field `storedToken`), and never reads it; it reads the token from the time of the last change itself. Default `(gen_random_uuid())::text`. |
| `created_at` | `timestamp with time zone` | yes | When the workstream was created. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the workstream last changed, written by the service from its clock; the conflict token of a write. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `number`);
- unique (`tenant_id`, `id`);
- unique (`tenant_id`, `scope_id`, `token`);
- unique index over (`tenant_id, scope_id`) where `(is_default = true)`.

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

#### `milestone`

A goal of a scope, or one of the three marker rows that carry no goal.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `uuid` | yes | The identity of the milestone. Default `gen_random_uuid()`. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `number` | `bigint` | yes | The number of the milestone in its scope, part of its address; never changes. |
| `title` | `text` | yes | The title of the milestone. |
| `kind` | `text` | yes | `milestone` for a goal, or the marker `not_assessed`, `off_path` or `no_vision`. Default `'milestone'::text`. |
| `status` | `text` | yes | `planned`, `active` or `closed`; at most one milestone of a scope is active. Default `'planned'::text`. |
| `vision` | `text` | no | The vision of the goal; a marker carries none. |
| `mission` | `text` | no | The mission of the goal; a marker carries none. |
| `rank` | `integer` | yes | The place of the milestone in the order of the scope. Default `0`. |
| `conflict_token` | `text` | yes | The conflict token as text, for the image one release older, which compared against this column: the service writes it with every change, as the time of the change in ISO-8601, in `AggregateRoot.born` and `AggregateRoot.stamp` (field `storedToken`), and never reads it; it reads the token from the time of the last change itself. Default `(gen_random_uuid())::text`. |
| `created_at` | `timestamp with time zone` | yes | When the milestone was created. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the milestone last changed, written by the service from its clock; the conflict token of a write. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `number`);
- unique (`tenant_id`, `id`);
- unique index over (`tenant_id, scope_id`) where `(status = 'active'::text)`.

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

#### `iteration`

A period on the time axis of a scope, into which items are planned.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `uuid` | yes | The identity of the iteration. Default `gen_random_uuid()`. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `number` | `bigint` | yes | The number of the iteration in its scope, part of its address; never changes. |
| `title` | `text` | yes | The title of the iteration. |
| `motto` | `text` | yes | The motto of the iteration. |
| `description` | `text` | yes | What the iteration is for. |
| `rank` | `integer` | yes | The place of the iteration in the order of the scope. Default `0`. |
| `closed_at` | `timestamp with time zone` | no | When the iteration was closed; empty while it is open. |
| `conflict_token` | `text` | yes | The conflict token as text, for the image one release older, which compared against this column: the service writes it with every change, as the time of the change in ISO-8601, in `AggregateRoot.born` and `AggregateRoot.stamp` (field `storedToken`), and never reads it; it reads the token from the time of the last change itself. Default `(gen_random_uuid())::text`. |
| `created_at` | `timestamp with time zone` | yes | When the iteration was created. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the iteration last changed, written by the service from its clock; the conflict token of a write. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `number`);
- unique (`tenant_id`, `id`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

#### `scope_setting`

What a scope decides about its planning, one row per scope.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `max_planned_iterations` | `integer` | yes | How many iterations may be planned at once. Default `100`. |
| `warn_planned_iterations` | `integer` | yes | From how many planned iterations on the service warns. Default `100`. |
| `max_memberships_per_iteration` | `integer` | yes | How many items one iteration may hold. Default `1000`. |
| `warn_memberships_per_iteration` | `integer` | yes | From how many items in one iteration on the service warns. Default `1000`. |
| `default_columns` | `text[]` | yes | The columns of the listing of the scope for an actor who chose none. Default `'{}'::text[]`. |
| `current_iteration_number` | `bigint` | no | The iteration the scope works in now. |
| `conflict_token` | `text` | yes | The conflict token as text, for the image one release older, which compared against this column: the service writes it with every change, as the time of the change in ISO-8601, in `AggregateRoot.born` and `AggregateRoot.stamp` (field `storedToken`), and never reads it; it reads the token from the time of the last change itself. Default `(gen_random_uuid())::text`. |
| `created_at` | `timestamp with time zone` | yes | When the settings were first written. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the settings last changed, written by the service from its clock; the conflict token of a write. |

Keys:

- primary key (`tenant_id`, `scope_id`);
- foreign key (`tenant_id`, `scope_id`, `current_iteration_number`) to `iteration` (`tenant_id`, `scope_id`, `number`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

#### `view_preference`

The columns one actor chose for the listing of a scope.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `actor` | `text` | yes | The subject of the actor whose choice this is. |
| `columns` | `text[]` | yes | The columns the actor chose, in order. Default `'{}'::text[]`. |
| `created_at` | `timestamp with time zone` | yes | When the choice was first written. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the choice last changed. Default `now()`. |

Keys:

- primary key (`tenant_id`, `scope_id`, `actor`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

#### `idempotency_key`

The ledger of spent idempotency keys of create, one row per tenant, scope, caller and key.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The surrogate key of the entry. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `idempotency_key` | `text` | yes | The key the caller sent. |
| `caller_digest` | `text` | no | The SHA-256 of the subject of the caller in hexadecimal; tells two callers apart and names neither. |
| `call_name` | `text` | yes | The call the key was spent on. |
| `argument_digest` | `text` | yes | The digest of the arguments of that call, to refuse a reuse of the key with other arguments. |
| `produced_view` | `text` | yes | The view of the object the call produced. |
| `produced_number` | `bigint` | yes | The number of the object the call produced. |
| `first_seen_at` | `timestamp with time zone` | yes | When the key was first spent; an expired key is written over. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `caller_digest`, `idempotency_key`), nulls not distinct.

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

### V3: Item types and their schema versions

An item type is declared vocabulary of a scope and the owner of a schema in versions; a version declares the control fields, their enumerations and the marks `many` and `required`, and one version of a type is in force.

#### `item_type`

A type of item a scope declares by its name, the owner of a schema in versions.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the item type. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `name` | `text` | yes | The name of the item type in its scope. |
| `created_at` | `timestamp with time zone` | yes | When the item type was declared; the service never changes it. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `name`);
- unique (`tenant_id`, `scope_id`, `id`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |
| column `created_at` | `UPDATE` |

#### `type_schema_version`

One version of the schema of an item type, numbered from 1 per type; at most one version of a type is in force.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the version. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `item_type_id` | `bigint` | yes | The item type whose schema this version is. |
| `version` | `integer` | yes | The number of the version within its type, from 1. |
| `state` | `text` | yes | `draft`, `active` (in force) or `retired`. |
| `activated_at` | `timestamp with time zone` | no | When the version was put in force; empty while it is a draft. |
| `left_force_at` | `timestamp with time zone` | no | When the version left force, as a later version of its type came into force. |
| `created_at` | `timestamp with time zone` | yes | When the version was defined. |
| `seed` | `boolean` | yes | Added by V6, default false: whether a provisioning of the scope wrote the version rather than a `define`. No call of the service writes it. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `item_type_id`, `id`);
- unique (`tenant_id`, `scope_id`, `item_type_id`, `version`);
- unique (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `item_type_id`) to `item_type` (`tenant_id`, `scope_id`, `id`);
- unique index over (`tenant_id, scope_id, item_type_id`) where `(state = 'active'::text)`.

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |
| column `activated_at` | `UPDATE` |
| column `left_force_at` | `UPDATE` |
| column `state` | `UPDATE` |

#### `enumeration`

A named list of values a schema version declares for its choice fields.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the enumeration. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `definition_version_id` | `bigint` | yes | The schema version that declares the enumeration. |
| `name` | `text` | yes | The name of the enumeration in its version, an identifier. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `id`);
- unique (`tenant_id`, `scope_id`, `definition_version_id`, `id`);
- unique (`tenant_id`, `scope_id`, `definition_version_id`, `name`);
- foreign key (`tenant_id`, `scope_id`, `definition_version_id`) to `type_schema_version` (`tenant_id`, `scope_id`, `id`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |

#### `enumeration_value`

One value of an enumeration, by its text and its place in the list.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the value. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `enumeration_id` | `bigint` | yes | The enumeration the value belongs to. |
| `value` | `text` | yes | The text of the value, 1 to 200 characters, unique in its enumeration. |
| `ordinal` | `integer` | yes | The place of the value in its enumeration, from 1. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `enumeration_id`, `id`);
- unique (`tenant_id`, `scope_id`, `enumeration_id`, `ordinal`);
- unique (`tenant_id`, `scope_id`, `id`);
- unique (`tenant_id`, `scope_id`, `enumeration_id`, `value`);
- foreign key (`tenant_id`, `scope_id`, `enumeration_id`) to `enumeration` (`tenant_id`, `scope_id`, `id`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |

#### `control_field`

A field the schema of a version declares, with its name, its type and its marks.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the field. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `definition_version_id` | `bigint` | yes | The schema version that declares the field. |
| `name` | `text` | yes | The name of the field, an identifier, unique among the fields of one parent in its version. |
| `type` | `text` | yes | The type of the field: `boolean`, `number`, `date`, `text`, `choice`, `ref`, `secret_ref`, `record` or `versioned_ref`. |
| `enumeration_id` | `bigint` | no | The enumeration a field of the type `choice` takes its values from; empty for every other type. |
| `many` | `boolean` | yes | Whether the field holds an ordered list of values of its type rather than one value. Default `false`. |
| `parent_field_id` | `bigint` | no | The record this field is a member of, a field of the same version declared before it; empty at the top. |
| `required` | `boolean` | yes | Whether an item of the version carries a value of the field from its first act on. Default `false`. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `id`, `enumeration_id`);
- unique (`tenant_id`, `scope_id`, `id`, `type`);
- unique (`tenant_id`, `scope_id`, `id`);
- unique (`tenant_id`, `scope_id`, `definition_version_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `definition_version_id`, `parent_field_id`) to `control_field` (`tenant_id`, `scope_id`, `definition_version_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `definition_version_id`, `enumeration_id`) to `enumeration` (`tenant_id`, `scope_id`, `definition_version_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `definition_version_id`) to `type_schema_version` (`tenant_id`, `scope_id`, `id`);
- unique index over (`tenant_id, scope_id, definition_version_id, COALESCE(parent_field_id, (0)::bigint), name`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |

### V4: The item and what stands beside it

The item with its phase, status, goal, body of work, property core, type and schema version; beside it its references, typed edges, acceptance criteria with their fulfilment ledger, addenda, tags and places in iterations.

#### `item`

What a scope intends to do, one entry of it, addressed by its number in its scope.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `uuid` | yes | The identity of the item. Default `gen_random_uuid()`. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `number` | `bigint` | yes | The number of the item in its scope, part of its address; never changes. |
| `title` | `text` | yes | The title of the item. |
| `description` | `text` | no | The description of the item. |
| `phase` | `text` | yes | `draft`, `open`, `in_progress` or `closed`; written by the transitions alone. Default `'open'::text`. |
| `status_pk` | `bigint` | yes | The status word of the item. |
| `milestone_number` | `bigint` | no | The milestone the item serves. |
| `workstream_number` | `bigint` | yes | The body of work the item belongs to. |
| `item_type_id` | `bigint` | no | The item type of the item; an item without a type carries no control fields. |
| `type_schema_version_id` | `bigint` | no | The schema version of the type of the item, taken at submit or intake and kept when a later version of the type is put in force; a change of the type of an open item sets the version in force of the new type, or none; a draft carries none. |
| `creator` | `text` | no | The subject that created the item. |
| `contributor` | `jsonb` | no | The subjects that contributed to the item, as a JSON array. |
| `parent_number` | `bigint` | no | The item this item is a part of. |
| `priority` | `text` | no | `high`, `medium`, `low` or `unassigned`. |
| `severity` | `text` | no | `blocker`, `critical`, `major`, `normal`, `minor` or `unassigned`. |
| `close_date` | `timestamp with time zone` | no | When the item was closed. |
| `conflict_token` | `text` | yes | The conflict token as text, for the image one release older, which compared against this column: the service writes it with every change, as the time of the change in ISO-8601, in `AggregateRoot.born` and `AggregateRoot.stamp` (field `storedToken`), and never reads it; it reads the token from the time of the last change itself. Default `(gen_random_uuid())::text`. |
| `created_at` | `timestamp with time zone` | yes | When the item was created. Default `now()`. |
| `changed_at` | `timestamp with time zone` | yes | When the item last changed effectively, written by the service from its clock; the conflict token of a write. |
| `due_date` | `date` | no | The calendar day the item is due, as the caller wrote it; empty where none was set. Added by V9. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `number`);
- unique (`tenant_id`, `id`);
- unique (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `parent_number`) to `item` (`tenant_id`, `scope_id`, `number`);
- foreign key (`tenant_id`, `status_pk`) to `item_status` (`tenant_id`, `pk`);
- foreign key (`tenant_id`, `scope_id`, `item_type_id`) to `item_type` (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `milestone_number`) to `milestone` (`tenant_id`, `scope_id`, `number`);
- foreign key (`tenant_id`, `scope_id`, `item_type_id`, `type_schema_version_id`) to `type_schema_version` (`tenant_id`, `scope_id`, `item_type_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `workstream_number`) to `workstream` (`tenant_id`, `scope_id`, `number`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `DELETE, INSERT, SELECT, UPDATE` |

#### `item_reference`

A pointer from an item to something outside the service, at its place in an ordered list, never resolved.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `pk` | `bigint` | yes | The surrogate key of the reference. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `item_number` | `bigint` | yes | The item the reference belongs to. |
| `ordinal` | `integer` | yes | The place of the reference in the list of its item, from 0. |
| `label` | `text` | no | A label of the reference. |
| `target` | `text` | yes | What the reference points to. |
| `status` | `text` | yes | `asserted`, or `withdrawn` once cancelled. Default `'asserted'::text`. |
| `ended_at` | `timestamp with time zone` | no | When the reference was cancelled. |
| `ended_by` | `text` | no | Who cancelled the reference. |
| `end_reason` | `text` | no | Why the reference was cancelled. |
| `created_at` | `timestamp with time zone` | yes | When the reference was asserted. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the row last changed. Default `now()`. |

Keys:

- primary key (`pk`);
- unique (`tenant_id`, `pk`);
- foreign key (`tenant_id`, `scope_id`, `item_number`) to `item` (`tenant_id`, `scope_id`, `number`);
- unique index over (`tenant_id, scope_id, item_number, ordinal`) where `(status <> 'withdrawn'::text)`.

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `DELETE, INSERT, SELECT, UPDATE` |

#### `item_relation`

A typed edge from one item to another of the same scope, one row per pair and type.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `from_item_number` | `bigint` | yes | The item the edge starts at. |
| `to_item_number` | `bigint` | yes | The item the edge points to. |
| `relation_type_pk` | `bigint` | yes | The type of the edge. |
| `metadata` | `jsonb` | yes | Further data of the edge, a JSON object. Default `'{}'::jsonb`. |
| `status` | `text` | yes | `asserted`, or `withdrawn` once cancelled; asserted again on the same row. Default `'asserted'::text`. |
| `ended_at` | `timestamp with time zone` | no | When the edge was cancelled. |
| `ended_by` | `text` | no | Who cancelled the edge. |
| `end_reason` | `text` | no | Why the edge was cancelled. |
| `created_at` | `timestamp with time zone` | yes | When the edge was first asserted. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the row last changed. Default `now()`. |

Keys:

- primary key (`tenant_id`, `scope_id`, `from_item_number`, `to_item_number`, `relation_type_pk`);
- foreign key (`tenant_id`, `scope_id`, `from_item_number`) to `item` (`tenant_id`, `scope_id`, `number`);
- foreign key (`tenant_id`, `scope_id`, `to_item_number`) to `item` (`tenant_id`, `scope_id`, `number`);
- foreign key (`tenant_id`, `relation_type_pk`) to `relation_type` (`tenant_id`, `pk`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `DELETE, INSERT, SELECT, UPDATE` |

#### `item_criterion`

An acceptance criterion of an item, numbered from 1 per item.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `pk` | `bigint` | yes | The surrogate key of the criterion. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `item_number` | `bigint` | yes | The item the criterion belongs to. |
| `number` | `bigint` | yes | The number of the criterion within its item, from 1; kept when it is withdrawn. |
| `text` | `text` | yes | What the criterion demands. |
| `status` | `text` | yes | `asserted` or `withdrawn`. Default `'asserted'::text`. |
| `created_at` | `timestamp with time zone` | yes | When the criterion was written. |
| `updated_at` | `timestamp with time zone` | yes | When the criterion last changed. |

Keys:

- primary key (`pk`);
- foreign key (`tenant_id`, `scope_id`, `item_number`) to `item` (`tenant_id`, `scope_id`, `number`);
- unique index over (`tenant_id, scope_id, item_number, number`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `DELETE, INSERT, SELECT, UPDATE` |

#### `item_fulfilment`

One entry of the fulfilment ledger of the criteria of an item, appended and never changed.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `pk` | `bigint` | yes | The surrogate key of the entry. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `item_number` | `bigint` | yes | The item whose criterion the entry books. |
| `criterion_number` | `bigint` | yes | The criterion the entry books. |
| `instance` | `text` | yes | The instance of work the entry is booked for. |
| `status` | `text` | yes | `met`, `not_met` or `not_applicable`. |
| `evidence` | `text` | yes | What shows the status. |
| `actor` | `text` | yes | Who booked the entry. |
| `booked_at` | `timestamp with time zone` | yes | When the entry was booked. |

Keys:

- primary key (`pk`);
- foreign key (`tenant_id`, `scope_id`, `item_number`) to `item` (`tenant_id`, `scope_id`, `number`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |

#### `item_addendum`

A text beside the frozen content of an item, appended and never changed.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `pk` | `bigint` | yes | The surrogate key of the addendum. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `item_number` | `bigint` | yes | The item the addendum stands beside. |
| `text` | `text` | yes | The text of the addendum. |
| `author` | `text` | yes | Who wrote the addendum. |
| `delegated_identity` | `text` | no | The identity the author acted for, where it acted for one. |
| `written_at` | `timestamp with time zone` | yes | When the addendum was written. |

Keys:

- primary key (`pk`);
- foreign key (`tenant_id`, `scope_id`, `item_number`) to `item` (`tenant_id`, `scope_id`, `number`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |

#### `item_tag`

A tag of the vocabulary of the platform that an item carries.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `item_number` | `bigint` | yes | The item that carries the tag. |
| `tag_id` | `uuid` | yes | The identity of the tag at the platform. |
| `attached_by` | `text` | yes | Who attached the tag. |
| `attached_at` | `timestamp with time zone` | yes | When the tag was attached. Default `now()`. |

Keys:

- primary key (`tenant_id`, `scope_id`, `item_number`, `tag_id`);
- foreign key (`tenant_id`, `scope_id`, `item_number`) to `item` (`tenant_id`, `scope_id`, `number`) on delete cascade.

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `DELETE, INSERT, SELECT, UPDATE` |

#### `iteration_membership`

The place of an item in an iteration.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `iteration_number` | `bigint` | yes | The iteration the item is planned into. |
| `item_number` | `bigint` | yes | The item planned. |
| `position` | `integer` | yes | The place of the item in the iteration, from 0. |
| `status` | `text` | yes | `todo`, `active`, `done` or `dropped`; at most one item of an iteration is active. Default `'todo'::text`. |
| `created_at` | `timestamp with time zone` | yes | When the item was planned into the iteration. Default `now()`. |
| `updated_at` | `timestamp with time zone` | yes | When the membership last changed. Default `now()`. |

Keys:

- primary key (`tenant_id`, `scope_id`, `iteration_number`, `item_number`);
- foreign key (`tenant_id`, `scope_id`, `item_number`) to `item` (`tenant_id`, `scope_id`, `number`);
- foreign key (`tenant_id`, `scope_id`, `iteration_number`) to `iteration` (`tenant_id`, `scope_id`, `number`);
- unique index over (`tenant_id, scope_id, iteration_number`) where `(status = 'active'::text)`.

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT, UPDATE` |

### V5: Acts and control field values

The acts on the control fields of an item, the values and lists they write and never change, the projections of the values in force, and the draft workspace. The value in force of a field is the one of the act with the highest id.

#### `item_act`

An act on the control fields of an item: submit, intake, a later update or a change of type; since V8 also the import of an item by the copy of the cut-over.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the act; the value in force of a field is the one of the act with the highest id. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `item_id` | `uuid` | yes | The item the act is on. |
| `kind` | `text` | yes | `submit`, `intake`, `update` or `retype`; since V8 also `import`, reserved for the copy of the cut-over; no call writes it. |
| `actor_subject` | `text` | yes | The subject of the identity that performed the act. |
| `path` | `text` | yes | The path the act came by: `interface` or `console`; since V8 also `import`, the path of the acts of the copy of the cut-over. |
| `at` | `timestamp with time zone` | yes | When the act was performed. |
| `actor_owner_subject` | `text` | no | Added by V6: the subject of the person the acting identity belongs to; empty where the person acted directly, and on the acts written before V6. |
| `permission` | `text` | no | Added by V6: the permission the call was checked for; empty on the acts written before V6, and by convention of the copy on an act `import` (V8), which no check demands. |
| `authentication_level` | `text` | no | Added by V6: the authentication level of the session the call came from; empty where the call carried none, and on the acts written before V6. A check admits it on the path `console` alone. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `item_id`, `id`);
- unique (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `item_id`) to `item` (`tenant_id`, `scope_id`, `id`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |

#### `field_value`

The value one act writes for one control field not marked many, in the one column its type names; never changed.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the value. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `act_id` | `bigint` | yes | The act that wrote the value. |
| `control_field_id` | `bigint` | yes | The field the value is for. |
| `value_type` | `text` | yes | The type of the value, which is the type of its field. |
| `enumeration_id` | `bigint` | no | The enumeration of the field, for a choice; empty for every other type. |
| `boolean_value` | `boolean` | no | The value of a field of the type `boolean`. |
| `number_value` | `numeric` | no | The value of a field of the type `number`. |
| `date_value` | `date` | no | The value of a field of the type `date`. |
| `text_value` | `text` | no | The value of a field of the type `text`, `ref`, `secret_ref` or `versioned_ref`, at most 4,096 characters. |
| `choice_value_id` | `bigint` | no | The enumeration value of a field of the type `choice`. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `act_id`, `control_field_id`);
- unique (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `control_field_id`, `enumeration_id`) to `control_field` (`tenant_id`, `scope_id`, `id`, `enumeration_id`);
- foreign key (`tenant_id`, `scope_id`, `control_field_id`, `value_type`) to `control_field` (`tenant_id`, `scope_id`, `id`, `type`);
- foreign key (`tenant_id`, `scope_id`, `enumeration_id`, `choice_value_id`) to `enumeration_value` (`tenant_id`, `scope_id`, `enumeration_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `act_id`) to `item_act` (`tenant_id`, `scope_id`, `id`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |

#### `item_field_list`

The list one act writes for one control field marked many, written whole; a list without elements is the empty list.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the list. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `act_id` | `bigint` | yes | The act that wrote the list. |
| `control_field_id` | `bigint` | yes | The field the list is for. |
| `value_type` | `text` | yes | The type of the elements, which is the type of the field. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `act_id`, `control_field_id`);
- unique (`tenant_id`, `scope_id`, `id`, `control_field_id`);
- unique (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `control_field_id`, `value_type`) to `control_field` (`tenant_id`, `scope_id`, `id`, `type`);
- foreign key (`tenant_id`, `scope_id`, `act_id`) to `item_act` (`tenant_id`, `scope_id`, `id`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |

#### `item_field_list_element`

One element of a list an act writes, at its place; never changed.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the element. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `field_list_id` | `bigint` | yes | The list the element belongs to. |
| `control_field_id` | `bigint` | yes | The field of the list. |
| `ordinal` | `integer` | yes | The place of the element among the children of its parent, from 0. |
| `parent_element_id` | `bigint` | no | The element of the same list this element is a child of; empty at the top. |
| `value_type` | `text` | yes | The type of the element. |
| `enumeration_id` | `bigint` | no | The enumeration of the declaration of the element, for a choice; empty for every other type. |
| `boolean_value` | `boolean` | no | The value of a field of the type `boolean`. |
| `number_value` | `numeric` | no | The value of a field of the type `number`. |
| `date_value` | `date` | no | The value of a field of the type `date`. |
| `text_value` | `text` | no | The value of a field of the type `text`, `ref`, `secret_ref` or `versioned_ref`, at most 4,096 characters. |
| `choice_value_id` | `bigint` | no | The enumeration value of a field of the type `choice`. |
| `node_kind` | `text` | yes | `value`, holding one value; `record`, holding its members as children; `list`, holding its values as children. Default `'value'::text`. |
| `member_field_id` | `bigint` | no | The declaration a nested element is a member of; empty at the top, where the field of the list is the declaration. |
| `typed_field_id` | `bigint` | no | The declaration whose type and enumeration the element carries, generated: its member, else the field of its list. Generated and stored: `COALESCE(member_field_id, control_field_id)`. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `field_list_id`, `id`);
- unique (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `typed_field_id`, `enumeration_id`) to `control_field` (`tenant_id`, `scope_id`, `id`, `enumeration_id`);
- foreign key (`tenant_id`, `scope_id`, `typed_field_id`, `value_type`) to `control_field` (`tenant_id`, `scope_id`, `id`, `type`);
- foreign key (`tenant_id`, `scope_id`, `enumeration_id`, `choice_value_id`) to `enumeration_value` (`tenant_id`, `scope_id`, `enumeration_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `field_list_id`, `control_field_id`) to `item_field_list` (`tenant_id`, `scope_id`, `id`, `control_field_id`);
- foreign key (`tenant_id`, `scope_id`, `field_list_id`, `parent_element_id`) to `item_field_list_element` (`tenant_id`, `scope_id`, `field_list_id`, `id`);
- unique index over (`tenant_id, scope_id, field_list_id, choice_value_id`) where `((value_type = 'choice'::text) AND (parent_element_id IS NULL))`;
- unique index over (`tenant_id, scope_id, field_list_id, parent_element_id, member_field_id, choice_value_id`) where `((value_type = 'choice'::text) AND (parent_element_id IS NOT NULL))`;
- unique index over (`tenant_id, scope_id, field_list_id, ordinal, COALESCE(parent_element_id, (0)::bigint)`);
- unique index over (`tenant_id, scope_id, field_list_id, sha256((replace(text_value, '\'::text, '\\'::text))::bytea)`) where `((value_type = 'ref'::text) AND (parent_element_id IS NULL))`;
- unique index over (`tenant_id, scope_id, field_list_id, parent_element_id, member_field_id, sha256((replace(text_value, '\'::text, '\\'::text))::bytea)`) where `((value_type = 'ref'::text) AND (parent_element_id IS NOT NULL))`.

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |

#### `item_field_value`

The value in force of a field of an item not marked many, as the last act wrote it; one row per item and field.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the row. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `item_id` | `uuid` | yes | The item the value is in force for. |
| `control_field_id` | `bigint` | yes | The field. |
| `field_value_id` | `bigint` | yes | The value in force. |
| `act_id` | `bigint` | no | The last act that wrote the field. |
| `boolean_value` | `boolean` | no | A copy of the value in force of a field of the type `boolean`. |
| `number_value` | `numeric` | no | A copy of the value in force of a field of the type `number`. |
| `date_value` | `date` | no | A copy of the value in force of a field of the type `date`. |
| `text_value` | `text` | no | A copy of the value in force of a field of the type `text`, `ref`, `secret_ref` or `versioned_ref`, at most 4,096 characters. |
| `choice_value_id` | `bigint` | no | The enumeration value of a field of the type `choice`. |
| `item_type_id` | `bigint` | no | A copy of the item type of the item, for the listing keys. |
| `item_number` | `bigint` | no | A copy of the number of the item, for the listing keys. |
| `field_name` | `text` | no | A copy of the name of the field, for the listing keys. |
| `choice_ordinal` | `integer` | no | A copy of the place of the chosen enumeration value, for ordering by a choice. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `item_id`, `control_field_id`);
- unique (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `control_field_id`) to `control_field` (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `choice_value_id`) to `enumeration_value` (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `field_value_id`) to `field_value` (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `item_id`) to `item` (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `item_id`, `act_id`) to `item_act` (`tenant_id`, `scope_id`, `item_id`, `id`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |
| column `act_id` | `UPDATE` |
| column `boolean_value` | `UPDATE` |
| column `choice_ordinal` | `UPDATE` |
| column `choice_value_id` | `UPDATE` |
| column `date_value` | `UPDATE` |
| column `field_value_id` | `UPDATE` |
| column `number_value` | `UPDATE` |
| column `text_value` | `UPDATE` |

#### `item_field_member`

An element of the list in force of a field of an item marked many, one row per element without a parent, for a field without members whose type is one the core projects for a listing: `boolean`, `number`, `date`, `text`, `choice`, `ref` or `secret_ref` (`ControlField.PROJECTED_TYPES`). A field of any other type has no row here; its list and its elements stand in `item_field_list` and `item_field_list_element` alone.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the row. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `item_id` | `uuid` | yes | The item the list is in force for. |
| `control_field_id` | `bigint` | yes | The field. |
| `field_list_id` | `bigint` | yes | The list in force the element belongs to. |
| `ordinal` | `integer` | yes | The place of the element in the list, from 0. |
| `value_type` | `text` | yes | The type of the element. |
| `boolean_value` | `boolean` | no | A copy of the element of a field of the type `boolean`. |
| `number_value` | `numeric` | no | A copy of the element of a field of the type `number`. |
| `date_value` | `date` | no | A copy of the element of a field of the type `date`. |
| `text_value` | `text` | no | A copy of the element of a field of the type `text`, `ref` or `secret_ref`, at most 4,096 characters. |
| `choice_value_id` | `bigint` | no | The enumeration value of a field of the type `choice`. |
| `item_type_id` | `bigint` | yes | A copy of the item type of the item, for the listing keys. |
| `item_number` | `bigint` | yes | A copy of the number of the item, for the listing keys. |
| `field_name` | `text` | yes | A copy of the name of the field, for the listing keys. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `item_id`, `control_field_id`, `ordinal`);
- unique (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `control_field_id`, `value_type`) to `control_field` (`tenant_id`, `scope_id`, `id`, `type`);
- foreign key (`tenant_id`, `scope_id`, `choice_value_id`) to `enumeration_value` (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `item_id`) to `item` (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `field_list_id`, `control_field_id`) to `item_field_list` (`tenant_id`, `scope_id`, `id`, `control_field_id`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `DELETE, INSERT, SELECT` |

#### `item_draft_fields`

The values of the control fields a draft carries, as the caller wrote them, unchecked; the one changeable place of the control fields.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the workspace. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `item_id` | `uuid` | yes | The item in phase draft the workspace belongs to. |
| `document` | `jsonb` | yes | The values as written, a JSON object by field name. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `item_id`);
- unique (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `item_id`) to `item` (`tenant_id`, `scope_id`, `id`).

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `DELETE, INSERT, SELECT` |
| column `document` | `UPDATE` |

### V6: Acts on a schema and the provenance of an act

Every committed `type_declare`, `define` and `activate` appends one row of `item_type_act`, in the transaction of the call; a refused call, and a `type_declare` of a name the scope declares already, write none. An act on an item carries, beside its actor and its path, on whose behalf it was made, the permission the call was checked for and the authentication level of its session (the three columns of `item_act` above); a version a provisioning of a scope wrote is marked `seed` (the column of `type_schema_version` above). V6 drops, renames and narrows nothing.

#### `item_type_act`

An act on the schema of an item type: its declaration, a version defined, or a version put in force, and since V8 the import of the type by the copy of the cut-over; appended and never changed.

| Column | Type | Required | Meaning |
|---|---|---|---|
| `id` | `bigint` | yes | The identity of the act. Generated always as identity. |
| `tenant_id` | `uuid` | yes | The tenant the row belongs to; row-level security compares it with the tenant the session bound. |
| `scope_id` | `uuid` | yes | The scope the row belongs to. |
| `item_type_id` | `bigint` | yes | The item type the act is on. |
| `definition_version_id` | `bigint` | no | The version the act defined or put in force, or the version an act `import` (V8) names, by convention of the copy version 1, which no check demands; empty for a declaration, and only for one. |
| `sequence` | `integer` | yes | The place of the act among the acts of its item type, from 1. |
| `kind` | `text` | yes | `declare`, `define` or `activate`; since V8 also `import`, reserved for the copy of the cut-over and naming a version as `define` does; no call writes it. |
| `actor_subject` | `text` | yes | The subject of the identity that made the call; never blank. |
| `actor_owner_subject` | `text` | no | The subject of the person the acting identity belongs to; empty where the person acted directly. |
| `permission` | `text` | no | The permission the call was checked for; empty by convention of the copy on an act `import` (V8), which no check demands. |
| `path` | `text` | no | The path the call came by: `interface` or `console`; since V8 also `import`, the path of the acts of the copy of the cut-over. |
| `authentication_level` | `text` | no | The authentication level of the session the call came from; a check admits it on the path `console` alone. |
| `at` | `timestamp with time zone` | yes | The instant the call wrote into the type or the version it acted on. |

Keys:

- primary key (`id`);
- unique (`tenant_id`, `scope_id`, `id`);
- unique (`tenant_id`, `scope_id`, `item_type_id`, `sequence`);
- foreign key (`tenant_id`, `scope_id`, `item_type_id`) to `item_type` (`tenant_id`, `scope_id`, `id`);
- foreign key (`tenant_id`, `scope_id`, `item_type_id`, `definition_version_id`) to `type_schema_version` (`tenant_id`, `scope_id`, `item_type_id`, `id`), so the version belongs to the item type of the act.

| Grant to `kumbuka_worklist` | Privileges |
|---|---|
| table | `INSERT, SELECT` |

### V7: A choice and a ref unique under a parent per member

V7 drops the two partial unique indexes that hold a choice and a ref once among the children of one parent element, and creates them again under their names with `member_field_id` in the key, right after `parent_element_id` (the two keys of `item_field_list_element` above with `member_field_id`). Under an element of kind `list` the writer of a tree gives every child the member of the list, so a repetition in a list stays refused (that a child fits its parent is kept by the writer before the write, not by the store); under an element of kind `record` the children are different members, and two members may now hold the same ref or the same choice. The new key is the old key with one column more and the same predicate and expression, so every row written before V7 satisfies it. V7 adds and changes no column, check, table, grant or policy; dropping and creating the two indexes again is an exception to the additive rule of the line, admitted for exactly this case, and the same change is V13 of the store line of the dispatch service.

### V8: The act kind and the path import

V8 replaces the checks `ck_item_act_kind`, `ck_item_act_path`, `ck_item_type_act_kind` and `ck_item_type_act_path` with the same checks, each widened by `import`, and changes nothing else: no column, table, grant, policy or row, and neither `ck_item_type_act_version` nor the two checks of the authentication level. An act `import` is reserved for the copy script of the cut-over of the previous line, which is to follow beside the rename under `migration/` of the repository, on the path `import`. The service writes the kind and the path of an act from its enumerations, and none of them names `import`. Its authentication level stays empty, since the checks of the level admit one on the path `console` alone. That its permission stays empty and that an act `import` on an item type names version 1 of its schema are conventions the copy keeps, not properties V8 holds: no check demands an empty permission, and `ck_item_type_act_version` demands only that an act `import` names a version, as `define` does, not which. Every row written before V8 satisfies the wider checks. The line stands in no deployed image yet.

### V9: The due date of an item

V9 adds the column `due_date` to `item` (above): a calendar day without time and without zone, nullable and without a default, written by the caller with `create` and `update` and derived by the service never. Every row written before V9 carries none, and the image before V9, which names the columns it writes, inserts and updates as before. A partial index `idx_item_due_date` on (`tenant_id`, `scope_id`, `due_date`) over the rows that carry a due date serves the listing by a range of due dates. V9 drops, renames and narrows nothing, and changes no key, grant or policy.

## Part 2: the attribute tables of the previous line (a proposal)

**This part is a proposal and binds nothing.** It describes how the move of
an existing stock could carry the declared attributes of the previous
migration line into the schema of Part 1. The move is a piece of work of its
own; whoever writes it decides its rules, and may depart from every line
below. The move has been written: the rules of its copy stand in
`migration/cutover-rules.md` of this repository, which decides this part;
the tables below stay as the proposal they were.

The previous line declared the attributes of a scope in two tables,
`attribute_definition` and `attribute_option`, as its V4 and V14 created them
(commit `7928de6cf7df59c33b970c89e103a127cdd2e9a5` of this repository), and
held the values of an item in the JSON column `item.attributes`. This line
declares control fields per schema version of an item type instead, and an
act writes their values.

### General rules

- Every item type of a scope gets a schema version 1, in force, holding every
  attribute the scope declares as a control field, each with
  `control_field.required` false. The move writes it, not a `define`; since
  V6, `type_schema_version.seed` marks a version a provisioning of a scope
  wrote rather than a `define`, and no call of the service writes the column.
  Whether the move counts as such a provisioning and sets `seed` on version 1
  is open for the move; this proposal does not decide it.
- The attribute document of every item becomes the first `item_act` of the
  item, attributed to the identity that runs the move, with its values in
  `field_value` or, for a field marked many, in `item_field_list` and
  `item_field_list_element`; the projections `item_field_value` and
  `item_field_member` are written with it.
- A value the rules below cannot carry is reported, never dropped silently.
- A source this part marks `open` has no rule yet; the move has to decide it
  before it runs.

### Source columns

Every column of the two tables. The destination is a column of Part 1, or
`dropped` (not carried, nothing reported), `not carried` (the copy keeps what
it needs outside the schema), or `open` (no rule yet, with the reason).

| Source | Destination | Rule |
|---|---|---|
| `attribute_definition.id` | not carried | The copy keeps its own map from the old id to the `control_field.id` it writes. |
| `attribute_definition.tenant_id` | `control_field.tenant_id` | Carried unchanged. |
| `attribute_definition.scope_id` | `control_field.scope_id` | Carried unchanged. |
| `attribute_definition.key` | `control_field.name` | Carried unchanged; a key outside the name grammar of `control_field.name` is reported and not carried. |
| `attribute_definition.name` | dropped | A control field has no display name. |
| `attribute_definition.description` | dropped | A control field has no description. |
| `attribute_definition.type` | `control_field.type`, `control_field.many` | By the table of source types below. |
| `attribute_definition.rank` | not carried | The order in which the fields of version 1 are written; no column. |
| `attribute_definition.sortable` | dropped | Whether a field can be sorted by follows from its type. |
| `attribute_definition.status` | `control_field.required` | A withdrawn definition is carried as an optional field when an item holds a value for it, and otherwise not carried; both cases are reported. |
| `attribute_definition.created_at` | dropped | Version 1 carries the time the move puts it in force (`type_schema_version.activated_at`). |
| `attribute_definition.updated_at` | dropped | As `created_at`. |
| `attribute_option.id` | not carried | The copy maps it to the `enumeration_value.id` it writes. |
| `attribute_option.tenant_id` | `enumeration.tenant_id`, `enumeration_value.tenant_id` | The tenant of the enumeration of its definition. |
| `attribute_option.scope_id` | `enumeration.scope_id`, `enumeration_value.scope_id` | The scope of the enumeration of its definition; an option whose scope differs from that of its definition is reported and not carried. |
| `attribute_option.definition_id` | `enumeration.id`, `enumeration_value.enumeration_id` | One enumeration per attribute of the type `choice` or `multi_choice` in version 1, named after its field; the option becomes a value of it. |
| `attribute_option.name` | `enumeration_value.value` | Carried unchanged; a name longer than 200 characters, or two names of one attribute that are equal after trimming, are reported and not carried. |
| `attribute_option.description` | dropped | An enumeration value has no description. |
| `attribute_option.rank` | `enumeration_value.ordinal` | Numbered from 1 in the order of rank, then name. |
| `attribute_option.status` | `enumeration_value.value` | A withdrawn option is carried as an ordinary value, and reported. |
| `attribute_option.created_at` | dropped | An enumeration value has no time of its own. |
| `attribute_option.updated_at` | dropped | As `created_at`. |
| `attribute_definition.pk` | open | Added by a later migration of the previous line (V18), not by V4 or V14, and named by no rule of this proposal: a surrogate key, presumably not carried like `id`. |
| `attribute_option.pk` | open | Added by a later migration of the previous line (V18), not by V4 or V14, and named by no rule of this proposal: a surrogate key, presumably not carried like `id`. |
| `attribute_option.definition_pk` | open | Added by a later migration of the previous line (V18), which removed `definition_id` in V20; it holds the definition by its surrogate key, and no rule of this proposal names it. |

### Source types

Every value the check of `attribute_definition.type` admits after V14.

| Source type | Destination | Rule |
|---|---|---|
| `text` | `control_field.type` | The type `text`. |
| `number` | `control_field.type` | The type `number`. |
| `date` | `control_field.type` | The type `date`. |
| `boolean` | `control_field.type` | The type `boolean`. |
| `choice` | `control_field.type`, `control_field.enumeration_id` | The type `choice`, with the enumeration of the attribute. |
| `multi_choice` | `control_field.type`, `control_field.many` | The type `choice`, marked many, with the enumeration of the attribute. |
| `text_list` | `control_field.type`, `control_field.many` | The type `text`, marked many; the order of the values is kept. |
| `item_reference` | `control_field.type`, `field_value.text_value` | The type `ref`; the value is `worklist://<scope>/item/<n>`. |
