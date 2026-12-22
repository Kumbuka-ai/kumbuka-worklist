/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.boundary;

import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The schema of this service holds exactly the relations its migration line
 * names, of every kind, and none it retired; and no column of it carries a
 * privilege of its own but the ones the line grants.
 *
 * <p>What the runtime role may do to each table, privilege by privilege, that
 * it owns nothing, that the history table is the migrator's and that it holds
 * nothing outside its schema but the platform's published views, is measured
 * by the conformance kit against the image and the probe fixture's
 * {@code database.grants} (isolation.ServiceRolePrivilegeProbe,
 * isolation.ServiceRoleConformanceProbe, isolation.MigratorAttributeProbe).
 * Which relations this schema is supposed to have is this service's fact, and
 * stays here.
 *
 * <p>The kit's catalogue leaves the column privileges of the runtime role to
 * the service. This service grants UPDATE of a few columns beside its table
 * privileges: of {@code item_type.created_at}, for the lock of {@code define}
 * and {@code activate} on the row of their type, which the service never
 * writes; of {@code state}, {@code activated_at} and {@code left_force_at} of
 * {@code type_schema_version}, which {@code activate} moves; of the projected
 * columns of {@code item_field_value}; and of the document of the draft
 * workspace {@code item_draft_fields}.
 * {@link #no_column_of_the_schema_carries_a_privilege_the_line_does_not_grant}
 * holds that these and no others carry a privilege of their own, against
 * PostgreSQL as the migrations left it.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class SchemaRelationInventoryIT {

    /**
     * The migrator's record of what the migrator did, which the schema holds
     * beside the domain tables.
     */
    private static final String HISTORY_TABLE = "flyway_schema_history";

    /**
     * Every base table this schema is supposed to have, by name.
     *
     * <p>The privileges of the runtime role on whatever the catalogue holds are
     * the kit's; this constant is the other direction: it is what makes a
     * table that was supposed to be added and was NOT a failure, and a table
     * nobody named one too.
     *
     * <p>Written out and not derived: an expectation read from the running
     * catalog is a check that the catalog agrees with itself.
     */
    private static final Set<String> EXPECTED_TABLES = Set.of(
        // The item, from V4__items.sql; DELETE for discard (probe
        // fixture, database.grants).
        "item",
        // The declared vocabularies, from V2__vocabulary_and_planning.sql. Two
        // tables for one kind of
        // object, because the platform properties differ: a status carries the
        // four predicates, a relation type carries whether it blocks.
        "item_status", "relation_type",
        // The item types and the versions of their schemas, from
        // V3__item_types_and_schema_versions.sql: the
        // control fields of a version, its enumerations and their values;
        // SELECT and INSERT, and the columns activate moves.
        "item_type", "type_schema_version", "control_field", "enumeration",
        "enumeration_value",
        // The acts of an item and the values they write, from
        // V5__acts_and_control_field_values.sql: SELECT and
        // INSERT alone; the projections of the values in force, the projected
        // columns updated and the members of a list deleted and written again;
        // the draft workspace, the one changeable place.
        "item_act", "field_value", "item_field_list", "item_field_list_element",
        "item_field_value", "item_field_member", "item_draft_fields",
        // The acts on the schemas of item types, from
        // V6__schema_acts_and_act_provenance.sql: SELECT and INSERT alone
        // (REA-0019 D12).
        "item_type_act",
        // Identity: the declared head of an address, and both high-water marks.
        "selector", "number_space",
        // The item's satellites: an ordered list of external pointers, and the
        // typed edge; DELETE for discard (probe fixture, database.grants).
        "item_reference", "item_relation",
        // The planning layer. Its tables are here and its verbs are not — a
        // planning layer added later would be a second replacement of the
        // migration that carries these, in a store that by then holds rows.
        "milestone", "iteration", "iteration_membership",
        // The fourth view, ratified 2026-09-08. Its table carries the same
        // SELECT/INSERT/UPDATE the schema hands out to every other one.
        "workstream",
        // What the scope decides. The lease's table `claim` is gone
        // (RETIRED_TABLES).
        "scope_setting", "view_preference",
        // The ledger of spent idempotency keys (C10.4), from
        // V2__vocabulary_and_planning.sql: the same
        // SELECT/INSERT/UPDATE, and no DELETE -- an expired key is written over.
        "idempotency_key",
        // The tags an item carries, from V4__items.sql: the one table with
        // DELETE, for
        // tag_detach (probe fixture, database.grants).
        "item_tag",
        // What a scope declares it uses, from V2__vocabulary_and_planning.sql:
        // the same SELECT/INSERT/UPDATE,
        // and no DELETE -- no verb takes a usage back.
        "scope_usage",
        // The acceptance criteria of an item, from V4__items.sql: a criterion
        // is withdrawn and keeps its number; DELETE only for the
        // criteria of a discarded draft (probe fixture, database.grants).
        "item_criterion",
        // The fulfilment ledger of an item, from V4__items.sql: SELECT and
        // INSERT and
        // nothing else (probe fixture, database.grants) -- append-only by grant.
        "item_fulfilment",
        // The addenda of an item, from V4__items.sql: SELECT and INSERT and
        // nothing
        // else (probe fixture, database.grants) -- append-only by grant.
        "item_addendum",
        // The migrator's own record: no privilege for the runtime role, and
        // nonetheless expected to BE there.
        HISTORY_TABLE);

    /**
     * Every sequence this schema is supposed to have, by name: the one each
     * identity column owns, named by PostgreSQL after its table and column.
     *
     * <p>{@code pk} of the declared vocabularies, the selectors and the
     * counters from {@code V2__vocabulary_and_planning.sql}, {@code id} of the ledger
     * from the same file; {@code pk} of the references, the criteria, the
     * fulfilment ledger and the addenda from {@code V4__items.sql}; {@code id} of
     * the tables of {@code V3__item_types_and_schema_versions.sql} and
     * {@code V5__acts_and_control_field_values.sql}, and of
     * {@code V6__schema_acts_and_act_provenance.sql}. The uuid identities
     * the tables once carried as {@code id} had no sequence and are gone.
     */
    private static final Set<String> EXPECTED_SEQUENCES = Set.of(
        "item_status_pk_seq", "relation_type_pk_seq", "selector_pk_seq",
        "number_space_pk_seq",
        "item_reference_pk_seq",
        "idempotency_key_id_seq",
        "item_criterion_pk_seq", "item_fulfilment_pk_seq", "item_addendum_pk_seq",
        "item_type_id_seq", "type_schema_version_id_seq", "control_field_id_seq",
        "enumeration_id_seq", "enumeration_value_id_seq", "item_act_id_seq",
        "field_value_id_seq", "item_field_list_id_seq", "item_field_list_element_id_seq",
        "item_field_value_id_seq", "item_field_member_id_seq", "item_draft_fields_id_seq",
        "item_type_act_id_seq");

    /**
     * The columns of this schema that carry a privilege of their own, each the
     * UPDATE of the runtime role. Every entry stands on a source outside this
     * repository's code, named beside it, and never on the migration it is
     * held against; a migration that differs from its source is the defect.
     * No other column carries one.
     */
    private static final Set<String> EXPECTED_COLUMN_PRIVILEGES = Set.of(
        // activate puts one version of a type in force and takes the one before
        // it out of force (REA-0026 D6, D13); the order that built the lock of a
        // type names these three columns as the only ones activate moves.
        "type_schema_version.state", "type_schema_version.activated_at",
        "type_schema_version.left_force_at",
        // The projection of the value in force is moved by every later act
        // (DEC-0056 C10) and is no value table: REA-0026 annex A2, "SELECT,
        // INSERT, UPDATE of the projected columns on item_field_value"; the
        // projected columns are those of instance_field_value in the dispatch
        // store, act_id for accepted_by_act_id (annex A2, REA-0026 D14).
        "item_field_value.field_value_id", "item_field_value.act_id",
        "item_field_value.boolean_value", "item_field_value.number_value",
        "item_field_value.date_value", "item_field_value.text_value",
        "item_field_value.choice_value_id", "item_field_value.choice_ordinal",
        // The draft workspace is the only changeable place of the store
        // (REA-0026 D11, annex A2, after draft_free_fields.document of the
        // dispatch store).
        "item_draft_fields.document",
        // define and activate of one type are serialized by a row lock on the
        // type, which PostgreSQL takes only for a role holding UPDATE of a
        // column of the table; the order that built the lock names
        // created_at, which the service never writes.
        "item_type.created_at");

    /**
     * Every relation this schema is supposed to have, by its kind in
     * {@code pg_class.relkind}: tables and sequences as above, and no
     * partitioned table, view, materialized view or foreign table -- no
     * migration creates one.
     */
    private static final Map<String, Set<String>> EXPECTED_RELATIONS = expectedRelations();

    private static Map<String, Set<String>> expectedRelations() {
        Map<String, Set<String>> expected = new LinkedHashMap<>();
        expected.put("table", EXPECTED_TABLES);
        expected.put("partitioned table", Set.of());
        expected.put("view", Set.of());
        expected.put("materialized view", Set.of());
        expected.put("sequence", EXPECTED_SEQUENCES);
        expected.put("foreign table", Set.of());
        return expected;
    }

    /**
     * Tables this schema once had and must not have again, each by name.
     *
     * <p>{@code claim}, the lease's table: the lease left the
     * surface in the release before, and its store left after it. A table of
     * that name coming back is a relation with grants nobody decided, and a
     * holder store nothing on the surface reads. The catalog-derived check of
     * {@link #the_schema_holds_exactly_the_relations_that_were_declared} would
     * see it as an extra table; this list says which absence is meant.
     */
    private static final Set<String> RETIRED_TABLES = Set.of("claim");

    private static String schema() {
        return ConfigProvider.getConfig().getValue("quarkus.flyway.default-schema", String.class);
    }

    /**
     * The schema holds exactly the relations it is supposed to hold, kind by
     * kind.
     *
     * <p>Both directions, and both are real. A MISSING relation means a
     * migration that was never written or never ran, and the service will
     * fail on its first use of it rather than here. An EXTRA relation means a
     * relation nobody named — which, under this arrangement, is also a
     * relation whose privileges nobody thought about. Every kind a migration
     * can create is read, not the base tables alone: a view or a sequence
     * nobody named carries grants as a table does.
     */
    @Test
    void the_schema_holds_exactly_the_relations_that_were_declared() throws SQLException {
        Map<String, List<String>> relations;
        try (Connection c = admin()) {
            relations = relationsIn(c, schema());
        }

        assertThat(relations.get("table"))
            .as("the probe must have read the schema's tables")
            .contains(HISTORY_TABLE);
        EXPECTED_RELATIONS.forEach((kind, expected) -> {
            List<String> found = relations.getOrDefault(kind, List.of());
            assertThat(found)
                .as("every declared %s of schema %s must exist. A missing one is a migration "
                    + "that was never written or never ran, and it surfaces at the first use "
                    + "rather than here", kind, schema())
                .containsAll(expected);
            assertThat(found)
                .as("and no %s beyond them. Under enumerated privileges an unnamed relation "
                    + "is a relation whose entitlement nobody decided, so an extra one is a "
                    + "finding rather than a detail", kind)
                .allSatisfy(name -> assertThat(expected).contains(name));
        });
    }

    /**
     * The inventory's own red state: a view and a sequence nobody named are
     * in the schema for the length of one assertion, and the check must name
     * each under its kind.
     */
    @Test
    void the_check_reports_a_view_and_a_sequence_nobody_named() throws SQLException {
        try (Connection c = admin()) {
            try {
                exec(c, "CREATE SEQUENCE " + schema() + ".planted_sequence");
                exec(c, "CREATE VIEW " + schema() + ".planted_view AS SELECT 1 AS planted");

                Map<String, List<String>> relations = relationsIn(c, schema());
                assertThat(relations.get("sequence"))
                    .as("RED STATE, observed: a sequence nobody named is reported")
                    .contains("planted_sequence");
                assertThat(EXPECTED_SEQUENCES)
                    .as("and the inventory is what turns it into a finding")
                    .doesNotContain("planted_sequence");
                assertThat(relations.get("view"))
                    .as("RED STATE, observed: and a view, which the base tables never showed")
                    .containsExactly("planted_view");
            } finally {
                exec(c, "DROP VIEW IF EXISTS " + schema() + ".planted_view");
                exec(c, "DROP SEQUENCE IF EXISTS " + schema() + ".planted_sequence");
            }
        }
    }

    /**
     * The columns of the schema that carry a privilege of their own are
     * exactly the ones the store line grants: {@code pg_attribute.attacl} is
     * NULL, or empty where a column grant was revoked again, for every other
     * column. What the runtime role may do is what the table privileges say,
     * which the kit measures, and these column grants beside them, which let
     * it move a column and no other; any further column privilege would widen
     * or narrow that without standing in a grant this line writes.
     */
    @Test
    void no_column_of_the_schema_carries_a_privilege_the_line_does_not_grant()
            throws SQLException {
        List<String> granted;
        try (Connection c = admin()) {
            granted = columnsWithPrivileges(c, schema());
        }

        assertThat(granted)
            .as("columns of schema %s carrying a privilege of their own: the ones the store "
                + "line grants, and no other", schema())
            .containsExactlyInAnyOrderElementsOf(EXPECTED_COLUMN_PRIVILEGES);
    }

    /** The column check's own red state: a column grant planted on a planted table. */
    @Test
    void the_check_reports_a_column_privilege() throws SQLException {
        String table = schema() + ".planted_column_grant";
        try (Connection c = admin()) {
            try {
                exec(c, "CREATE TABLE " + table + " (planted INT)");
                exec(c, "GRANT SELECT (planted) ON " + table + " TO "
                    + SubstrateDatabaseResource.SERVICE_ROLE);

                assertThat(columnsWithPrivileges(c, schema()))
                    .as("RED STATE, observed: a column grant is reported, by table and column")
                    .contains("planted_column_grant.planted");
                assertThat(EXPECTED_COLUMN_PRIVILEGES)
                    .as("and it is none the store line grants, so the check fails on it")
                    .doesNotContain("planted_column_grant.planted");
            } finally {
                exec(c, "DROP TABLE IF EXISTS " + table);
            }
        }
    }

    /**
     * A retired table is absent, and the runtime role holds nothing on it.
     *
     * <p>Read from the catalog twice: as a base table of the schema, and
     * through {@code to_regclass}, which answers NULL for a name no relation
     * of any kind carries -- so a view or a sequence left under the name is
     * reported too. Asked as the superuser, which sees every relation.
     */
    @Test
    void the_retired_lease_table_is_absent_and_holds_no_grant() throws SQLException {
        List<String> tables;
        List<String> present;
        try (Connection c = admin()) {
            tables = tablesIn(c, schema());
            present = retiredPresent(c);
        }

        assertThat(tables)
            .as("the probe must have read the schema's tables")
            .contains(HISTORY_TABLE);
        assertThat(tables)
            .as("a retired table of schema %s is back as a table, and with it a grant "
                + "to the runtime role nobody decided", schema())
            .doesNotContainAnyElementsOf(RETIRED_TABLES);
        assertThat(present)
            .as("a relation of any kind under a retired table's name is back")
            .isEmpty();
    }

    /**
     * The retired table's own red state: a relation under its name is back
     * for the length of one assertion, and the check must name it.
     *
     * <p>Planted as the superuser with one column, which is all
     * {@code to_regclass} needs to see it, and dropped again in the same case.
     */
    @Test
    void the_check_reports_a_retired_table_that_is_back() throws SQLException {
        String table = schema() + ".claim";
        try (Connection c = admin()) {
            try {
                exec(c, "CREATE TABLE " + table + " (planted INT)");

                assertThat(retiredPresent(c))
                    .as("RED STATE, observed: a table under the lease's retired name must be "
                        + "reported, by its name")
                    .containsExactly(table);
                assertThat(tablesIn(c, schema()))
                    .as("RED STATE, observed: and it is seen as a table of the schema")
                    .contains("claim");
            } finally {
                exec(c, "DROP TABLE IF EXISTS " + table);
            }

            assertThat(retiredPresent(c))
                .as("and gone again, so the red state was that table and nothing else")
                .isEmpty();
        }
    }

    /** The qualified names of the retired tables a relation carries again. */
    private static List<String> retiredPresent(Connection c) throws SQLException {
        List<String> present = new ArrayList<>();
        for (String retired : RETIRED_TABLES) {
            if (relationExists(c, schema() + "." + retired)) {
                present.add(schema() + "." + retired);
            }
        }
        return present;
    }

    /** Whether any relation carries the qualified name, from {@code to_regclass}. */
    private static boolean relationExists(Connection c, String qualified) throws SQLException {
        try (var st = c.prepareStatement("SELECT to_regclass(?) IS NOT NULL")) {
            st.setString(1, qualified);
            try (ResultSet rs = st.executeQuery()) {
                rs.next();
                return rs.getBoolean(1);
            }
        }
    }

    /** Every table in the schema, from the catalog rather than from a list. */
    private static List<String> tablesIn(Connection c, String schema) throws SQLException {
        return relationsIn(c, schema).getOrDefault("table", List.of());
    }

    /**
     * Every relation in the schema of the kinds a migration creates, by kind,
     * from {@code pg_class}: indexes, TOAST tables and composite types are not
     * relations a grant is decided for, and are left out.
     */
    private static Map<String, List<String>> relationsIn(Connection c, String schema)
            throws SQLException {
        Map<String, List<String>> out = new LinkedHashMap<>();
        try (var st = c.prepareStatement("""
                SELECT CASE c.relkind WHEN 'r' THEN 'table'
                                      WHEN 'p' THEN 'partitioned table'
                                      WHEN 'v' THEN 'view'
                                      WHEN 'm' THEN 'materialized view'
                                      WHEN 'S' THEN 'sequence'
                                      WHEN 'f' THEN 'foreign table' END,
                       c.relname
                FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = ? AND c.relkind IN ('r', 'p', 'v', 'm', 'S', 'f')
                ORDER BY 1, 2
                """)) {
            st.setString(1, schema);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    out.computeIfAbsent(rs.getString(1), kind -> new ArrayList<>())
                        .add(rs.getString(2));
                }
            }
        }
        return out;
    }

    /** Every column of the schema that carries a privilege of its own, as table.column. */
    private static List<String> columnsWithPrivileges(Connection c, String schema)
            throws SQLException {
        List<String> out = new ArrayList<>();
        try (var st = c.prepareStatement("""
                SELECT c.relname || '.' || a.attname
                FROM pg_attribute a
                JOIN pg_class c ON c.oid = a.attrelid
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = ? AND a.attnum > 0 AND NOT a.attisdropped
                  AND a.attacl IS NOT NULL AND cardinality(a.attacl) > 0
                ORDER BY 1
                """)) {
            st.setString(1, schema);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    private static void exec(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static Connection admin() throws SQLException {
        var config = ConfigProvider.getConfig();
        return DriverManager.getConnection(
            config.getValue("test.db.url", String.class),
            config.getValue("test.db.admin.username", String.class),
            config.getValue("test.db.admin.password", String.class));
    }
}
