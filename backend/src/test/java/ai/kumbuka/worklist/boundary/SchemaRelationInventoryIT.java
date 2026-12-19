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
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The schema of this service holds exactly the relations its migration line
 * names, and none it retired.
 *
 * <p>What the runtime role may do to each table, privilege by privilege, that
 * it owns nothing, that the history table is the migrator's and that it holds
 * nothing outside its schema but the platform's published views, is measured
 * by the conformance kit against the image and the probe fixture's
 * {@code database.grants} (isolation.ServiceRolePrivilegeProbe,
 * isolation.ServiceRoleConformanceProbe, isolation.MigratorAttributeProbe).
 * Which relations this schema is supposed to have is this service's fact, and
 * stays here.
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
        // The substrate's, from V1; DELETE since V33, for discard
        // (probe fixture, database.grants).
        "item",
        // The declared vocabularies, from V4. Three tables for one kind of
        // object, because the platform properties differ: a status carries the
        // four predicates, a relation type carries whether it blocks, an
        // option carries neither and belongs to a definition.
        "item_status", "attribute_definition", "attribute_option", "relation_type",
        // Identity: the declared head of an address, and both high-water marks.
        "selector", "number_space",
        // The item's satellites: an ordered list of external pointers, and the
        // typed edge; DELETE since V33, for discard (probe fixture, database.grants).
        "item_reference", "item_relation",
        // The planning layer. Its tables are here and its verbs are not — a
        // planning layer added later would be a second replacement of the
        // migration that carries these, in a store that by then holds rows.
        "milestone", "iteration", "iteration_membership",
        // The fourth view, ratified 2026-09-08. Its table carries the same
        // SELECT/INSERT/UPDATE the schema hands out to every other one.
        "workstream",
        // What the scope decides. The lease's table `claim` of V4 is gone
        // since V31 (RETIRED_TABLES).
        "scope_setting", "view_preference",
        // The ledger of spent idempotency keys (C10.4), from V25: the same
        // SELECT/INSERT/UPDATE, and no DELETE -- an expired key is written over.
        "idempotency_key",
        // The tags an item carries, from V26: the one table with DELETE, for
        // tag_detach (probe fixture, database.grants).
        "item_tag",
        // What a scope declares it uses, from V28: the same SELECT/INSERT/UPDATE,
        // and no DELETE -- no verb takes a usage back.
        "scope_usage",
        // The acceptance criteria of an item, from V29: a criterion is
        // withdrawn and keeps its number; DELETE since V33, only for the
        // criteria of a discarded draft (probe fixture, database.grants).
        "item_criterion",
        // The fulfilment ledger of an item, from V30: SELECT and INSERT and
        // nothing else (probe fixture, database.grants) -- append-only by grant.
        "item_fulfilment",
        // The addenda of an item, from V34: SELECT and INSERT and nothing
        // else (probe fixture, database.grants) -- append-only by grant.
        "item_addendum",
        // The migrator's own record: no privilege for the runtime role, and
        // nonetheless expected to BE there.
        HISTORY_TABLE);

    /**
     * Tables this schema once had and must not have again, each by name.
     *
     * <p>{@code claim}, the lease of V4, dropped by V31: the lease left the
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
     * The schema holds exactly the relations it is supposed to hold.
     *
     * <p>Both directions, and both are real. A MISSING table means a
     * migration that was never written or never ran, and the service will
     * fail on its first use of it rather than here. An EXTRA table means a
     * relation nobody named — which, under this arrangement, is also a
     * relation whose privileges nobody thought about.
     */
    @Test
    void the_schema_holds_exactly_the_relations_that_were_declared() throws SQLException {
        List<String> tables;
        try (Connection c = admin()) {
            tables = tablesIn(c, schema());
        }

        assertThat(tables)
            .as("every declared relation of schema %s must exist. A missing one is a "
                + "migration that was never written or never ran, and it surfaces at the "
                + "first use of the table rather than here", schema())
            .containsAll(EXPECTED_TABLES);

        assertThat(tables)
            .as("and nothing beyond them. Under enumerated privileges an unnamed relation "
                + "is a relation whose entitlement nobody decided, so an extra table is a "
                + "finding rather than a detail")
            .allSatisfy(table -> assertThat(EXPECTED_TABLES).contains(table));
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
            .as("a retired table of schema %s is back as a base table, and with it a grant "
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
                    .as("RED STATE, observed: and it is seen as a base table of the schema")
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

    /** Every base table in the schema, from the catalog rather than from a list. */
    private static List<String> tablesIn(Connection c, String schema) throws SQLException {
        List<String> out = new ArrayList<>();
        try (var st = c.prepareStatement("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = ? AND table_type = 'BASE TABLE'
                ORDER BY table_name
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
