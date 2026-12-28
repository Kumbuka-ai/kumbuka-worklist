/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import ai.kumbuka.worklist.store.StoreParity.Allowed;
import ai.kumbuka.worklist.store.StoreParity.Difference;
import ai.kumbuka.worklist.store.StoreParity.Outcome;
import ai.kumbuka.worklist.tenancy.MigrationHarness;
import ai.kumbuka.worklist.tenancy.TenantMigrationCallback;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static ai.kumbuka.worklist.store.StoreParity.ABSENT;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The store line of the worklist against the store line {@code db/store} of
 * the dispatch service at the commit its copy is pinned to
 * ({@link TemplateLinePinTest}): both lines are applied to an empty
 * PostgreSQL of the production major, and the tables of
 * {@link StoreParity#PAIRS} are compared on what the catalogue shows.
 *
 * <p>Every difference must be one of {@link #ALLOWED}, each entry naming its
 * table, its subject, the value on each side and its source with a sentence of
 * reason; an entry that no difference matches fails the test as well, so the
 * list cannot outlive what it admits. The values are written here, read from
 * the migrations of the two lines in the form the catalogue prints them
 * ({@link StoreCatalog}), through the helpers at the foot of this class; none
 * is taken from a catalogue at run time.
 *
 * <p>The red probes plant a different column type, a different collation and
 * a grant to PUBLIC on a copy of the worklist line in a database of its own,
 * and show that the comparison reports exactly that difference each.
 */
class StoreLineParityIT {

    private static final String MIGRATOR = "parity_migrator";
    private static final String MIGRATOR_PASSWORD = "test-only-parity-password";

    /** Where the copy of the dispatch line lies; no Flyway of the service reads it. */
    static final String DISPATCH_LINE = "classpath:store-parity/dispatch-store";

    private static final String OWNER_SCHEMA = "REA-0026 A2, item_type | selector: the owner of a schema";
    private static final String OWNER_VERSION =
        "REA-0026 A2, type_schema_version | definition_version: the owner of a schema";
    private static final String NO_TASKS = "REA-0026 A2, type_schema_version | definition_version: "
        + "no activities, contracts or outcome labels";
    private static final String ITEM_ACTS = "REA-0026 A2, item_act | act: acts of an item";
    private static final String REQUIRED = "REA-0026 A2, control_field: one more column required";
    private static final String VALUE_ITEM = "REA-0026 A2, item_field_value | instance_field_value: "
        + "item_id for instance_id";
    private static final String VALUE_LAST_ACT = "REA-0026 A2, item_field_value | instance_field_value: "
        + "act_id of the last act for accepted_by_act_id";
    private static final String VALUE_COPIES = "REA-0026 A2, item_field_value | instance_field_value: "
        + "the copies item_type_id and item_number";
    private static final String MEMBER_ITEM = "REA-0026 A2, item_field_member | instance_field_member: "
        + "item_id for instance_id";
    private static final String MEMBER_COPIES = "REA-0026 A2, item_field_member | instance_field_member: "
        + "the copies item_type_id and item_number";
    private static final String DRAFT_OWNER = "REA-0026 A2, draft workspace of fields | draft: "
        + "the owner of a draft";
    private static final String TAKE_UP_REFUSED = "REA-0029 D12 (2), V12 of the dispatch line: "
        + "the act that records a refused take-up of a task";
    private static final String STRICTER = "REA-0019 D13";
    private static final String SCHEMA_ACTS = "REA-0019 D12";
    private static final String IMPORT_ACTS = "V8 of the worklist line: the acts of the cut-over";

    private static final String ROW_CREATION = "The worklist keeps the time of creation on the row.";
    private static final String ACT_ORDER =
        "The order of the acts of an item is their id under the lock of the item row.";
    private static final String ACT_CALL = "Every act of the worklist comes from a call with a "
        + "subject and a path, which is stricter than the template.";

    private static final boolean NOT_NULL = true;
    private static final boolean NULLABLE = false;

    /**
     * The admitted differences, subject and values in the names of the
     * dispatch side, the worklist value first. Each entry is one column, key,
     * index or grant with its two values; none admits a table.
     */
    static final List<Allowed> ALLOWED = List.of(
        // item_type | selector
        new Allowed("item_type", "column next_number",
            ABSENT,
            column("bigint", NOT_NULL, "1"),
            OWNER_SCHEMA,
            "A selector numbers the instances of its bracket; an item type numbers nothing, "
                + "since an item takes its number from the number space of its view."),
        new Allowed("item_type", "constraint ck_selector_next_number",
            ABSENT,
            check("(next_number >= 1)"),
            OWNER_SCHEMA,
            "The check of the counter an item type does not keep."),
        new Allowed("item_type", "grant column next_number",
            ABSENT,
            "UPDATE",
            OWNER_SCHEMA,
            "The update of the counter an item type does not keep."),
        new Allowed("item_type", "grant column created_at",
            "UPDATE",
            ABSENT,
            OWNER_SCHEMA
                + "; the row lock recorded in V3 of the line",
            "The grant lets define and activate lock the row of their type, as the dispatch "
                + "service locks its selector under the grant on next_number."),
        new Allowed("item_type", "column created_at",
            column("timestamp with time zone", NOT_NULL),
            ABSENT,
            STRICTER,
            "The worklist keeps the time of creation on the row, and the column carries the "
                + "grant for the row lock."),
        new Allowed("item_type", "constraint ck_selector_name",
            check("((length(btrim(name)) > 0) AND (char_length(name) <= 200))"),
            ABSENT,
            STRICTER,
            "The worklist declares an item type by a call of its own and so holds the name "
                + "itself."),

        // type_schema_version | definition_version
        new Allowed("type_schema_version", "column item_type_id",
            column("bigint", NOT_NULL),
            ABSENT,
            OWNER_VERSION,
            "A version belongs to an item type, not to a selector."),
        new Allowed("type_schema_version", "column selector_id",
            ABSENT,
            column("bigint", NOT_NULL),
            OWNER_VERSION,
            "A version belongs to an item type, not to a selector."),
        new Allowed("type_schema_version", "constraint fk_definition_version_selector",
            foreignKey("tenant_id, scope_id, item_type_id", "selector", "tenant_id, scope_id, id"),
            foreignKey("tenant_id, scope_id, selector_id", "selector", "tenant_id, scope_id, id"),
            OWNER_VERSION,
            "The key names the item type over item_type_id."),
        new Allowed("type_schema_version", "constraint uq_definition_version_selector_id",
            unique("tenant_id, scope_id, item_type_id, id"),
            unique("tenant_id, scope_id, selector_id, id"),
            OWNER_VERSION, "The unique tuple carries item_type_id for selector_id."),
        new Allowed("type_schema_version", "constraint uq_definition_version_selector_version",
            unique("tenant_id, scope_id, item_type_id, version"),
            unique("tenant_id, scope_id, selector_id, version"),
            OWNER_VERSION, "Versions are numbered per item type."),
        new Allowed("type_schema_version", "index uq_definition_version_active",
            uniqueIndex(
                "definition_version",
                "tenant_id, scope_id, item_type_id",
                "state = 'active'::text"),
            uniqueIndex(
                "definition_version",
                "tenant_id, scope_id, selector_id",
                "state = 'active'::text"),
            OWNER_VERSION,
            "One version in force per item type."),
        new Allowed("type_schema_version", "column outcome_required",
            ABSENT,
            column("boolean", NOT_NULL),
            NO_TASKS,
            "Whether a delivery names an outcome label; a schema version declares none."),
        new Allowed("type_schema_version", "column verdict_required",
            ABSENT,
            column("boolean", NOT_NULL),
            NO_TASKS,
            "Whether a delivery of a task is judged; an item type has no tasks and no result "
                + "contract."),
        new Allowed("type_schema_version", "column created_at",
            column("timestamp with time zone", NOT_NULL),
            ABSENT,
            STRICTER, ROW_CREATION),

        // item_type_act | definition_act
        new Allowed("item_type_act", "column item_type_id",
            column("bigint", NOT_NULL),
            ABSENT,
            SCHEMA_ACTS,
            "An act on a schema stands on the item type, which owns the schema and is declared "
                + "by an act of its own."),
        new Allowed("item_type_act", "column definition_version_id",
            column("bigint", NULLABLE),
            column("bigint", NOT_NULL),
            SCHEMA_ACTS,
            "A declaration names no version, so the column may be empty."),
        new Allowed("item_type_act", "constraint ck_definition_act_kind",
            check("(kind = ANY (ARRAY['declare'::text, 'define'::text, 'activate'::text, "
                + "'import'::text]))"),
            check("(kind = ANY (ARRAY['define'::text, 'activate'::text]))"),
            SCHEMA_ACTS,
            "The kinds carry declare beside define and activate, since the dispatch service "
                + "declares a selector through the platform and not by an act of its own; and "
                + "since V8 import, the act by which the copy of the cut-over carries an item "
                + "type of the previous line."),
        new Allowed("item_type_act", "constraint ck_definition_act_path",
            check("(path = ANY (ARRAY['interface'::text, 'console'::text, 'import'::text]))"),
            check("(path = ANY (ARRAY['interface'::text, 'console'::text]))"),
            IMPORT_ACTS,
            "The path import is the path of the acts the copy of the cut-over writes; no call "
                + "comes by it."),
        new Allowed("item_type_act", "constraint ck_definition_act_version",
            check("((kind = 'declare'::text) = (definition_version_id IS NULL))"),
            ABSENT,
            SCHEMA_ACTS,
            "The empty version belongs to a declaration and to no other kind."),
        new Allowed("item_type_act", "constraint uq_definition_act_selector_sequence",
            unique("tenant_id, scope_id, item_type_id, sequence"),
            ABSENT,
            SCHEMA_ACTS,
            "The sequence counts the acts of an item type."),
        new Allowed("item_type_act", "constraint uq_definition_act_version_sequence",
            ABSENT,
            unique("tenant_id, scope_id, definition_version_id, sequence"),
            SCHEMA_ACTS,
            "The sequence counts the acts of an item type, not those of a version."),
        new Allowed("item_type_act", "constraint fk_definition_act_selector",
            foreignKey("tenant_id, scope_id, item_type_id", "selector", "tenant_id, scope_id, id"),
            ABSENT,
            SCHEMA_ACTS,
            "The key names the item type an act stands on."),
        new Allowed("item_type_act", "constraint fk_definition_act_definition_version",
            foreignKey(
                "tenant_id, scope_id, item_type_id, definition_version_id",
                "definition_version",
                "tenant_id, scope_id, item_type_id, id"),
            foreignKey(
                "tenant_id, scope_id, definition_version_id",
                "definition_version",
                "tenant_id, scope_id, id"),
            SCHEMA_ACTS, "The key carries the item type, so the version belongs to the type of "
                + "the act."),
        new Allowed("item_type_act", "constraint ck_definition_act_actor_subject",
            check("(length(btrim(actor_subject)) > 0)"),
            ABSENT,
            SCHEMA_ACTS,
            ACT_CALL),

        // item_act | act
        new Allowed("item_act", "column item_id",
            column("uuid", NOT_NULL),
            ABSENT,
            ITEM_ACTS,
            "An act belongs to an item, not to an instance."),
        new Allowed("item_act", "column instance_id",
            ABSENT,
            column("bigint", NOT_NULL),
            ITEM_ACTS,
            "An act belongs to an item, not to an instance."),
        new Allowed("item_act", "constraint fk_act_item",
            foreignKey("tenant_id, scope_id, item_id", "item", "tenant_id, scope_id, id"),
            ABSENT,
            ITEM_ACTS,
            "The key names the item an act belongs to."),
        new Allowed("item_act", "constraint fk_act_instance",
            ABSENT,
            foreignKey("tenant_id, scope_id, instance_id", "instance", "tenant_id, scope_id, id"),
            ITEM_ACTS,
            "The key names the item an act belongs to."),
        new Allowed("item_act", "constraint uq_act_item_id",
            unique("tenant_id, scope_id, item_id, id"),
            ABSENT,
            ITEM_ACTS,
            "The tuple by which a projection names an act of its own item."),
        new Allowed("item_act", "constraint uq_act_instance_id",
            ABSENT,
            unique("tenant_id, scope_id, instance_id, id"),
            ITEM_ACTS,
            "The tuple by which a projection names an act of its own item."),
        new Allowed("item_act", "column task_id",
            ABSENT,
            column("bigint", NULLABLE),
            ITEM_ACTS,
            "An item has no tasks for an act to name."),
        new Allowed("item_act", "constraint fk_act_task",
            ABSENT,
            foreignKey(
                "tenant_id, scope_id, instance_id, task_id",
                "task",
                "tenant_id, scope_id, instance_id, id"),
            ITEM_ACTS,
            "An item has no tasks for an act to name."),
        new Allowed("item_act", "constraint ck_act_object",
            ABSENT,
            check(
                "\nCASE\n    WHEN (kind = ANY (ARRAY['start'::text, "
                    + "'conclude'::text, 'refer'::text, 'unrefer'::text, "
                    + "'import'::text])) THEN (task_id IS NULL)\n    WHEN (kind = ANY "
                    + "(ARRAY['withdraw'::text, 'tag'::text, 'untag'::text])) THEN "
                    + "true\n    ELSE (task_id IS NOT NULL)\nEND"),
            ITEM_ACTS,
            "Whether an act names a task; an item has none."),
        new Allowed("item_act", "index idx_act_task_sequence",
            ABSENT,
            index("act", "tenant_id, scope_id, task_id, sequence"),
            ITEM_ACTS,
            "The acts of a task in order; an item has no tasks."),
        new Allowed("item_act", "constraint ck_act_kind",
            check(
                "(kind = ANY (ARRAY['submit'::text, 'intake'::text, "
                    + "'update'::text, 'retype'::text, 'import'::text]))"),
            check(
                "(kind = ANY (ARRAY['start'::text, 'send'::text, 'recall'::text, "
                    + "'claim'::text, 'renew'::text, 'release'::text, 'defer'::text, "
                    + "'ask'::text, 'answer'::text, 'hold'::text, 'resume'::text, "
                    + "'deliver'::text, 'rework'::text, 'accept'::text, 'reject'::text, "
                    + "'fail'::text, 'withdraw'::text, 'conclude'::text, "
                    + "'annotate'::text, 'tag'::text, 'untag'::text, 'refer'::text, "
                    + "'unrefer'::text, 'relate'::text, 'unrelate'::text, "
                    + "'import'::text, 'appendix_attach'::text, 'take_up_refused'::text]))"),
            ITEM_ACTS,
            "An act of an item is submit, intake, update or retype, and since V8 import, the "
                + "act by which the copy of the cut-over carries an item of the previous line; "
                + "take_up_refused, the kind V12 of the dispatch line adds, records a refused "
                + "take-up of a task, and the worklist has no take-up to refuse."),
        new Allowed("item_act", "column refusal_reason",
            ABSENT,
            textColumn(NULLABLE),
            TAKE_UP_REFUSED,
            "The reason of a refused take-up; the worklist has no take-up to refuse."),
        new Allowed("item_act", "constraint ck_act_refusal_reason",
            ABSENT,
            check(
                "((refusal_reason IS NULL) OR ((char_length(refusal_reason) >= 1) AND "
                    + "(char_length(refusal_reason) <= 500)))"),
            TAKE_UP_REFUSED,
            "The bound of the reason of a refused take-up, which no act of an item carries."),
        new Allowed("item_act", "constraint ck_act_refusal_reason_kind",
            ABSENT,
            check("((kind = 'take_up_refused'::text) = (refusal_reason IS NOT NULL))"),
            TAKE_UP_REFUSED,
            "The reason belongs to the act take_up_refused, which no act of an item is."),
        new Allowed("item_act", "column to_state",
            ABSENT,
            textColumn(NOT_NULL),
            ITEM_ACTS,
            "An act of an item writes control fields and moves no state; a transition of an "
                + "item is no act of this table."),
        new Allowed("item_act", "constraint ck_act_to_state",
            ABSENT,
            check(
                "(to_state = ANY (ARRAY['running'::text, 'closed'::text, "
                    + "'draft'::text, 'recalled'::text, 'open'::text, 'active'::text, "
                    + "'on_hold'::text, 'delivered'::text]))"),
            ITEM_ACTS,
            "The states an act of an item does not move."),
        new Allowed("item_act", "column hold_reason",
            ABSENT,
            textColumn(NULLABLE),
            ITEM_ACTS,
            "The payload of a hold, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_hold_reason",
            ABSENT,
            check(
                "((hold_reason IS NULL) OR (hold_reason = ANY "
                    + "(ARRAY['dependency'::text, 'external'::text])))"),
            ITEM_ACTS,
            "The payload of a hold, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_hold_kind",
            ABSENT,
            check("((kind = 'hold'::text) = (hold_reason IS NOT NULL))"),
            ITEM_ACTS,
            "The payload of a hold, which no act of an item is."),
        new Allowed("item_act", "column not_before",
            ABSENT,
            column("timestamp with time zone", NULLABLE),
            ITEM_ACTS,
            "The payload of a deferral, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_not_before_kind",
            ABSENT,
            check("((not_before IS NULL) OR (kind = 'defer'::text))"),
            ITEM_ACTS,
            "The payload of a deferral, which no act of an item is."),
        new Allowed("item_act", "column human_required",
            ABSENT,
            column("boolean", NULLABLE),
            ITEM_ACTS,
            "The payload of a question, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_human_required_kind",
            ABSENT,
            check("((kind = 'ask'::text) = (human_required IS NOT NULL))"),
            ITEM_ACTS,
            "The payload of a question, which no act of an item is."),
        new Allowed("item_act", "column answer_outcome",
            ABSENT,
            textColumn(NULLABLE),
            ITEM_ACTS,
            "The payload of an answer, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_answer_outcome",
            ABSENT,
            check(
                "((answer_outcome IS NULL) OR (answer_outcome = ANY "
                    + "(ARRAY['answered'::text, 'declined'::text])))"),
            ITEM_ACTS,
            "The payload of an answer, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_answer_outcome_kind",
            ABSENT,
            check("((kind = 'answer'::text) = (answer_outcome IS NOT NULL))"),
            ITEM_ACTS,
            "The payload of an answer, which no act of an item is."),
        new Allowed("item_act", "column refers_to_act_id",
            ABSENT,
            column("bigint", NULLABLE),
            ITEM_ACTS,
            "The act another act answers or supplements; no act of an item refers to another."),
        new Allowed("item_act", "constraint ck_act_refers_other",
            ABSENT,
            check("((refers_to_act_id IS NULL) OR (refers_to_act_id <> id))"),
            ITEM_ACTS,
            "The act another act answers or supplements; no act of an item refers to another."),
        new Allowed("item_act", "constraint fk_act_act_refers",
            ABSENT,
            foreignKey(
                "tenant_id, scope_id, instance_id, refers_to_act_id",
                "act",
                "tenant_id, scope_id, instance_id, id"),
            ITEM_ACTS,
            "The act another act answers or supplements; no act of an item refers to another."),
        new Allowed("item_act", "column sequence",
            ABSENT,
            column("integer", NOT_NULL),
            STRICTER, ACT_ORDER),
        new Allowed("item_act", "constraint ck_act_sequence",
            ABSENT,
            check("(sequence >= 1)"),
            STRICTER, ACT_ORDER),
        new Allowed("item_act", "constraint uq_act_instance_sequence",
            ABSENT,
            unique("tenant_id, scope_id, instance_id, sequence"),
            STRICTER, ACT_ORDER),
        new Allowed("item_act", "column path",
            textColumn(NOT_NULL),
            textColumn(NULLABLE),
            STRICTER, ACT_CALL),
        new Allowed("item_act", "constraint ck_act_path",
            check("(path = ANY (ARRAY['interface'::text, 'console'::text, 'import'::text]))"),
            check("(path = ANY (ARRAY['interface'::text, 'console'::text]))"),
            IMPORT_ACTS,
            "The path import is the path of the acts the copy of the cut-over writes; no call "
                + "comes by it."),
        new Allowed("item_act", "constraint ck_act_actor_subject",
            check("(length(btrim(actor_subject)) > 0)"),
            ABSENT,
            STRICTER, ACT_CALL),

        // control_field
        new Allowed("control_field", "column required",
            column("boolean", NOT_NULL, "false"),
            ABSENT,
            REQUIRED,
            "The worklist declares a required field in the schema of its type, the dispatch "
                + "service in its contracts."),

        // item_field_value | instance_field_value
        new Allowed("item_field_value", "column item_id",
            column("uuid", NOT_NULL),
            ABSENT,
            VALUE_ITEM,
            "The projection belongs to an item."),
        new Allowed("item_field_value", "column instance_id",
            ABSENT,
            column("bigint", NOT_NULL),
            VALUE_ITEM,
            "The projection belongs to an item."),
        new Allowed("item_field_value", "constraint fk_instance_field_value_item",
            foreignKey("tenant_id, scope_id, item_id", "item", "tenant_id, scope_id, id"),
            ABSENT,
            VALUE_ITEM,
            "The key names the item of the projection."),
        new Allowed("item_field_value", "constraint fk_instance_field_value_instance",
            ABSENT,
            foreignKey("tenant_id, scope_id, instance_id", "instance", "tenant_id, scope_id, id"),
            VALUE_ITEM,
            "The key names the item of the projection."),
        new Allowed("item_field_value", "constraint uq_instance_field_value_item_control_field",
            unique("tenant_id, scope_id, item_id, control_field_id"),
            ABSENT,
            VALUE_ITEM, "One row per item and field."),
        new Allowed("item_field_value", "constraint uq_instance_field_value_instance_control_field",
            ABSENT,
            unique("tenant_id, scope_id, instance_id, control_field_id"),
            VALUE_ITEM, "One row per item and field."),
        new Allowed("item_field_value", "index idx_instance_field_value_number",
            index(
                "instance_field_value",
                "tenant_id, scope_id, control_field_id, number_value, item_id"),
            index(
                "instance_field_value",
                "tenant_id, scope_id, control_field_id, number_value, instance_id"),
            VALUE_ITEM,
            "The index ends on the item."),
        new Allowed("item_field_value", "index idx_instance_field_value_date",
            index(
                "instance_field_value",
                "tenant_id, scope_id, control_field_id, date_value, item_id"),
            index(
                "instance_field_value",
                "tenant_id, scope_id, control_field_id, date_value, instance_id"),
            VALUE_ITEM,
            "The index ends on the item."),
        new Allowed("item_field_value", "index idx_instance_field_value_choice",
            index(
                "instance_field_value",
                "tenant_id, scope_id, control_field_id, choice_value_id, item_id"),
            index(
                "instance_field_value",
                "tenant_id, scope_id, control_field_id, choice_value_id, instance_id"),
            VALUE_ITEM,
            "The index ends on the item."),
        new Allowed("item_field_value", "column act_id",
            column("bigint", NULLABLE),
            ABSENT,
            VALUE_LAST_ACT,
            "The act that wrote the value in force; an item has no acceptance."),
        new Allowed("item_field_value", "column accepted_by_act_id",
            ABSENT,
            column("bigint", NULLABLE),
            VALUE_LAST_ACT,
            "The act that wrote the value in force; an item has no acceptance."),
        new Allowed("item_field_value", "grant column act_id",
            "UPDATE",
            ABSENT,
            VALUE_LAST_ACT,
            "A later act moves the last act."),
        new Allowed("item_field_value", "grant column accepted_by_act_id",
            ABSENT,
            "UPDATE",
            VALUE_LAST_ACT,
            "A later act moves the last act."),
        new Allowed("item_field_value", "constraint fk_instance_field_value_act",
            foreignKey(
                "tenant_id, scope_id, item_id, act_id",
                "act",
                "tenant_id, scope_id, item_id, id"),
            ABSENT,
            VALUE_LAST_ACT,
            "The last act is an act on the same item."),
        new Allowed("item_field_value", "constraint fk_instance_field_value_act_accepted_by",
            ABSENT,
            foreignKey(
                "tenant_id, scope_id, instance_id, accepted_by_act_id",
                "act",
                "tenant_id, scope_id, instance_id, id"),
            VALUE_LAST_ACT, "The last act is an act on the same item."),
        new Allowed("item_field_value", "column item_type_id",
            column("bigint", NULLABLE),
            ABSENT,
            VALUE_COPIES,
            "The copy of the type of the item, for the listing keys."),
        new Allowed("item_field_value", "column selector_id",
            ABSENT,
            column("bigint", NULLABLE),
            VALUE_COPIES,
            "The copy of the type of the item, for the listing keys."),
        new Allowed("item_field_value", "column item_number",
            column("bigint", NULLABLE),
            ABSENT,
            VALUE_COPIES,
            "The copy of the number of the item, for the listing keys."),
        new Allowed("item_field_value", "column instance_number",
            ABSENT,
            column("bigint", NULLABLE),
            VALUE_COPIES,
            "The copy of the number of the item, for the listing keys."),
        new Allowed("item_field_value", "index idx_instance_field_value_listing_number",
            index(
                "instance_field_value",
                "tenant_id, scope_id, item_type_id, field_name, number_value, item_number"),
            index(
                "instance_field_value",
                "tenant_id, scope_id, selector_id, field_name, number_value, instance_number"),
            VALUE_COPIES, "The listing key over the two copies."),
        new Allowed("item_field_value", "index idx_instance_field_value_listing_date",
            index(
                "instance_field_value",
                "tenant_id, scope_id, item_type_id, field_name, date_value, item_number"),
            index(
                "instance_field_value",
                "tenant_id, scope_id, selector_id, field_name, date_value, instance_number"),
            VALUE_COPIES, "The listing key over the two copies."),
        new Allowed("item_field_value", "index idx_instance_field_value_listing_choice",
            index(
                "instance_field_value",
                "tenant_id, scope_id, item_type_id, field_name, choice_ordinal, item_number"),
            index(
                "instance_field_value",
                "tenant_id, scope_id, selector_id, field_name, choice_ordinal, instance_number"),
            VALUE_COPIES, "The listing key over the two copies."),
        new Allowed("item_field_value", "index idx_instance_field_value_listing_boolean",
            index(
                "instance_field_value",
                "tenant_id, scope_id, item_type_id, field_name, boolean_value, item_number"),
            index(
                "instance_field_value",
                "tenant_id, scope_id, selector_id, field_name, boolean_value, instance_number"),
            VALUE_COPIES, "The listing key over the two copies."),

        // item_field_member | instance_field_member
        new Allowed("item_field_member", "column item_id",
            column("uuid", NOT_NULL),
            ABSENT,
            MEMBER_ITEM,
            "The projection belongs to an item."),
        new Allowed("item_field_member", "column instance_id",
            ABSENT,
            column("bigint", NOT_NULL),
            MEMBER_ITEM,
            "The projection belongs to an item."),
        new Allowed("item_field_member", "constraint fk_instance_field_member_item",
            foreignKey("tenant_id, scope_id, item_id", "item", "tenant_id, scope_id, id"),
            ABSENT,
            MEMBER_ITEM,
            "The key names the item of the projection."),
        new Allowed("item_field_member", "constraint fk_instance_field_member_instance",
            ABSENT,
            foreignKey("tenant_id, scope_id, instance_id", "instance", "tenant_id, scope_id, id"),
            MEMBER_ITEM, "The key names the item of the projection."),
        new Allowed("item_field_member", "constraint uq_instance_field_member_item_control_field_ordinal",
            unique("tenant_id, scope_id, item_id, control_field_id, ordinal"),
            ABSENT,
            MEMBER_ITEM,
            "One element per item, field and place."),
        new Allowed("item_field_member", "constraint uq_instance_field_member_instance_control_field_ordinal",
            ABSENT,
            unique("tenant_id, scope_id, instance_id, control_field_id, ordinal"),
            MEMBER_ITEM,
            "One element per item, field and place."),
        new Allowed("item_field_member", "column item_type_id",
            column("bigint", NOT_NULL),
            ABSENT,
            MEMBER_COPIES,
            "The copy of the type of the item, for the listing keys."),
        new Allowed("item_field_member", "column selector_id",
            ABSENT,
            column("bigint", NOT_NULL),
            MEMBER_COPIES,
            "The copy of the type of the item, for the listing keys."),
        new Allowed("item_field_member", "column item_number",
            column("bigint", NOT_NULL),
            ABSENT,
            MEMBER_COPIES,
            "The copy of the number of the item, for the listing keys."),
        new Allowed("item_field_member", "column instance_number",
            ABSENT,
            column("bigint", NOT_NULL),
            MEMBER_COPIES,
            "The copy of the number of the item, for the listing keys."),
        new Allowed("item_field_member", "index idx_instance_field_member_boolean",
            index(
                "instance_field_member",
                "tenant_id, scope_id, item_type_id, field_name, boolean_value, item_number",
                "value_type = 'boolean'::text"),
            index(
                "instance_field_member",
                "tenant_id, scope_id, selector_id, field_name, boolean_value, instance_number",
                "value_type = 'boolean'::text"),
            MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_number",
            index(
                "instance_field_member",
                "tenant_id, scope_id, item_type_id, field_name, number_value, item_number",
                "value_type = 'number'::text"),
            index(
                "instance_field_member",
                "tenant_id, scope_id, selector_id, field_name, number_value, instance_number",
                "value_type = 'number'::text"),
            MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_date",
            index(
                "instance_field_member",
                "tenant_id, scope_id, item_type_id, field_name, date_value, item_number",
                "value_type = 'date'::text"),
            index(
                "instance_field_member",
                "tenant_id, scope_id, selector_id, field_name, date_value, instance_number",
                "value_type = 'date'::text"),
            MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_choice",
            index(
                "instance_field_member",
                "tenant_id, scope_id, item_type_id, field_name, choice_value_id, item_number",
                "value_type = 'choice'::text"),
            index(
                "instance_field_member",
                "tenant_id, scope_id, selector_id, field_name, choice_value_id, instance_number",
                "value_type = 'choice'::text"),
            MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_text",
            index(
                "instance_field_member",
                "tenant_id, scope_id, item_type_id, field_name, "
                    + "sha256((replace(text_value, '\\'::text, '\\\\'::text))::bytea), "
                    + "item_number",
                "value_type = 'text'::text"),
            index(
                "instance_field_member",
                "tenant_id, scope_id, selector_id, field_name, "
                    + "sha256((replace(text_value, '\\'::text, '\\\\'::text))::bytea), "
                    + "instance_number",
                "value_type = 'text'::text"),
            MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_ref",
            index(
                "instance_field_member",
                "tenant_id, scope_id, item_type_id, field_name, "
                    + "sha256((replace(text_value, '\\'::text, '\\\\'::text))::bytea), "
                    + "item_number",
                "value_type = 'ref'::text"),
            index(
                "instance_field_member",
                "tenant_id, scope_id, selector_id, field_name, "
                    + "sha256((replace(text_value, '\\'::text, '\\\\'::text))::bytea), "
                    + "instance_number",
                "value_type = 'ref'::text"),
            MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_secret_ref",
            index(
                "instance_field_member",
                "tenant_id, scope_id, item_type_id, field_name, "
                    + "sha256((replace(text_value, '\\'::text, '\\\\'::text))::bytea), "
                    + "item_number",
                "value_type = 'secret_ref'::text"),
            index(
                "instance_field_member",
                "tenant_id, scope_id, selector_id, field_name, "
                    + "sha256((replace(text_value, '\\'::text, '\\\\'::text))::bytea), "
                    + "instance_number",
                "value_type = 'secret_ref'::text"),
            MEMBER_COPIES, "The listing key over the two copies."),

        // item_draft_fields | draft_free_fields
        new Allowed("item_draft_fields", "column item_id",
            column("uuid", NOT_NULL),
            ABSENT,
            DRAFT_OWNER,
            "The values of a draft hang on the item in phase draft."),
        new Allowed("item_draft_fields", "column draft_id",
            ABSENT,
            column("bigint", NOT_NULL),
            DRAFT_OWNER,
            "The values of a draft hang on the item in phase draft."),
        new Allowed("item_draft_fields", "constraint fk_draft_free_fields_item",
            foreignKey("tenant_id, scope_id, item_id", "item", "tenant_id, scope_id, id"),
            ABSENT,
            DRAFT_OWNER,
            "The key names the item of the draft."),
        new Allowed("item_draft_fields", "constraint fk_draft_free_fields_draft",
            ABSENT,
            foreignKey("tenant_id, scope_id, draft_id", "draft", "tenant_id, scope_id, id"),
            DRAFT_OWNER,
            "The key names the item of the draft."),
        new Allowed("item_draft_fields", "constraint uq_draft_free_fields_item",
            unique("tenant_id, scope_id, item_id"),
            ABSENT,
            DRAFT_OWNER,
            "One workspace per draft."),
        new Allowed("item_draft_fields", "constraint uq_draft_free_fields_draft",
            ABSENT,
            unique("tenant_id, scope_id, draft_id"),
            DRAFT_OWNER,
            "One workspace per draft."));

    private static MigrationHarness postgres;

    @BeforeAll
    static void startDatabase() throws SQLException {
        postgres = MigrationHarness.start();
        asSuperuser(postgres.jdbcUrl(), "CREATE ROLE " + MIGRATOR + " LOGIN CREATEROLE "
            + "NOSUPERUSER NOBYPASSRLS PASSWORD '" + MIGRATOR_PASSWORD + "'");
    }

    @AfterAll
    static void stopDatabase() {
        if (postgres != null) {
            postgres.close();
        }
    }

    @Test
    void the_compared_tables_differ_only_in_the_admitted_points() throws SQLException {
        StoreCatalog worklist = worklistLine("parity_worklist");
        StoreCatalog dispatch = dispatchLine("parity_dispatch");

        Outcome outcome = StoreParity.compare(worklist, dispatch, ALLOWED);

        assertThat(outcome.unadmitted())
            .as("a difference between the compared tables that no entry of the list admits:\n%s",
                outcome.unadmitted().stream().map(Difference::toString)
                    .collect(Collectors.joining("\n")))
            .isEmpty();
        assertThat(outcome.unmatched())
            .as("an entry of the list that no difference matches any more")
            .isEmpty();
    }

    /**
     * The red probe: a copy of the worklist line in a database of its own,
     * with one column of a compared table retyped after the migration, is
     * reported with exactly that difference and no other beside those of the
     * line itself.
     */
    @Test
    void a_planted_column_type_is_reported_as_exactly_that_difference() throws SQLException {
        Planted planted = plant("type", "ALTER TABLE worklist.field_value "
            + "ALTER COLUMN number_value TYPE double precision");

        assertThat(planted.added())
            .as("the planted type is the one difference the planted line adds")
            .containsExactly(new Difference("field_value", "field_value", "column number_value",
                column("double precision", NULLABLE), column("numeric", NULLABLE)));
        assertThat(planted.unadmitted())
            .as("and no entry of the list admits it")
            .contains(planted.added().get(0));
    }

    /**
     * The red probe of the collation: a column of a compared table given
     * another collation after the migration is reported with exactly that
     * difference.
     */
    @Test
    void a_planted_collation_is_reported_as_exactly_that_difference() throws SQLException {
        Planted planted = plant("collation", "ALTER TABLE worklist.enumeration "
            + "ALTER COLUMN name TYPE text COLLATE \"C\"");

        assertThat(planted.added())
            .as("the planted collation is the one difference the planted line adds")
            .containsExactly(new Difference("enumeration", "enumeration", "column name",
                "type=text not_null=true default= identity= generated= collation=C",
                textColumn(NOT_NULL)));
        assertThat(planted.unadmitted())
            .as("and no entry of the list admits it")
            .contains(planted.added().get(0));
    }

    /**
     * The red probe of the grants to others than the runtime role: a grant to
     * PUBLIC on a compared table is reported with exactly that difference.
     */
    @Test
    void a_planted_grant_to_public_is_reported_as_exactly_that_difference() throws SQLException {
        Planted planted = plant("public", "GRANT SELECT ON worklist.field_value TO PUBLIC");

        assertThat(planted.added())
            .as("the planted grant is the one difference the planted line adds")
            .containsExactly(new Difference("field_value", "field_value", "grant table to public",
                "SELECT", ABSENT));
        assertThat(planted.unadmitted())
            .as("and no entry of the list admits it")
            .contains(planted.added().get(0));
    }

    /** What a planted statement adds to the differences, and what the list leaves unadmitted. */
    private record Planted(List<Difference> added, List<Difference> unadmitted) {
    }

    /**
     * Migrates the dispatch line, a clean copy of the worklist line and a
     * planted one, each in a database of its own, runs the statement on the
     * planted one, and returns the differences the planted line adds to the
     * clean one's.
     */
    private static Planted plant(String name, String statement) throws SQLException {
        StoreCatalog dispatch = dispatchLine("parity_dispatch_" + name);
        StoreCatalog clean = worklistLine("parity_worklist_clean_" + name);
        String planted = migrate("parity_worklist_planted_" + name, StoreParity.WORKLIST_SCHEMA,
            "classpath:db/migration", true);
        asSuperuser(planted, statement);
        StoreCatalog plantedCatalog = read(planted, StoreParity.WORKLIST_SCHEMA,
            StoreParity.WORKLIST_ROLE);

        List<Difference> added = new ArrayList<>(StoreParity.differences(plantedCatalog, dispatch));
        added.removeAll(StoreParity.differences(clean, dispatch));
        return new Planted(added, StoreParity.compare(plantedCatalog, dispatch, ALLOWED).unadmitted());
    }

    // ------------------------------------------------------------------
    // The values of the list, in the form the catalogue prints them.
    // ------------------------------------------------------------------

    private static final String CONSTRAINT_TAIL =
        " deferrable=false deferred=false validated=true";
    private static final String INDEX_TAIL = " valid=true ready=true";

    /** A column without default, identity, generation or collation. */
    static String column(String type, boolean required) {
        return column(type, required, "");
    }

    /** A column with a default, without identity, generation or collation. */
    static String column(String type, boolean required, String defaultExpression) {
        return "type=" + type + " not_null=" + required + " default=" + defaultExpression
            + " identity= generated= collation=";
    }

    /** A text column of the default collation, without default. */
    static String textColumn(boolean required) {
        return "type=text not_null=" + required + " default= identity= generated= "
            + "collation=default";
    }

    /** A check, its expression as {@code pg_get_constraintdef} prints it inside the outer parentheses. */
    static String check(String expression) {
        return "check: CHECK (" + expression + ")" + CONSTRAINT_TAIL;
    }

    /** A unique constraint over the columns in their order. */
    static String unique(String columns) {
        return "unique: UNIQUE (" + columns + ")" + CONSTRAINT_TAIL + INDEX_TAIL;
    }

    /** A foreign key without actions, simple match, to a table of the dispatch schema. */
    static String foreignKey(String columns, String table, String targetColumns) {
        return "foreign key: FOREIGN KEY (" + columns + ") REFERENCES "
            + StoreParity.DISPATCH_SCHEMA + "." + table + "(" + targetColumns + ")"
            + " on_update=a on_delete=a match=s" + CONSTRAINT_TAIL;
    }

    /** A btree index backing no constraint, on a table of the dispatch schema. */
    static String index(String table, String columns) {
        return "CREATE INDEX ON " + StoreParity.DISPATCH_SCHEMA + "." + table
            + " USING btree (" + columns + ")" + INDEX_TAIL;
    }

    /** A partial unique btree index backing no constraint, on a table of the dispatch schema. */
    static String uniqueIndex(String table, String columns, String predicate) {
        return index(table, columns, predicate).replace("CREATE INDEX", "CREATE UNIQUE INDEX");
    }

    /** A partial btree index backing no constraint, on a table of the dispatch schema. */
    static String index(String table, String columns, String predicate) {
        return "CREATE INDEX ON " + StoreParity.DISPATCH_SCHEMA + "." + table
            + " USING btree (" + columns + ") WHERE (" + predicate + ")" + INDEX_TAIL;
    }

    // ------------------------------------------------------------------
    // The two lines.
    // ------------------------------------------------------------------

    private static StoreCatalog worklistLine(String database) throws SQLException {
        String url = migrate(database, StoreParity.WORKLIST_SCHEMA, "classpath:db/migration", true);
        return read(url, StoreParity.WORKLIST_SCHEMA, StoreParity.WORKLIST_ROLE);
    }

    private static StoreCatalog dispatchLine(String database) throws SQLException {
        String url = migrate(database, StoreParity.DISPATCH_SCHEMA, DISPATCH_LINE, false);
        return read(url, StoreParity.DISPATCH_SCHEMA, StoreParity.DISPATCH_ROLE);
    }

    /**
     * A database of its own, migrated by Flyway to the end of one line as the
     * migrator without SUPERUSER and BYPASSRLS. The worklist line runs under
     * the tenant binding its service sets before each migration; the dispatch
     * line writes no row and needs none.
     */
    private static String migrate(String database, String schema, String location,
                                  boolean tenantBinding) throws SQLException {
        asSuperuser(postgres.jdbcUrl(), "DROP DATABASE IF EXISTS " + database,
            "CREATE DATABASE " + database,
            "GRANT CREATE ON DATABASE " + database + " TO " + MIGRATOR);
        String url = postgres.jdbcUrl().replace("/kumbuka?", "/" + database + "?");
        var configuration = Flyway.configure()
            .dataSource(url, MIGRATOR, MIGRATOR_PASSWORD)
            .schemas(schema)
            .defaultSchema(schema)
            .createSchemas(true)
            .locations(location);
        if (tenantBinding) {
            configuration.callbacks(new TenantMigrationCallback());
        }
        configuration.load().migrate();
        return url;
    }

    private static StoreCatalog read(String url, String schema, String role) throws SQLException {
        try (Connection c = DriverManager.getConnection(url, postgres.username(),
                postgres.password())) {
            return StoreCatalog.read(c, schema, role);
        }
    }

    private static void asSuperuser(String url, String... statements) throws SQLException {
        try (Connection c = DriverManager.getConnection(url, postgres.username(),
                postgres.password());
             Statement s = c.createStatement()) {
            for (String statement : statements) {
                s.execute(statement);
            }
        }
    }
}
