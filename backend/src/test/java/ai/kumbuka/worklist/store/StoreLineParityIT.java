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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The store line of the worklist against the store line {@code db/store} of
 * the dispatch service at the commit its copy is pinned to
 * ({@link TemplateLinePinTest}): both lines are applied to an empty
 * PostgreSQL of the production major, and the tables of
 * {@link StoreParity#PAIRS} are compared on what the catalogue shows.
 *
 * <p>Every difference must be one of {@link #ALLOWED}, each entry naming its
 * table, its subject and its source with a sentence of reason; an entry that
 * no difference matches fails the test as well, so the list cannot outlive
 * what it admits.
 *
 * <p>The red probe plants a different column type on a copy of the worklist
 * line in a database of its own, and shows that the comparison reports
 * exactly that difference.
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
    private static final String STRICTER = "REA-0019 D13";
    private static final String SCHEMA_ACTS = "REA-0019 D12";

    private static final String ROW_CREATION = "The worklist keeps the time of creation on the row.";
    private static final String ACT_ORDER =
        "The order of the acts of an item is their id under the lock of the item row.";
    private static final String ACT_CALL = "Every act of the worklist comes from a call with a "
        + "subject and a path, which is stricter than the template.";

    /**
     * The admitted differences, subject in the names of the dispatch side.
     * Each entry is one column, key, index or grant; none admits a table.
     */
    static final List<Allowed> ALLOWED = List.of(
        // item_type | selector
        new Allowed("item_type", "column next_number", OWNER_SCHEMA,
            "A selector numbers the instances of its bracket; an item type numbers nothing, "
                + "since an item takes its number from the number space of its view."),
        new Allowed("item_type", "constraint ck_selector_next_number", OWNER_SCHEMA,
            "The check of the counter an item type does not keep."),
        new Allowed("item_type", "grant column next_number", OWNER_SCHEMA,
            "The update of the counter an item type does not keep."),
        new Allowed("item_type", "grant column created_at", OWNER_SCHEMA
                + "; the row lock recorded in V3 of the line",
            "The grant lets define and activate lock the row of their type, as the dispatch "
                + "service locks its selector under the grant on next_number."),
        new Allowed("item_type", "column created_at", STRICTER,
            "The worklist keeps the time of creation on the row, and the column carries the "
                + "grant for the row lock."),
        new Allowed("item_type", "constraint ck_selector_name", STRICTER,
            "The worklist declares an item type by a call of its own and so holds the name "
                + "itself."),

        // type_schema_version | definition_version
        new Allowed("type_schema_version", "column item_type_id", OWNER_VERSION,
            "A version belongs to an item type, not to a selector."),
        new Allowed("type_schema_version", "column selector_id", OWNER_VERSION,
            "A version belongs to an item type, not to a selector."),
        new Allowed("type_schema_version", "constraint fk_definition_version_selector", OWNER_VERSION,
            "The key names the item type over item_type_id."),
        new Allowed("type_schema_version", "constraint uq_definition_version_selector_id",
            OWNER_VERSION, "The unique tuple carries item_type_id for selector_id."),
        new Allowed("type_schema_version", "constraint uq_definition_version_selector_version",
            OWNER_VERSION, "Versions are numbered per item type."),
        new Allowed("type_schema_version", "index uq_definition_version_active", OWNER_VERSION,
            "One version in force per item type."),
        new Allowed("type_schema_version", "column outcome_required", NO_TASKS,
            "Whether a delivery names an outcome label; a schema version declares none."),
        new Allowed("type_schema_version", "column verdict_required", NO_TASKS,
            "Whether a delivery of a task is judged; an item type has no tasks and no result "
                + "contract."),
        new Allowed("type_schema_version", "column created_at", STRICTER, ROW_CREATION),

        // item_type_act | definition_act
        new Allowed("item_type_act", "column item_type_id", SCHEMA_ACTS,
            "An act on a schema stands on the item type, which owns the schema and is declared "
                + "by an act of its own."),
        new Allowed("item_type_act", "column definition_version_id", SCHEMA_ACTS,
            "A declaration names no version, so the column may be empty."),
        new Allowed("item_type_act", "constraint ck_definition_act_kind", SCHEMA_ACTS,
            "The kinds carry declare beside define and activate, since the dispatch service "
                + "declares a selector through the platform and not by an act of its own."),
        new Allowed("item_type_act", "constraint ck_definition_act_version", SCHEMA_ACTS,
            "The empty version belongs to a declaration and to no other kind."),
        new Allowed("item_type_act", "constraint uq_definition_act_selector_sequence", SCHEMA_ACTS,
            "The sequence counts the acts of an item type."),
        new Allowed("item_type_act", "constraint uq_definition_act_version_sequence", SCHEMA_ACTS,
            "The sequence counts the acts of an item type, not those of a version."),
        new Allowed("item_type_act", "constraint fk_definition_act_selector", SCHEMA_ACTS,
            "The key names the item type an act stands on."),
        new Allowed("item_type_act", "constraint fk_definition_act_definition_version",
            SCHEMA_ACTS, "The key carries the item type, so the version belongs to the type of "
                + "the act."),
        new Allowed("item_type_act", "constraint ck_definition_act_actor_subject", SCHEMA_ACTS,
            ACT_CALL),

        // item_act | act
        new Allowed("item_act", "column item_id", ITEM_ACTS,
            "An act belongs to an item, not to an instance."),
        new Allowed("item_act", "column instance_id", ITEM_ACTS,
            "An act belongs to an item, not to an instance."),
        new Allowed("item_act", "constraint fk_act_item", ITEM_ACTS,
            "The key names the item an act belongs to."),
        new Allowed("item_act", "constraint fk_act_instance", ITEM_ACTS,
            "The key names the item an act belongs to."),
        new Allowed("item_act", "constraint uq_act_item_id", ITEM_ACTS,
            "The tuple by which a projection names an act of its own item."),
        new Allowed("item_act", "constraint uq_act_instance_id", ITEM_ACTS,
            "The tuple by which a projection names an act of its own item."),
        new Allowed("item_act", "column task_id", ITEM_ACTS,
            "An item has no tasks for an act to name."),
        new Allowed("item_act", "constraint fk_act_task", ITEM_ACTS,
            "An item has no tasks for an act to name."),
        new Allowed("item_act", "constraint ck_act_object", ITEM_ACTS,
            "Whether an act names a task; an item has none."),
        new Allowed("item_act", "index idx_act_task_sequence", ITEM_ACTS,
            "The acts of a task in order; an item has no tasks."),
        new Allowed("item_act", "constraint ck_act_kind", ITEM_ACTS,
            "An act of an item is submit, intake, update or retype."),
        new Allowed("item_act", "column to_state", ITEM_ACTS,
            "An act of an item writes control fields and moves no state; a transition of an "
                + "item is no act of this table."),
        new Allowed("item_act", "constraint ck_act_to_state", ITEM_ACTS,
            "The states an act of an item does not move."),
        new Allowed("item_act", "column hold_reason", ITEM_ACTS,
            "The payload of a hold, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_hold_reason", ITEM_ACTS,
            "The payload of a hold, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_hold_kind", ITEM_ACTS,
            "The payload of a hold, which no act of an item is."),
        new Allowed("item_act", "column not_before", ITEM_ACTS,
            "The payload of a deferral, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_not_before_kind", ITEM_ACTS,
            "The payload of a deferral, which no act of an item is."),
        new Allowed("item_act", "column human_required", ITEM_ACTS,
            "The payload of a question, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_human_required_kind", ITEM_ACTS,
            "The payload of a question, which no act of an item is."),
        new Allowed("item_act", "column answer_outcome", ITEM_ACTS,
            "The payload of an answer, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_answer_outcome", ITEM_ACTS,
            "The payload of an answer, which no act of an item is."),
        new Allowed("item_act", "constraint ck_act_answer_outcome_kind", ITEM_ACTS,
            "The payload of an answer, which no act of an item is."),
        new Allowed("item_act", "column refers_to_act_id", ITEM_ACTS,
            "The act another act answers or supplements; no act of an item refers to another."),
        new Allowed("item_act", "constraint ck_act_refers_other", ITEM_ACTS,
            "The act another act answers or supplements; no act of an item refers to another."),
        new Allowed("item_act", "constraint fk_act_act_refers", ITEM_ACTS,
            "The act another act answers or supplements; no act of an item refers to another."),
        new Allowed("item_act", "column sequence", STRICTER, ACT_ORDER),
        new Allowed("item_act", "constraint ck_act_sequence", STRICTER, ACT_ORDER),
        new Allowed("item_act", "constraint uq_act_instance_sequence", STRICTER, ACT_ORDER),
        new Allowed("item_act", "column path", STRICTER, ACT_CALL),
        new Allowed("item_act", "constraint ck_act_actor_subject", STRICTER, ACT_CALL),

        // control_field
        new Allowed("control_field", "column required", REQUIRED,
            "The worklist declares a required field in the schema of its type, the dispatch "
                + "service in its contracts."),

        // item_field_value | instance_field_value
        new Allowed("item_field_value", "column item_id", VALUE_ITEM,
            "The projection belongs to an item."),
        new Allowed("item_field_value", "column instance_id", VALUE_ITEM,
            "The projection belongs to an item."),
        new Allowed("item_field_value", "constraint fk_instance_field_value_item", VALUE_ITEM,
            "The key names the item of the projection."),
        new Allowed("item_field_value", "constraint fk_instance_field_value_instance", VALUE_ITEM,
            "The key names the item of the projection."),
        new Allowed("item_field_value", "constraint uq_instance_field_value_item_control_field",
            VALUE_ITEM, "One row per item and field."),
        new Allowed("item_field_value", "constraint uq_instance_field_value_instance_control_field",
            VALUE_ITEM, "One row per item and field."),
        new Allowed("item_field_value", "index idx_instance_field_value_number", VALUE_ITEM,
            "The index ends on the item."),
        new Allowed("item_field_value", "index idx_instance_field_value_date", VALUE_ITEM,
            "The index ends on the item."),
        new Allowed("item_field_value", "index idx_instance_field_value_choice", VALUE_ITEM,
            "The index ends on the item."),
        new Allowed("item_field_value", "column act_id", VALUE_LAST_ACT,
            "The act that wrote the value in force; an item has no acceptance."),
        new Allowed("item_field_value", "column accepted_by_act_id", VALUE_LAST_ACT,
            "The act that wrote the value in force; an item has no acceptance."),
        new Allowed("item_field_value", "grant column act_id", VALUE_LAST_ACT,
            "A later act moves the last act."),
        new Allowed("item_field_value", "grant column accepted_by_act_id", VALUE_LAST_ACT,
            "A later act moves the last act."),
        new Allowed("item_field_value", "constraint fk_instance_field_value_act", VALUE_LAST_ACT,
            "The last act is an act on the same item."),
        new Allowed("item_field_value", "constraint fk_instance_field_value_act_accepted_by",
            VALUE_LAST_ACT, "The last act is an act on the same item."),
        new Allowed("item_field_value", "column item_type_id", VALUE_COPIES,
            "The copy of the type of the item, for the listing keys."),
        new Allowed("item_field_value", "column selector_id", VALUE_COPIES,
            "The copy of the type of the item, for the listing keys."),
        new Allowed("item_field_value", "column item_number", VALUE_COPIES,
            "The copy of the number of the item, for the listing keys."),
        new Allowed("item_field_value", "column instance_number", VALUE_COPIES,
            "The copy of the number of the item, for the listing keys."),
        new Allowed("item_field_value", "index idx_instance_field_value_listing_number",
            VALUE_COPIES, "The listing key over the two copies."),
        new Allowed("item_field_value", "index idx_instance_field_value_listing_date",
            VALUE_COPIES, "The listing key over the two copies."),
        new Allowed("item_field_value", "index idx_instance_field_value_listing_choice",
            VALUE_COPIES, "The listing key over the two copies."),
        new Allowed("item_field_value", "index idx_instance_field_value_listing_boolean",
            VALUE_COPIES, "The listing key over the two copies."),

        // item_field_member | instance_field_member
        new Allowed("item_field_member", "column item_id", MEMBER_ITEM,
            "The projection belongs to an item."),
        new Allowed("item_field_member", "column instance_id", MEMBER_ITEM,
            "The projection belongs to an item."),
        new Allowed("item_field_member", "constraint fk_instance_field_member_item", MEMBER_ITEM,
            "The key names the item of the projection."),
        new Allowed("item_field_member", "constraint fk_instance_field_member_instance",
            MEMBER_ITEM, "The key names the item of the projection."),
        new Allowed("item_field_member",
            "constraint uq_instance_field_member_item_control_field_ordinal", MEMBER_ITEM,
            "One element per item, field and place."),
        new Allowed("item_field_member",
            "constraint uq_instance_field_member_instance_control_field_ordinal", MEMBER_ITEM,
            "One element per item, field and place."),
        new Allowed("item_field_member", "column item_type_id", MEMBER_COPIES,
            "The copy of the type of the item, for the listing keys."),
        new Allowed("item_field_member", "column selector_id", MEMBER_COPIES,
            "The copy of the type of the item, for the listing keys."),
        new Allowed("item_field_member", "column item_number", MEMBER_COPIES,
            "The copy of the number of the item, for the listing keys."),
        new Allowed("item_field_member", "column instance_number", MEMBER_COPIES,
            "The copy of the number of the item, for the listing keys."),
        new Allowed("item_field_member", "index idx_instance_field_member_boolean", MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_number", MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_date", MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_choice", MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_text", MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_ref", MEMBER_COPIES,
            "The listing key over the two copies."),
        new Allowed("item_field_member", "index idx_instance_field_member_secret_ref",
            MEMBER_COPIES, "The listing key over the two copies."),

        // item_draft_fields | draft_free_fields
        new Allowed("item_draft_fields", "column item_id", DRAFT_OWNER,
            "The values of a draft hang on the item in phase draft."),
        new Allowed("item_draft_fields", "column draft_id", DRAFT_OWNER,
            "The values of a draft hang on the item in phase draft."),
        new Allowed("item_draft_fields", "constraint fk_draft_free_fields_item", DRAFT_OWNER,
            "The key names the item of the draft."),
        new Allowed("item_draft_fields", "constraint fk_draft_free_fields_draft", DRAFT_OWNER,
            "The key names the item of the draft."),
        new Allowed("item_draft_fields", "constraint uq_draft_free_fields_item", DRAFT_OWNER,
            "One workspace per draft."),
        new Allowed("item_draft_fields", "constraint uq_draft_free_fields_draft", DRAFT_OWNER,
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
        StoreCatalog dispatch = dispatchLine("parity_dispatch_probe");
        StoreCatalog clean = worklistLine("parity_worklist_clean");
        String planted = migrate("parity_worklist_planted", "worklist", "classpath:db/migration",
            true);
        asSuperuser(planted, "ALTER TABLE worklist.field_value "
            + "ALTER COLUMN number_value TYPE double precision");
        StoreCatalog plantedCatalog = read(planted, StoreParity.WORKLIST_SCHEMA,
            StoreParity.WORKLIST_ROLE);

        List<Difference> added = new ArrayList<>(StoreParity.differences(plantedCatalog, dispatch));
        added.removeAll(StoreParity.differences(clean, dispatch));

        assertThat(added)
            .as("the planted type is the one difference the planted line adds")
            .containsExactly(new Difference("field_value", "field_value", "column number_value",
                "type=double precision not_null=false default= identity= generated=",
                "type=numeric not_null=false default= identity= generated="));
        assertThat(StoreParity.compare(plantedCatalog, dispatch, ALLOWED).unadmitted())
            .as("and no entry of the list admits it")
            .contains(added.get(0));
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
