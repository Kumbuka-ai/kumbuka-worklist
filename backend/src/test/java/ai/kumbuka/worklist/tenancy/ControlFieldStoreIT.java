/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The tables of the control fields of an item, as the runtime role meets them:
 * each carries the tenant and the scope, has row level security enabled and
 * forced with its isolation policy, and holds exactly the grants the store line
 * writes out for it -- observed through the catalog views under the runtime
 * role {@code kumbuka_worklist}, never as the owner of the schema.
 *
 * <p>Every statement here runs as the runtime role. Rows are planted by it,
 * under its tenant binding, through the grants it holds; a row the role could
 * not write is a row no assertion here may rest on.
 *
 * <h2>The expectations are transcribed, not read</h2>
 *
 * The grants below are copied from the decision that fixes them (SELECT and
 * INSERT on the value and list tables; SELECT, INSERT and UPDATE of the
 * projected columns alone on {@code item_field_value}; SELECT, INSERT and
 * DELETE on {@code item_field_member}; on the types and versions what the
 * schema path needs) and not from the migrations they check: a list read off
 * the artefact under test agrees with it whatever it says.
 *
 * <h2>The red probes</h2>
 *
 * Against the schema before the store line, every case fails: the tables do
 * not exist, and the first statement against one is refused with
 * {@code relation "worklist.item_type" does not exist}. With the store line in
 * place, removing {@code FORCE ROW LEVEL SECURITY} or the policy of a table
 * turns {@link #a_query_without_the_tenant_setting_answers_no_row_on_every_table}
 * red for that table.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ControlFieldStoreIT {

    /**
     * The table privileges of the runtime role on each table of the control
     * fields, as the decision on the target store writes them out.
     */
    private static final Map<String, Set<String>> GRANTS = grants();

    /** The columns of item_field_value the runtime role may update: the projected value. */
    private static final Set<String> PROJECTED = Set.of("field_value_id", "act_id",
        "boolean_value", "number_value", "date_value", "text_value", "choice_value_id",
        "choice_ordinal");

    private static final List<String> PRIVILEGES = List.of("SELECT", "INSERT", "UPDATE",
        "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER");

    private UUID tenantA;
    private UUID tenantB;

    private static Map<String, Set<String>> grants() {
        Map<String, Set<String>> grants = new TreeMap<>();
        grants.put("item_type", Set.of("SELECT", "INSERT"));
        grants.put("type_schema_version", Set.of("SELECT", "INSERT"));
        grants.put("control_field", Set.of("SELECT", "INSERT"));
        grants.put("enumeration", Set.of("SELECT", "INSERT"));
        grants.put("enumeration_value", Set.of("SELECT", "INSERT"));
        grants.put("item_act", Set.of("SELECT", "INSERT"));
        grants.put("field_value", Set.of("SELECT", "INSERT"));
        grants.put("item_field_list", Set.of("SELECT", "INSERT"));
        grants.put("item_field_list_element", Set.of("SELECT", "INSERT"));
        grants.put("item_field_value", Set.of("SELECT", "INSERT"));
        grants.put("item_field_member", Set.of("SELECT", "INSERT", "DELETE"));
        grants.put("item_draft_fields", Set.of("SELECT", "INSERT", "DELETE"));
        return grants;
    }

    @BeforeEach
    void freshTenants() {
        // Fresh per method: the suite shares one database and counts rows.
        tenantA = UUID.randomUUID();
        tenantB = UUID.randomUUID();
    }

    // ------------------------------------------------------------------
    // The catalog, read as the runtime role.
    // ------------------------------------------------------------------

    @Test
    void every_table_carries_tenant_and_scope_and_forced_row_level_security_with_its_policy()
            throws SQLException {
        try (Connection c = Db.asService()) {
            for (String table : GRANTS.keySet()) {
                assertThat(columns(c, table))
                    .as("worklist.%s carries the tenant and the scope", table)
                    .contains("tenant_id", "scope_id");
                assertThat(rowSecurity(c, table))
                    .as("worklist.%s has row level security enabled and forced", table)
                    .containsExactly(true, true);
                assertThat(policies(c, table))
                    .as("worklist.%s has its isolation policy, keyed on the tenant against "
                        + "the binding in USING and WITH CHECK alike", table)
                    .containsExactly(table + "_tenant_isolation");
            }
            c.commit();
        }
    }

    @Test
    void the_runtime_role_holds_exactly_the_grants_written_out_per_table() throws SQLException {
        try (Connection c = Db.asService()) {
            for (Map.Entry<String, Set<String>> table : GRANTS.entrySet()) {
                Set<String> held = new TreeSet<>();
                for (String privilege : PRIVILEGES) {
                    if (tablePrivilege(c, table.getKey(), privilege)) {
                        held.add(privilege);
                    }
                }
                assertThat(held).as("the table privileges of kumbuka_worklist on worklist.%s",
                        table.getKey())
                    .containsExactlyInAnyOrderElementsOf(table.getValue());
            }
            for (String column : columns(c, "item_field_value")) {
                assertThat(columnPrivilege(c, "item_field_value", column, "UPDATE"))
                    .as("UPDATE of item_field_value.%s: the projected columns alone", column)
                    .isEqualTo(PROJECTED.contains(column));
            }
            c.commit();
        }
    }

    // ------------------------------------------------------------------
    // The columns of a version, updated under the runtime role.
    // ------------------------------------------------------------------

    /**
     * The columns of {@code type_schema_version}, written out here. The three
     * that {@code activate} moves are updatable (REA-0026 D6, D13; the order
     * that built the lock of a type names them as the only ones); every other
     * is refused by the database, {@code seed} among them, the mark of a
     * version a provisioning wrote, which no call writes (after {@code
     * definition_version.seed} of the dispatch store).
     */
    private static final List<String> VERSION_COLUMNS = List.of("id", "tenant_id", "scope_id",
        "item_type_id", "version", "state", "activated_at", "left_force_at", "created_at",
        "seed");

    private static final Set<String> VERSION_UPDATABLE = Set.of("state", "activated_at",
        "left_force_at");

    @Test
    void the_columns_of_a_version_are_the_ones_written_out_here() throws SQLException {
        try (Connection c = Db.asService()) {
            assertThat(columns(c, "type_schema_version"))
                .as("the columns of type_schema_version, so that every one is a case below")
                .containsExactlyElementsOf(VERSION_COLUMNS);
            c.commit();
        }
    }

    /**
     * An UPDATE of one column of a version, as the runtime role under its
     * tenant binding with row level security forced: the three columns
     * {@code activate} moves are updated, every other column is refused by
     * the database with {@code insufficient_privilege} (42501), and the row
     * stands as it was.
     */
    @ParameterizedTest(name = "UPDATE of type_schema_version.{0}")
    @ValueSource(strings = {"id", "tenant_id", "scope_id", "item_type_id", "version", "state",
        "activated_at", "left_force_at", "created_at", "seed"})
    void an_update_of_a_version_moves_its_three_columns_and_is_refused_every_other(
            String column) throws SQLException {
        UUID scope = UUID.randomUUID();
        long version = plantVersion(tenantA, scope);
        // `id` is an identity column, which an UPDATE may set to DEFAULT alone.
        String value = "id".equals(column) ? "DEFAULT" : column;
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenantA);
            try (Statement st = c.createStatement()) {
                if (VERSION_UPDATABLE.contains(column)) {
                    assertThat(st.executeUpdate("UPDATE worklist.type_schema_version SET "
                            + column + " = " + value + " WHERE id = " + version))
                        .as("UPDATE of %s moves the version's row", column)
                        .isEqualTo(1);
                    c.commit();
                    return;
                }
                SQLException refused = null;
                try {
                    st.executeUpdate("UPDATE worklist.type_schema_version SET " + column
                        + " = " + value + " WHERE id = " + version);
                } catch (SQLException e) {
                    refused = e;
                }
                assertThat((Throwable) refused)
                    .as("UPDATE of %s is refused by the database", column)
                    .isNotNull();
                assertThat(refused.getSQLState())
                    .as("for want of the privilege: %s", refused.getMessage())
                    .isEqualTo("42501");
            }
            c.rollback();
        }
    }

    /** A type and a draft version of it, planted by the runtime role; the version's id. */
    private static long plantVersion(UUID tenant, UUID scope) throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenant);
            long type;
            try (PreparedStatement st = c.prepareStatement("INSERT INTO worklist.item_type "
                    + "(tenant_id, scope_id, name, created_at) VALUES (?, ?, 'planted', now()) "
                    + "RETURNING id")) {
                st.setObject(1, tenant);
                st.setObject(2, scope);
                try (ResultSet rs = st.executeQuery()) {
                    rs.next();
                    type = rs.getLong(1);
                }
            }
            long version;
            try (PreparedStatement st = c.prepareStatement("INSERT INTO "
                    + "worklist.type_schema_version (tenant_id, scope_id, item_type_id, version, "
                    + "state, created_at) VALUES (?, ?, ?, 1, 'draft', now()) RETURNING id")) {
                st.setObject(1, tenant);
                st.setObject(2, scope);
                st.setLong(3, type);
                try (ResultSet rs = st.executeQuery()) {
                    rs.next();
                    version = rs.getLong(1);
                }
            }
            c.commit();
            return version;
        }
    }

    // ------------------------------------------------------------------
    // The tenancy, and the red probe the acceptance names.
    // ------------------------------------------------------------------

    /**
     * A query without the tenant setting answers no row: the policy compares
     * against {@code current_setting(…, true)}, which is NULL unbound, so an
     * unbound session sees nothing rather than everything. Rows of the tenant
     * are there and seen while it is bound, so "nothing seen" is not the
     * emptiness of a table nothing was ever written to.
     */
    @Test
    void a_query_without_the_tenant_setting_answers_no_row_on_every_table() throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenantA);
            ControlFieldRows.plantOneOfEach(c, tenantA);
            c.commit();

            for (String table : GRANTS.keySet()) {
                Db.bindTenant(c, tenantA);
                assertThat(count(c, table))
                    .as("bound to its tenant, the runtime role sees the rows of worklist.%s",
                        table)
                    .isPositive();
                Db.bindTenant(c, null);
                assertThat(count(c, table))
                    .as("with no tenant bound, worklist.%s answers no row", table)
                    .isZero();
                Db.exec(c, "SELECT set_config('app.tenant_id', '', false)");
                assertThat(count(c, table))
                    .as("and none with the binding set to the empty text, worklist.%s", table)
                    .isZero();
            }
            c.commit();
        }
    }

    @Test
    void a_bound_session_sees_its_own_rows_and_none_of_another_tenant() throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenantA);
            Map<String, Long> a = ControlFieldRows.plantOneOfEach(c, tenantA);
            Db.bindTenant(c, tenantB);
            ControlFieldRows.plantOneOfEach(c, tenantB);
            c.commit();

            Db.bindTenant(c, tenantA);
            for (String table : GRANTS.keySet()) {
                assertThat(count(c, table, "tenant_id <> '" + tenantA + "'"))
                    .as("bound to tenant A, worklist.%s shows no row of another tenant", table)
                    .isZero();
            }
            assertThat(count(c, "field_value", "id = " + a.get("field_value")))
                .as("and its own value").isEqualTo(1);
            c.commit();
        }
    }

    // ------------------------------------------------------------------
    // Reading.
    // ------------------------------------------------------------------

    private static long count(Connection c, String table) throws SQLException {
        return count(c, table, "true");
    }

    private static long count(Connection c, String table, String where) throws SQLException {
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT count(*) FROM worklist." + table
                 + " WHERE " + where)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    /** The columns of a table, from pg_attribute, which every role may read. */
    private static List<String> columns(Connection c, String table) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("""
                SELECT a.attname FROM pg_catalog.pg_attribute a
                 WHERE a.attrelid = ('worklist.' || ?)::regclass AND a.attnum > 0
                   AND NOT a.attisdropped ORDER BY a.attnum
                """)) {
            st.setString(1, table);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    columns.add(rs.getString(1));
                }
            }
        }
        return columns;
    }

    private static List<Boolean> rowSecurity(Connection c, String table) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("""
                SELECT relrowsecurity, relforcerowsecurity FROM pg_catalog.pg_class
                 WHERE oid = ('worklist.' || ?)::regclass
                """)) {
            st.setString(1, table);
            try (ResultSet rs = st.executeQuery()) {
                rs.next();
                return List.of(rs.getBoolean(1), rs.getBoolean(2));
            }
        }
    }

    /**
     * The policies of a table whose USING and WITH CHECK both key the tenant
     * column against the binding, from pg_policies.
     */
    private static List<String> policies(Connection c, String table) throws SQLException {
        List<String> policies = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("""
                SELECT policyname, qual, with_check FROM pg_catalog.pg_policies
                 WHERE schemaname = 'worklist' AND tablename = ?
                """)) {
            st.setString(1, table);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    String using = String.valueOf(rs.getString(2));
                    String check = String.valueOf(rs.getString(3));
                    if (keysTheTenant(using) && keysTheTenant(check)) {
                        policies.add(rs.getString(1));
                    }
                }
            }
        }
        return policies;
    }

    private static boolean keysTheTenant(String predicate) {
        return predicate.contains("tenant_id") && predicate.contains("app.tenant_id")
            && predicate.contains("NULLIF");
    }

    private static boolean tablePrivilege(Connection c, String table, String privilege)
            throws SQLException {
        try (PreparedStatement st = c.prepareStatement(
                "SELECT has_table_privilege(current_user, 'worklist.' || ?, ?)")) {
            st.setString(1, table);
            st.setString(2, privilege);
            try (ResultSet rs = st.executeQuery()) {
                rs.next();
                return rs.getBoolean(1);
            }
        }
    }

    private static boolean columnPrivilege(Connection c, String table, String column,
                                           String privilege) throws SQLException {
        try (PreparedStatement st = c.prepareStatement(
                "SELECT has_column_privilege(current_user, 'worklist.' || ?, ?, ?)")) {
            st.setString(1, table);
            st.setString(2, column);
            st.setString(3, privilege);
            try (ResultSet rs = st.executeQuery()) {
                rs.next();
                return rs.getBoolean(1);
            }
        }
    }
}
