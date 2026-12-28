<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# The rules of the copy

`cutover-copy.sql` carries the stock of the previous line (`V1__init.sql` to
`V35__cancelled_edges.sql`, in `worklist_legacy` after the rename) into the
store line (`V1__schema_and_roles.sql` to `V9__item_due_date.sql`, in
`worklist`). This file gives every column of the previous line its rule, and
every table and column of the store line the way the copy treats it. It is
the source of the two catalogue tests (`CutoverRulesIT` in the package
`tenancy`), which read the catalogue of each line and fail on a column of the
previous line without a rule here, on a table or column of the store line
without a treatment here, and on an entry here that the catalogue does not
hold. Each line of a table below that begins with a table name in backticks
is an entry; the tests read the first three cells.

The rules are the decisions D4 to D16 of the cut-over (REA-0031, section 7)
and, through D5, Part 2 of `docs/data-model/store-line.md`, which D5 takes
over with the decisions of D14. Part 2 stays as it was written, a proposal;
where it and this file differ, this file and the decisions hold.

## The previous line at V35

Read from the catalogue of `worklist_legacy` at V35, not from the migrations:
V18 to V20 changed tables after the migration that created them. A rule is
one of:

- `same` -- the store line carries the table under the same name and the
  column with it; copied column for column (D4);
- `mapped` -- a surrogate key, or a column that holds one; mapped to a new key
  of the store line, never carried (D4, D14);
- `not carried` -- with its reason (D9);
- a decision, `D5` to `D14`, by its number, with what it makes of the column.

| Table | Column | Rule | Reason |
|---|---|---|---|
| `attribute_definition` | `tenant_id` | D5 | the tenant of the item types, versions, control fields and enumerations the definition becomes |
| `attribute_definition` | `scope_id` | D5 | the scope whose item types carry the definition as a control field of version 1 |
| `attribute_definition` | `key` | D5 | control_field.name, and enumeration.name for a choice or multi_choice; a key outside the name grammar of control_field.name becomes no field and its values are reported (D5 with Part 2) |
| `attribute_definition` | `name` | D9 | dropped: attribute display names are not carried |
| `attribute_definition` | `description` | D9 | dropped: attribute descriptions are not carried |
| `attribute_definition` | `type` | D14 | control_field.type and control_field.many by the source types of D14 |
| `attribute_definition` | `rank` | D5 | the order in which the fields of version 1 are written (then the key); no column (D5 with Part 2) |
| `attribute_definition` | `sortable` | D9 | dropped: sortability is not carried |
| `attribute_definition` | `status` | D5 | a withdrawn definition becomes an optional field where an item of the scope holds a value for it, and no field otherwise; both are reported by the surrogate key |
| `attribute_definition` | `created_at` | D5 | dropped: version 1 carries the time of the copy (D5 with Part 2) |
| `attribute_definition` | `updated_at` | D5 | dropped, as created_at (D5 with Part 2) |
| `attribute_definition` | `pk` | mapped | surrogate key (D4, D14); the copy maps it to the control field and enumeration of each version 1 of the scope and names it in the report |
| `attribute_option` | `tenant_id` | D5 | the tenant of the enumeration of its definition |
| `attribute_option` | `scope_id` | D5 | the scope of the enumeration of its definition; an option of another scope than its definition is not carried and is reported (D5 with Part 2) |
| `attribute_option` | `name` | D14 | enumeration_value.value; a name over 200 characters, or two names of one definition equal after trimming, are not carried and reported (D5 with Part 2), and so is every value that names such an option (D14) |
| `attribute_option` | `description` | D9 | dropped: option descriptions are not carried |
| `attribute_option` | `rank` | D5 | enumeration_value.ordinal, numbered from 1 in the order of rank, then name (D5 with Part 2) |
| `attribute_option` | `status` | D5 | a withdrawn option is carried as an ordinary value and reported (D5 with Part 2) |
| `attribute_option` | `created_at` | D5 | dropped: an enumeration value has no time of its own (D5 with Part 2) |
| `attribute_option` | `updated_at` | D5 | dropped, as created_at (D5 with Part 2) |
| `attribute_option` | `pk` | mapped | surrogate key (D4, D14); the copy maps it to the enumeration value of each version 1 of the scope and names it in the report |
| `attribute_option` | `definition_pk` | D14 | the enumeration of the definition it names, found by its surrogate key |
| `flyway_schema_history` | `installed_rank` | D11 | read for the version the copy admits (exactly V35); never copied, the store line keeps its own history -- proposal, see "Open question" |
| `flyway_schema_history` | `version` | D11 | read for the version the copy admits (exactly V35); never copied, the store line keeps its own history -- proposal, see "Open question" |
| `flyway_schema_history` | `description` | D11 | read for the version the copy admits (exactly V35); never copied, the store line keeps its own history -- proposal, see "Open question" |
| `flyway_schema_history` | `type` | D11 | read for the version the copy admits (exactly V35); never copied, the store line keeps its own history -- proposal, see "Open question" |
| `flyway_schema_history` | `script` | D11 | read for the version the copy admits (exactly V35); never copied, the store line keeps its own history -- proposal, see "Open question" |
| `flyway_schema_history` | `checksum` | D11 | read for the version the copy admits (exactly V35); never copied, the store line keeps its own history -- proposal, see "Open question" |
| `flyway_schema_history` | `installed_by` | D11 | read for the version the copy admits (exactly V35); never copied, the store line keeps its own history -- proposal, see "Open question" |
| `flyway_schema_history` | `installed_on` | D11 | read for the version the copy admits (exactly V35); never copied, the store line keeps its own history -- proposal, see "Open question" |
| `flyway_schema_history` | `execution_time` | D11 | read for the version the copy admits (exactly V35); never copied, the store line keeps its own history -- proposal, see "Open question" |
| `flyway_schema_history` | `success` | D11 | read for the version the copy admits (exactly V35); never copied, the store line keeps its own history -- proposal, see "Open question" |
| `idempotency_key` | `id` | not carried | D9: the ledger starts empty; keys first seen less than 24 hours before the rename (cutover.renamed_at, D16) are counted in the report |
| `idempotency_key` | `tenant_id` | not carried | D9: the ledger starts empty; keys first seen less than 24 hours before the rename (cutover.renamed_at, D16) are counted in the report |
| `idempotency_key` | `scope_id` | not carried | D9: the ledger starts empty; keys first seen less than 24 hours before the rename (cutover.renamed_at, D16) are counted in the report |
| `idempotency_key` | `idempotency_key` | not carried | D9: the ledger starts empty; keys first seen less than 24 hours before the rename (cutover.renamed_at, D16) are counted in the report |
| `idempotency_key` | `call_name` | not carried | D9: the ledger starts empty; keys first seen less than 24 hours before the rename (cutover.renamed_at, D16) are counted in the report |
| `idempotency_key` | `argument_digest` | not carried | D9: the ledger starts empty; keys first seen less than 24 hours before the rename (cutover.renamed_at, D16) are counted in the report |
| `idempotency_key` | `produced_view` | not carried | D9: the ledger starts empty; keys first seen less than 24 hours before the rename (cutover.renamed_at, D16) are counted in the report |
| `idempotency_key` | `produced_number` | not carried | D9: the ledger starts empty; keys first seen less than 24 hours before the rename (cutover.renamed_at, D16) are counted in the report |
| `idempotency_key` | `first_seen_at` | not carried | D9: the ledger starts empty; keys first seen less than 24 hours before the rename (cutover.renamed_at, D16) are counted in the report |
| `item` | `id` | mapped | surrogate key (uuid); the copy draws a new one and writes the acts, values, lists, projections and the draft workspace of the item against it |
| `item` | `tenant_id` | same | copied column for column (D4) |
| `item` | `scope_id` | same | copied column for column (D4) |
| `item` | `title` | same | copied column for column (D4) |
| `item` | `created_at` | same | copied column for column (D4) |
| `item` | `changed_at` | same | copied column for column (D4) |
| `item` | `number` | same | copied column for column (D4) |
| `item` | `description` | same | copied column for column (D4) |
| `item` | `attributes` | D14 | the values go to the act import of the item (D6), or to item_draft_fields for a draft (D7), by the source types of D14, an empty list as the empty list, a reference item/<n> or <n> made whole by the name of its scope (D15); the value of the attribute type names the item type, unless it names an option the copy does not carry (D5, D12) |
| `item` | `conflict_token` | same | copied column for column (D4) |
| `item` | `status_pk` | mapped | holds the surrogate key of a status; written as the new key of that status |
| `item` | `milestone_number` | same | copied column for column (D4) |
| `item` | `workstream_number` | same | copied column for column (D4) |
| `item` | `creator` | same | copied column for column (D4) |
| `item` | `contributor` | same | copied column for column (D4) |
| `item` | `parent_number` | same | copied column for column (D4) |
| `item` | `priority` | same | copied column for column (D4) |
| `item` | `severity` | same | copied column for column (D4) |
| `item` | `close_date` | same | copied column for column (D4) |
| `item` | `phase` | same | copied column for column (D4) |
| `item_addendum` | `pk` | mapped | surrogate key; a new one from the identity of the store line |
| `item_addendum` | `tenant_id` | same | copied column for column (D4) |
| `item_addendum` | `scope_id` | same | copied column for column (D4) |
| `item_addendum` | `item_number` | same | copied column for column (D4) |
| `item_addendum` | `text` | same | copied column for column (D4) |
| `item_addendum` | `author` | same | copied column for column (D4) |
| `item_addendum` | `delegated_identity` | same | copied column for column (D4) |
| `item_addendum` | `written_at` | same | copied column for column (D4) |
| `item_criterion` | `pk` | mapped | surrogate key; a new one from the identity of the store line |
| `item_criterion` | `tenant_id` | same | copied column for column (D4) |
| `item_criterion` | `scope_id` | same | copied column for column (D4) |
| `item_criterion` | `item_number` | same | copied column for column (D4) |
| `item_criterion` | `number` | same | copied column for column (D4) |
| `item_criterion` | `text` | same | copied column for column (D4) |
| `item_criterion` | `status` | same | copied column for column (D4) |
| `item_criterion` | `created_at` | same | copied column for column (D4) |
| `item_criterion` | `updated_at` | same | copied column for column (D4) |
| `item_fulfilment` | `pk` | mapped | surrogate key; a new one from the identity of the store line |
| `item_fulfilment` | `tenant_id` | same | copied column for column (D4) |
| `item_fulfilment` | `scope_id` | same | copied column for column (D4) |
| `item_fulfilment` | `item_number` | same | copied column for column (D4) |
| `item_fulfilment` | `criterion_number` | same | copied column for column (D4) |
| `item_fulfilment` | `instance` | same | copied column for column (D4) |
| `item_fulfilment` | `status` | same | copied column for column (D4) |
| `item_fulfilment` | `evidence` | same | copied column for column (D4) |
| `item_fulfilment` | `actor` | same | copied column for column (D4) |
| `item_fulfilment` | `booked_at` | same | copied column for column (D4) |
| `item_reference` | `tenant_id` | same | copied column for column (D4) |
| `item_reference` | `scope_id` | same | copied column for column (D4) |
| `item_reference` | `ordinal` | same | copied column for column (D4) |
| `item_reference` | `label` | same | copied column for column (D4) |
| `item_reference` | `target` | same | copied column for column (D4) |
| `item_reference` | `status` | same | copied column for column (D4) |
| `item_reference` | `created_at` | same | copied column for column (D4) |
| `item_reference` | `updated_at` | same | copied column for column (D4) |
| `item_reference` | `pk` | mapped | surrogate key; a new one from the identity of the store line |
| `item_reference` | `item_number` | same | copied column for column (D4) |
| `item_reference` | `ended_at` | same | copied column for column (D4) |
| `item_reference` | `ended_by` | same | copied column for column (D4) |
| `item_reference` | `end_reason` | same | copied column for column (D4) |
| `item_relation` | `tenant_id` | same | copied column for column (D4) |
| `item_relation` | `scope_id` | same | copied column for column (D4) |
| `item_relation` | `metadata` | same | copied column for column (D4) |
| `item_relation` | `status` | same | copied column for column (D4) |
| `item_relation` | `created_at` | same | copied column for column (D4) |
| `item_relation` | `updated_at` | same | copied column for column (D4) |
| `item_relation` | `from_item_number` | same | copied column for column (D4) |
| `item_relation` | `to_item_number` | same | copied column for column (D4) |
| `item_relation` | `relation_type_pk` | mapped | holds the surrogate key of a relation type; written as the new key of that type |
| `item_relation` | `ended_at` | same | copied column for column (D4) |
| `item_relation` | `ended_by` | same | copied column for column (D4) |
| `item_relation` | `end_reason` | same | copied column for column (D4) |
| `item_status` | `tenant_id` | same | copied column for column (D4) |
| `item_status` | `scope_id` | same | copied column for column (D4) |
| `item_status` | `name` | same | copied column for column (D4) |
| `item_status` | `description` | same | copied column for column (D4) |
| `item_status` | `rank` | same | copied column for column (D4) |
| `item_status` | `actionable` | same | copied column for column (D4) |
| `item_status` | `in_progress` | same | copied column for column (D4) |
| `item_status` | `closed` | same | copied column for column (D4) |
| `item_status` | `successful` | same | copied column for column (D4) |
| `item_status` | `status` | same | copied column for column (D4) |
| `item_status` | `created_at` | same | copied column for column (D4) |
| `item_status` | `updated_at` | same | copied column for column (D4) |
| `item_status` | `pk` | mapped | surrogate key; the copy draws a new one and maps the old one to it for relation_type.target_status_pk and item.status_pk |
| `item_status` | `reviewed` | same | copied column for column (D4) |
| `item_status` | `approved` | same | copied column for column (D4) |
| `item_status` | `verified` | same | copied column for column (D4) |
| `item_status` | `phase` | same | generated in both lines from closed and in_progress; the store line computes it from the carried columns |
| `item_tag` | `tenant_id` | same | copied column for column (D4) |
| `item_tag` | `scope_id` | same | copied column for column (D4) |
| `item_tag` | `item_number` | same | copied column for column (D4) |
| `item_tag` | `tag_id` | same | copied column for column (D4) |
| `item_tag` | `attached_by` | same | copied column for column (D4) |
| `item_tag` | `attached_at` | same | copied column for column (D4) |
| `iteration` | `id` | mapped | surrogate key (uuid); a new one from the default of the store line; nothing refers to it |
| `iteration` | `tenant_id` | same | copied column for column (D4) |
| `iteration` | `scope_id` | same | copied column for column (D4) |
| `iteration` | `number` | same | copied column for column (D4) |
| `iteration` | `motto` | same | copied column for column (D4) |
| `iteration` | `description` | same | copied column for column (D4) |
| `iteration` | `rank` | same | copied column for column (D4) |
| `iteration` | `closed_at` | same | copied column for column (D4) |
| `iteration` | `created_at` | same | copied column for column (D4) |
| `iteration` | `updated_at` | same | copied column for column (D4) |
| `iteration` | `conflict_token` | same | copied column for column (D4) |
| `iteration` | `title` | same | copied column for column (D4) |
| `iteration_membership` | `tenant_id` | same | copied column for column (D4) |
| `iteration_membership` | `scope_id` | same | copied column for column (D4) |
| `iteration_membership` | `position` | same | copied column for column (D4) |
| `iteration_membership` | `status` | same | copied column for column (D4) |
| `iteration_membership` | `created_at` | same | copied column for column (D4) |
| `iteration_membership` | `updated_at` | same | copied column for column (D4) |
| `iteration_membership` | `iteration_number` | same | copied column for column (D4) |
| `iteration_membership` | `item_number` | same | copied column for column (D4) |
| `milestone` | `id` | mapped | surrogate key (uuid); a new one from the default of the store line; nothing refers to it |
| `milestone` | `tenant_id` | same | copied column for column (D4) |
| `milestone` | `scope_id` | same | copied column for column (D4) |
| `milestone` | `number` | same | copied column for column (D4) |
| `milestone` | `title` | same | copied column for column (D4) |
| `milestone` | `kind` | same | copied column for column (D4) |
| `milestone` | `status` | same | copied column for column (D4) |
| `milestone` | `vision` | same | copied column for column (D4) |
| `milestone` | `mission` | same | copied column for column (D4) |
| `milestone` | `rank` | same | copied column for column (D4) |
| `milestone` | `created_at` | same | copied column for column (D4) |
| `milestone` | `updated_at` | same | copied column for column (D4) |
| `milestone` | `conflict_token` | same | copied column for column (D4) |
| `number_space` | `tenant_id` | same | copied column for column (D4) |
| `number_space` | `scope_id` | same | copied column for column (D4) |
| `number_space` | `high_water_mark` | same | copied column for column (D4) |
| `number_space` | `created_at` | same | copied column for column (D4) |
| `number_space` | `updated_at` | same | copied column for column (D4) |
| `number_space` | `pk` | mapped | surrogate key; a new one from the identity of the store line |
| `number_space` | `selector_pk` | mapped | holds the surrogate key of a selector; written as the new key of that selector |
| `number_space` | `view` | same | copied column for column (D4) |
| `relation_type` | `tenant_id` | same | copied column for column (D4) |
| `relation_type` | `scope_id` | same | copied column for column (D4) |
| `relation_type` | `name` | same | copied column for column (D4) |
| `relation_type` | `description` | same | copied column for column (D4) |
| `relation_type` | `rank` | same | copied column for column (D4) |
| `relation_type` | `blocks` | same | copied column for column (D4) |
| `relation_type` | `status` | same | copied column for column (D4) |
| `relation_type` | `created_at` | same | copied column for column (D4) |
| `relation_type` | `updated_at` | same | copied column for column (D4) |
| `relation_type` | `pk` | mapped | surrogate key; the copy draws a new one and maps the old one to it for item_relation.relation_type_pk |
| `relation_type` | `target_status_pk` | mapped | holds the surrogate key of a status; written as the new key of that status |
| `scope_setting` | `tenant_id` | same | copied column for column (D4) |
| `scope_setting` | `scope_id` | same | copied column for column (D4) |
| `scope_setting` | `max_planned_iterations` | same | copied column for column (D4) |
| `scope_setting` | `warn_planned_iterations` | same | copied column for column (D4) |
| `scope_setting` | `max_memberships_per_iteration` | same | copied column for column (D4) |
| `scope_setting` | `warn_memberships_per_iteration` | same | copied column for column (D4) |
| `scope_setting` | `default_columns` | same | copied column for column (D4) |
| `scope_setting` | `created_at` | same | copied column for column (D4) |
| `scope_setting` | `updated_at` | same | copied column for column (D4) |
| `scope_setting` | `conflict_token` | same | copied column for column (D4) |
| `scope_setting` | `current_iteration_number` | same | copied column for column (D4) |
| `scope_usage` | `tenant_id` | same | copied column for column (D4) |
| `scope_usage` | `scope_id` | same | copied column for column (D4) |
| `scope_usage` | `name` | same | copied column for column (D4) |
| `scope_usage` | `created_at` | same | copied column for column (D4) |
| `selector` | `tenant_id` | same | copied column for column (D4) |
| `selector` | `scope_id` | same | copied column for column (D4) |
| `selector` | `token` | same | copied column for column (D4) |
| `selector` | `status` | same | copied column for column (D4) |
| `selector` | `created_at` | same | copied column for column (D4) |
| `selector` | `updated_at` | same | copied column for column (D4) |
| `selector` | `pk` | mapped | surrogate key; the copy draws a new one and maps the old one to it for number_space.selector_pk |
| `view_preference` | `tenant_id` | same | copied column for column (D4) |
| `view_preference` | `scope_id` | same | copied column for column (D4) |
| `view_preference` | `actor` | same | copied column for column (D4) |
| `view_preference` | `columns` | same | copied column for column (D4) |
| `view_preference` | `created_at` | same | copied column for column (D4) |
| `view_preference` | `updated_at` | same | copied column for column (D4) |
| `workstream` | `id` | mapped | surrogate key (uuid); a new one from the default of the store line; nothing refers to it |
| `workstream` | `tenant_id` | same | copied column for column (D4) |
| `workstream` | `scope_id` | same | copied column for column (D4) |
| `workstream` | `number` | same | copied column for column (D4) |
| `workstream` | `token` | same | copied column for column (D4) |
| `workstream` | `description` | same | copied column for column (D4) |
| `workstream` | `status` | same | copied column for column (D4) |
| `workstream` | `is_default` | same | copied column for column (D4) |
| `workstream` | `conflict_token` | same | copied column for column (D4) |
| `workstream` | `created_at` | same | copied column for column (D4) |
| `workstream` | `updated_at` | same | copied column for column (D4) |

## The store line at V9

Read from the catalogue of `worklist` at V9. A table is one of:

- `copied` -- the copy writes it, empties it for each tenant before it
  writes, and counts its rows in the report;
- `starts empty` -- the copy writes no row into it; it empties it for each
  tenant and counts it like every other table, and after the copy it is
  empty;
- `D11` -- read by the copy for the version it admits, written by Flyway
  alone.

Every column of a copied table is one of:

- `written` -- the copy writes it, from the source named;
- `new key` -- a new surrogate key, from the identity or the default of the
  store line;
- `default` -- the copy leaves it to its default, for the reason named;
- `generated` -- computed by the store line.

| Table | Column | Treatment | Reason |
|---|---|---|---|
| `control_field` | | copied | written, emptied per tenant and counted by the copy |
| `control_field` | `id` | new key | the identity of the store line |
| `control_field` | `tenant_id` | written | one per carried definition in each version 1 (D5, D14) |
| `control_field` | `scope_id` | written | one per carried definition in each version 1 (D5, D14) |
| `control_field` | `definition_version_id` | written | one per carried definition in each version 1 (D5, D14) |
| `control_field` | `name` | written | one per carried definition in each version 1 (D5, D14) |
| `control_field` | `type` | written | one per carried definition in each version 1 (D5, D14) |
| `control_field` | `enumeration_id` | written | one per carried definition in each version 1 (D5, D14) |
| `control_field` | `many` | written | one per carried definition in each version 1 (D5, D14) |
| `control_field` | `parent_field_id` | default | empty: no source type is a record |
| `control_field` | `required` | written | false: every field of version 1 is optional (D5) |
| `enumeration` | | copied | written, emptied per tenant and counted by the copy |
| `enumeration` | `id` | new key | the identity of the store line |
| `enumeration` | `tenant_id` | written | one per choice or multi_choice field of each version 1 (D5, D14) |
| `enumeration` | `scope_id` | written | one per choice or multi_choice field of each version 1 (D5, D14) |
| `enumeration` | `definition_version_id` | written | one per choice or multi_choice field of each version 1 (D5, D14) |
| `enumeration` | `name` | written | one per choice or multi_choice field of each version 1 (D5, D14) |
| `enumeration_value` | | copied | written, emptied per tenant and counted by the copy |
| `enumeration_value` | `id` | new key | the identity of the store line |
| `enumeration_value` | `tenant_id` | written | one per carried option (D5, D14) |
| `enumeration_value` | `scope_id` | written | one per carried option (D5, D14) |
| `enumeration_value` | `enumeration_id` | written | one per carried option (D5, D14) |
| `enumeration_value` | `value` | written | one per carried option (D5, D14) |
| `enumeration_value` | `ordinal` | written | one per carried option (D5, D14) |
| `field_value` | | copied | written, emptied per tenant and counted by the copy |
| `field_value` | `id` | new key | the identity of the store line |
| `field_value` | `tenant_id` | written | the carried value of a field not marked many (D14) |
| `field_value` | `scope_id` | written | the carried value of a field not marked many (D14) |
| `field_value` | `act_id` | written | the carried value of a field not marked many (D14) |
| `field_value` | `control_field_id` | written | the carried value of a field not marked many (D14) |
| `field_value` | `value_type` | written | the carried value of a field not marked many (D14) |
| `field_value` | `enumeration_id` | written | the carried value of a field not marked many (D14) |
| `field_value` | `boolean_value` | written | the carried value of a field not marked many (D14) |
| `field_value` | `number_value` | written | the carried value of a field not marked many (D14) |
| `field_value` | `date_value` | written | the carried value of a field not marked many (D14) |
| `field_value` | `text_value` | written | the carried value of a field not marked many (D14) |
| `field_value` | `choice_value_id` | written | the carried value of a field not marked many (D14) |
| `flyway_schema_history` | | D11 | Flyway's history of the store line, read for the version the copy admits (exactly V9); written by Flyway alone |
| `idempotency_key` | | starts empty | D9; emptied per tenant and counted like every table |
| `item` | | copied | written, emptied per tenant and counted by the copy |
| `item` | `id` | new key | drawn by gen_random_uuid(); the old key maps to it |
| `item` | `tenant_id` | written | the old column (D4) |
| `item` | `scope_id` | written | the old column (D4) |
| `item` | `number` | written | the old column (D4) |
| `item` | `title` | written | the old column (D4) |
| `item` | `description` | written | the old column (D4) |
| `item` | `phase` | written | the old column (D4) |
| `item` | `status_pk` | written | the new key of the row the old key pointed at (D4) |
| `item` | `milestone_number` | written | the old column (D4) |
| `item` | `workstream_number` | written | the old column (D4) |
| `item` | `item_type_id` | written | the item type of the item (D5, D12) |
| `item` | `type_schema_version_id` | written | version 1 of its type outside draft, empty for a draft (D5, D7, D8) |
| `item` | `creator` | written | the old column (D4) |
| `item` | `contributor` | written | the old column (D4) |
| `item` | `parent_number` | written | the old column (D4) |
| `item` | `priority` | written | the old column (D4) |
| `item` | `severity` | written | the old column (D4) |
| `item` | `close_date` | written | the old column (D4) |
| `item` | `conflict_token` | written | the old column (D4) |
| `item` | `created_at` | written | the old column (D4) |
| `item` | `changed_at` | written | the old column (D4) |
| `item` | `due_date` | default | empty: the previous line has no due date column; a declared attribute that holds a date is carried as a control field (D14) and does not fill it |
| `item_act` | | copied | written, emptied per tenant and counted by the copy |
| `item_act` | `id` | new key | the identity of the store line |
| `item_act` | `tenant_id` | written | one act import per item outside draft that held a value of a carried definition in the stock, refused or not (D6, D8) |
| `item_act` | `scope_id` | written | one act import per item outside draft that held a value of a carried definition in the stock, refused or not (D6, D8) |
| `item_act` | `item_id` | written | one act import per item outside draft that held a value of a carried definition in the stock, refused or not (D6, D8) |
| `item_act` | `kind` | written | import (D6) |
| `item_act` | `actor_subject` | written | the actor the run names (D6) |
| `item_act` | `path` | written | import (D6) |
| `item_act` | `at` | written | the time of the copy of the tenant |
| `item_act` | `actor_owner_subject` | default | empty (D6) |
| `item_act` | `permission` | default | empty (D6) |
| `item_act` | `authentication_level` | default | empty (D6) |
| `item_addendum` | | copied | written, emptied per tenant and counted by the copy |
| `item_addendum` | `pk` | new key | the identity of the store line |
| `item_addendum` | `tenant_id` | written | the old column (D4) |
| `item_addendum` | `scope_id` | written | the old column (D4) |
| `item_addendum` | `item_number` | written | the old column (D4) |
| `item_addendum` | `text` | written | the old column (D4) |
| `item_addendum` | `author` | written | the old column (D4) |
| `item_addendum` | `delegated_identity` | written | the old column (D4) |
| `item_addendum` | `written_at` | written | the old column (D4) |
| `item_criterion` | | copied | written, emptied per tenant and counted by the copy |
| `item_criterion` | `pk` | new key | the identity of the store line |
| `item_criterion` | `tenant_id` | written | the old column (D4) |
| `item_criterion` | `scope_id` | written | the old column (D4) |
| `item_criterion` | `item_number` | written | the old column (D4) |
| `item_criterion` | `number` | written | the old column (D4) |
| `item_criterion` | `text` | written | the old column (D4) |
| `item_criterion` | `status` | written | the old column (D4) |
| `item_criterion` | `created_at` | written | the old column (D4) |
| `item_criterion` | `updated_at` | written | the old column (D4) |
| `item_draft_fields` | | copied | written, emptied per tenant and counted by the copy |
| `item_draft_fields` | `id` | new key | the identity of the store line |
| `item_draft_fields` | `tenant_id` | written | the carried values of a draft, by field name, an empty list as [] (D7) |
| `item_draft_fields` | `scope_id` | written | the carried values of a draft, by field name, an empty list as [] (D7) |
| `item_draft_fields` | `item_id` | written | the carried values of a draft, by field name, an empty list as [] (D7) |
| `item_draft_fields` | `document` | written | the carried values of a draft, by field name, an empty list as [] (D7) |
| `item_field_list` | | copied | written, emptied per tenant and counted by the copy |
| `item_field_list` | `id` | new key | the identity of the store line |
| `item_field_list` | `tenant_id` | written | the list of a field marked many, the empty list included (D14) |
| `item_field_list` | `scope_id` | written | the list of a field marked many, the empty list included (D14) |
| `item_field_list` | `act_id` | written | the list of a field marked many, the empty list included (D14) |
| `item_field_list` | `control_field_id` | written | the list of a field marked many, the empty list included (D14) |
| `item_field_list` | `value_type` | written | the list of a field marked many, the empty list included (D14) |
| `item_field_list_element` | | copied | written, emptied per tenant and counted by the copy |
| `item_field_list_element` | `id` | new key | the identity of the store line |
| `item_field_list_element` | `tenant_id` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `scope_id` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `field_list_id` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `control_field_id` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `ordinal` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `parent_element_id` | default | empty: every element stands at the top of its list |
| `item_field_list_element` | `value_type` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `enumeration_id` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `boolean_value` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `number_value` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `date_value` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `text_value` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `choice_value_id` | written | the carried elements of a list (D14) |
| `item_field_list_element` | `node_kind` | default | value |
| `item_field_list_element` | `member_field_id` | default | empty: every element stands at the top of its list |
| `item_field_list_element` | `typed_field_id` | generated | from member_field_id and control_field_id |
| `item_field_member` | | copied | written, emptied per tenant and counted by the copy |
| `item_field_member` | `id` | new key | the identity of the store line |
| `item_field_member` | `tenant_id` | written | the projection of each element of a list |
| `item_field_member` | `scope_id` | written | the projection of each element of a list |
| `item_field_member` | `item_id` | written | the projection of each element of a list |
| `item_field_member` | `control_field_id` | written | the projection of each element of a list |
| `item_field_member` | `field_list_id` | written | the projection of each element of a list |
| `item_field_member` | `ordinal` | written | the projection of each element of a list |
| `item_field_member` | `value_type` | written | the projection of each element of a list |
| `item_field_member` | `boolean_value` | written | the projection of each element of a list |
| `item_field_member` | `number_value` | written | the projection of each element of a list |
| `item_field_member` | `date_value` | written | the projection of each element of a list |
| `item_field_member` | `text_value` | written | the projection of each element of a list |
| `item_field_member` | `choice_value_id` | written | the projection of each element of a list |
| `item_field_member` | `item_type_id` | written | the projection of each element of a list |
| `item_field_member` | `item_number` | written | the projection of each element of a list |
| `item_field_member` | `field_name` | written | the projection of each element of a list |
| `item_field_value` | | copied | written, emptied per tenant and counted by the copy |
| `item_field_value` | `id` | new key | the identity of the store line |
| `item_field_value` | `tenant_id` | written | the projection of each value in field_value |
| `item_field_value` | `scope_id` | written | the projection of each value in field_value |
| `item_field_value` | `item_id` | written | the projection of each value in field_value |
| `item_field_value` | `control_field_id` | written | the projection of each value in field_value |
| `item_field_value` | `field_value_id` | written | the projection of each value in field_value |
| `item_field_value` | `act_id` | written | the projection of each value in field_value |
| `item_field_value` | `boolean_value` | written | the projection of each value in field_value |
| `item_field_value` | `number_value` | written | the projection of each value in field_value |
| `item_field_value` | `date_value` | written | the projection of each value in field_value |
| `item_field_value` | `text_value` | written | the projection of each value in field_value |
| `item_field_value` | `choice_value_id` | written | the projection of each value in field_value |
| `item_field_value` | `item_type_id` | written | the projection of each value in field_value |
| `item_field_value` | `item_number` | written | the projection of each value in field_value |
| `item_field_value` | `field_name` | written | the projection of each value in field_value |
| `item_field_value` | `choice_ordinal` | written | the projection of each value in field_value |
| `item_fulfilment` | | copied | written, emptied per tenant and counted by the copy |
| `item_fulfilment` | `pk` | new key | the identity of the store line |
| `item_fulfilment` | `tenant_id` | written | the old column (D4) |
| `item_fulfilment` | `scope_id` | written | the old column (D4) |
| `item_fulfilment` | `item_number` | written | the old column (D4) |
| `item_fulfilment` | `criterion_number` | written | the old column (D4) |
| `item_fulfilment` | `instance` | written | the old column (D4) |
| `item_fulfilment` | `status` | written | the old column (D4) |
| `item_fulfilment` | `evidence` | written | the old column (D4) |
| `item_fulfilment` | `actor` | written | the old column (D4) |
| `item_fulfilment` | `booked_at` | written | the old column (D4) |
| `item_reference` | | copied | written, emptied per tenant and counted by the copy |
| `item_reference` | `pk` | new key | the identity of the store line |
| `item_reference` | `tenant_id` | written | the old column (D4) |
| `item_reference` | `scope_id` | written | the old column (D4) |
| `item_reference` | `item_number` | written | the old column (D4) |
| `item_reference` | `ordinal` | written | the old column (D4) |
| `item_reference` | `label` | written | the old column (D4) |
| `item_reference` | `target` | written | the old column (D4) |
| `item_reference` | `status` | written | the old column (D4) |
| `item_reference` | `ended_at` | written | the old column (D4) |
| `item_reference` | `ended_by` | written | the old column (D4) |
| `item_reference` | `end_reason` | written | the old column (D4) |
| `item_reference` | `created_at` | written | the old column (D4) |
| `item_reference` | `updated_at` | written | the old column (D4) |
| `item_relation` | | copied | written, emptied per tenant and counted by the copy |
| `item_relation` | `tenant_id` | written | the old column (D4) |
| `item_relation` | `scope_id` | written | the old column (D4) |
| `item_relation` | `from_item_number` | written | the old column (D4) |
| `item_relation` | `to_item_number` | written | the old column (D4) |
| `item_relation` | `relation_type_pk` | written | the new key of the row the old key pointed at (D4) |
| `item_relation` | `metadata` | written | the old column (D4) |
| `item_relation` | `status` | written | the old column (D4) |
| `item_relation` | `ended_at` | written | the old column (D4) |
| `item_relation` | `ended_by` | written | the old column (D4) |
| `item_relation` | `end_reason` | written | the old column (D4) |
| `item_relation` | `created_at` | written | the old column (D4) |
| `item_relation` | `updated_at` | written | the old column (D4) |
| `item_status` | | copied | written, emptied per tenant and counted by the copy |
| `item_status` | `pk` | new key | drawn from the identity; the old key maps to it |
| `item_status` | `tenant_id` | written | the old column (D4) |
| `item_status` | `scope_id` | written | the old column (D4) |
| `item_status` | `name` | written | the old column (D4) |
| `item_status` | `description` | written | the old column (D4) |
| `item_status` | `rank` | written | the old column (D4) |
| `item_status` | `actionable` | written | the old column (D4) |
| `item_status` | `in_progress` | written | the old column (D4) |
| `item_status` | `closed` | written | the old column (D4) |
| `item_status` | `successful` | written | the old column (D4) |
| `item_status` | `reviewed` | written | the old column (D4) |
| `item_status` | `approved` | written | the old column (D4) |
| `item_status` | `verified` | written | the old column (D4) |
| `item_status` | `phase` | generated | from closed and in_progress |
| `item_status` | `status` | written | the old column (D4) |
| `item_status` | `created_at` | written | the old column (D4) |
| `item_status` | `updated_at` | written | the old column (D4) |
| `item_tag` | | copied | written, emptied per tenant and counted by the copy |
| `item_tag` | `tenant_id` | written | the old column (D4) |
| `item_tag` | `scope_id` | written | the old column (D4) |
| `item_tag` | `item_number` | written | the old column (D4) |
| `item_tag` | `tag_id` | written | the old column (D4) |
| `item_tag` | `attached_by` | written | the old column (D4) |
| `item_tag` | `attached_at` | written | the old column (D4) |
| `item_type` | | copied | written, emptied per tenant and counted by the copy |
| `item_type` | `id` | new key | the identity of the store line |
| `item_type` | `tenant_id` | written | one per name its items give a scope, and item (D5, D12) |
| `item_type` | `scope_id` | written | one per name its items give a scope, and item (D5, D12) |
| `item_type` | `name` | written | one per name its items give a scope, and item (D5, D12) |
| `item_type` | `created_at` | written | the time of the copy of the tenant |
| `item_type_act` | | copied | written, emptied per tenant and counted by the copy |
| `item_type_act` | `id` | new key | the identity of the store line |
| `item_type_act` | `tenant_id` | written | one act import per item type (D6) |
| `item_type_act` | `scope_id` | written | one act import per item type (D6) |
| `item_type_act` | `item_type_id` | written | one act import per item type (D6) |
| `item_type_act` | `definition_version_id` | written | version 1 of the type |
| `item_type_act` | `sequence` | written | 1 |
| `item_type_act` | `kind` | written | import (D6) |
| `item_type_act` | `actor_subject` | written | the actor the run names (D6) |
| `item_type_act` | `actor_owner_subject` | default | empty (D6) |
| `item_type_act` | `permission` | default | empty (D6) |
| `item_type_act` | `path` | written | import (D6) |
| `item_type_act` | `authentication_level` | default | empty (D6) |
| `item_type_act` | `at` | written | the time of the copy of the tenant |
| `iteration` | | copied | written, emptied per tenant and counted by the copy |
| `iteration` | `id` | new key | the default gen_random_uuid() |
| `iteration` | `tenant_id` | written | the old column (D4) |
| `iteration` | `scope_id` | written | the old column (D4) |
| `iteration` | `number` | written | the old column (D4) |
| `iteration` | `title` | written | the old column (D4) |
| `iteration` | `motto` | written | the old column (D4) |
| `iteration` | `description` | written | the old column (D4) |
| `iteration` | `rank` | written | the old column (D4) |
| `iteration` | `closed_at` | written | the old column (D4) |
| `iteration` | `conflict_token` | written | the old column (D4) |
| `iteration` | `created_at` | written | the old column (D4) |
| `iteration` | `updated_at` | written | the old column (D4) |
| `iteration_membership` | | copied | written, emptied per tenant and counted by the copy |
| `iteration_membership` | `tenant_id` | written | the old column (D4) |
| `iteration_membership` | `scope_id` | written | the old column (D4) |
| `iteration_membership` | `iteration_number` | written | the old column (D4) |
| `iteration_membership` | `item_number` | written | the old column (D4) |
| `iteration_membership` | `position` | written | the old column (D4) |
| `iteration_membership` | `status` | written | the old column (D4) |
| `iteration_membership` | `created_at` | written | the old column (D4) |
| `iteration_membership` | `updated_at` | written | the old column (D4) |
| `milestone` | | copied | written, emptied per tenant and counted by the copy |
| `milestone` | `id` | new key | the default gen_random_uuid() |
| `milestone` | `tenant_id` | written | the old column (D4) |
| `milestone` | `scope_id` | written | the old column (D4) |
| `milestone` | `number` | written | the old column (D4) |
| `milestone` | `title` | written | the old column (D4) |
| `milestone` | `kind` | written | the old column (D4) |
| `milestone` | `status` | written | the old column (D4) |
| `milestone` | `vision` | written | the old column (D4) |
| `milestone` | `mission` | written | the old column (D4) |
| `milestone` | `rank` | written | the old column (D4) |
| `milestone` | `conflict_token` | written | the old column (D4) |
| `milestone` | `created_at` | written | the old column (D4) |
| `milestone` | `updated_at` | written | the old column (D4) |
| `number_space` | | copied | written, emptied per tenant and counted by the copy |
| `number_space` | `pk` | new key | the identity of the store line |
| `number_space` | `tenant_id` | written | the old column (D4) |
| `number_space` | `scope_id` | written | the old column (D4) |
| `number_space` | `selector_pk` | written | the new key of the row the old key pointed at (D4) |
| `number_space` | `view` | written | the old column (D4) |
| `number_space` | `high_water_mark` | written | the old column (D4) |
| `number_space` | `created_at` | written | the old column (D4) |
| `number_space` | `updated_at` | written | the old column (D4) |
| `relation_type` | | copied | written, emptied per tenant and counted by the copy |
| `relation_type` | `pk` | new key | drawn from the identity; the old key maps to it |
| `relation_type` | `tenant_id` | written | the old column (D4) |
| `relation_type` | `scope_id` | written | the old column (D4) |
| `relation_type` | `name` | written | the old column (D4) |
| `relation_type` | `description` | written | the old column (D4) |
| `relation_type` | `rank` | written | the old column (D4) |
| `relation_type` | `blocks` | written | the old column (D4) |
| `relation_type` | `target_status_pk` | written | the new key of the row the old key pointed at (D4) |
| `relation_type` | `status` | written | the old column (D4) |
| `relation_type` | `created_at` | written | the old column (D4) |
| `relation_type` | `updated_at` | written | the old column (D4) |
| `scope_setting` | | copied | written, emptied per tenant and counted by the copy |
| `scope_setting` | `tenant_id` | written | the old column (D4) |
| `scope_setting` | `scope_id` | written | the old column (D4) |
| `scope_setting` | `max_planned_iterations` | written | the old column (D4) |
| `scope_setting` | `warn_planned_iterations` | written | the old column (D4) |
| `scope_setting` | `max_memberships_per_iteration` | written | the old column (D4) |
| `scope_setting` | `warn_memberships_per_iteration` | written | the old column (D4) |
| `scope_setting` | `default_columns` | written | the old column (D4) |
| `scope_setting` | `current_iteration_number` | written | the old column (D4) |
| `scope_setting` | `conflict_token` | written | the old column (D4) |
| `scope_setting` | `created_at` | written | the old column (D4) |
| `scope_setting` | `updated_at` | written | the old column (D4) |
| `scope_usage` | | copied | written, emptied per tenant and counted by the copy |
| `scope_usage` | `tenant_id` | written | the old column (D4) |
| `scope_usage` | `scope_id` | written | the old column (D4) |
| `scope_usage` | `name` | written | the old column (D4) |
| `scope_usage` | `created_at` | written | the old column (D4) |
| `selector` | | copied | written, emptied per tenant and counted by the copy |
| `selector` | `pk` | new key | drawn from the identity; the old key maps to it |
| `selector` | `tenant_id` | written | the old column (D4) |
| `selector` | `scope_id` | written | the old column (D4) |
| `selector` | `token` | written | the old column (D4) |
| `selector` | `status` | written | the old column (D4) |
| `selector` | `created_at` | written | the old column (D4) |
| `selector` | `updated_at` | written | the old column (D4) |
| `type_schema_version` | | copied | written, emptied per tenant and counted by the copy |
| `type_schema_version` | `id` | new key | the identity of the store line |
| `type_schema_version` | `tenant_id` | written | version 1 of each item type (D5) |
| `type_schema_version` | `scope_id` | written | version 1 of each item type (D5) |
| `type_schema_version` | `item_type_id` | written | version 1 of each item type (D5) |
| `type_schema_version` | `version` | written | 1 |
| `type_schema_version` | `state` | written | active |
| `type_schema_version` | `activated_at` | written | the time of the copy of the tenant |
| `type_schema_version` | `left_force_at` | default | empty: version 1 is in force |
| `type_schema_version` | `created_at` | written | the time of the copy of the tenant |
| `type_schema_version` | `seed` | written | true (D5) |
| `view_preference` | | copied | written, emptied per tenant and counted by the copy |
| `view_preference` | `tenant_id` | written | the old column (D4) |
| `view_preference` | `scope_id` | written | the old column (D4) |
| `view_preference` | `actor` | written | the old column (D4) |
| `view_preference` | `columns` | written | the old column (D4) |
| `view_preference` | `created_at` | written | the old column (D4) |
| `view_preference` | `updated_at` | written | the old column (D4) |
| `workstream` | | copied | written, emptied per tenant and counted by the copy |
| `workstream` | `id` | new key | the default gen_random_uuid() |
| `workstream` | `tenant_id` | written | the old column (D4) |
| `workstream` | `scope_id` | written | the old column (D4) |
| `workstream` | `number` | written | the old column (D4) |
| `workstream` | `token` | written | the old column (D4) |
| `workstream` | `description` | written | the old column (D4) |
| `workstream` | `status` | written | the old column (D4) |
| `workstream` | `is_default` | written | the old column (D4) |
| `workstream` | `conflict_token` | written | the old column (D4) |
| `workstream` | `created_at` | written | the old column (D4) |
| `workstream` | `updated_at` | written | the old column (D4) |

## Readings confirmed

Three entries above rested on a reading of the decisions; each is now
decided, and the copy is built on it.

- `flyway_schema_history` of the previous line (every column) and of the
  store line: no decision names the table. D11 reads both histories for the
  versions the copy admits, and a copy of the history of one line into the
  other would contradict D11. The entries give the tables `D11`: read, never
  copied. Confirmed as built.
- `attribute_definition.rank`, `.created_at`, `.updated_at` and
  `attribute_option.rank`, `.status`, `.created_at`, `.updated_at`, and the
  refusal of an option of another scope or of two option names equal after
  trimming: D14 names none of them; Part 2 of the data model document gives
  each a rule, and D5 takes Part 2 over. The entries give them `D5` with the
  rule of Part 2. Confirmed as built.
- The value of an `item_reference`: D14 makes it a `ref` with the value
  `worklist://<scope>/item/<n>`, where `<scope>` is the name of the scope.
  The previous line kept the value as the caller gave it, and the scope
  directory that holds the names belongs to the platform, which neither the
  migrator nor the administrative role of the worklist database reads. D15
  decides: the names come in a file, written from the scope directory of the
  platform and named by `-v scopes`; a value `worklist://<name>/item/<n>` is
  carried as it stands, `item/<n>` and `<n>` become
  `worklist://<name of the scope of the item>/item/<n>` and are counted
  under `D15`, and every other value is not carried and reported
  (`ref not an address`). Whether the target exists the copy does not check.
