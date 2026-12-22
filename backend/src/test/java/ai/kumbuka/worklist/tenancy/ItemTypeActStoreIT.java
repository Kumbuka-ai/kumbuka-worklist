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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The table of the acts on the schemas of item types, {@code item_type_act},
 * as the runtime role {@code kumbuka_worklist} meets it with row level
 * security forced (REA-0019 D12): it carries the tenant and the scope, holds
 * SELECT and INSERT and no other privilege, refuses an UPDATE and a DELETE of
 * an act, shows no row without a tenant bound and none of another tenant,
 * takes no row of another tenant, and admits a version only of the act's own
 * item type, a declaration only without one and a definition only with one.
 *
 * <p>Every statement here runs as the runtime role, under its tenant binding,
 * through the grants it holds. The expectations are written from REA-0019 D12
 * and the rules of the line in its first migration, not read from the
 * migration they check.
 *
 * <h2>The red probe</h2>
 *
 * Against the line before the acts on a schema, every case fails at its first
 * statement on the table: {@code relation "worklist.item_type_act" does not
 * exist}. With the table in place, a grant of UPDATE or DELETE on it turns
 * {@link #the_runtime_role_holds_select_and_insert_alone} and
 * {@link #an_update_and_a_delete_of_an_act_are_refused_by_the_database} red.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ItemTypeActStoreIT {

    private static final String TABLE = "item_type_act";

    private static final List<String> PRIVILEGES = List.of("SELECT", "INSERT", "UPDATE",
        "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER");

    /** The insufficient privilege, and the row a policy does not admit. */
    private static final String REFUSED = "42501";

    private static final String FOREIGN_KEY_VIOLATION = "23503";
    private static final String CHECK_VIOLATION = "23514";

    private UUID tenantA;
    private UUID tenantB;
    private UUID scope;

    @BeforeEach
    void freshTenants() {
        // Fresh per method: the suite shares one database and counts rows.
        tenantA = UUID.randomUUID();
        tenantB = UUID.randomUUID();
        scope = UUID.randomUUID();
    }

    // ------------------------------------------------------------------
    // The catalog, read as the runtime role.
    // ------------------------------------------------------------------

    @Test
    void the_table_carries_tenant_and_scope_and_forced_row_level_security_with_its_policy()
            throws SQLException {
        try (Connection c = Db.asService()) {
            assertThat(columns(c)).as("worklist.item_type_act carries the tenant and the scope")
                .contains("tenant_id", "scope_id");
            try (PreparedStatement st = c.prepareStatement("SELECT relrowsecurity, "
                    + "relforcerowsecurity FROM pg_catalog.pg_class "
                    + "WHERE oid = 'worklist.item_type_act'::regclass");
                 ResultSet rs = st.executeQuery()) {
                rs.next();
                assertThat(List.of(rs.getBoolean(1), rs.getBoolean(2)))
                    .as("row level security enabled and forced").containsExactly(true, true);
            }
            List<String> policies = new ArrayList<>();
            try (PreparedStatement st = c.prepareStatement("SELECT policyname, qual, with_check "
                    + "FROM pg_catalog.pg_policies WHERE schemaname = 'worklist' "
                    + "AND tablename = ?")) {
                st.setString(1, TABLE);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        if (keysTheTenant(rs.getString(2)) && keysTheTenant(rs.getString(3))) {
                            policies.add(rs.getString(1));
                        }
                    }
                }
            }
            assertThat(policies).as("the isolation policy of the line, keyed on the tenant "
                    + "against the binding in USING and WITH CHECK alike")
                .containsExactly("item_type_act_tenant_isolation");
            c.commit();
        }
    }

    @Test
    void the_runtime_role_holds_select_and_insert_alone() throws SQLException {
        try (Connection c = Db.asService()) {
            Set<String> held = new TreeSet<>();
            for (String privilege : PRIVILEGES) {
                try (PreparedStatement st = c.prepareStatement(
                        "SELECT has_table_privilege(current_user, 'worklist.item_type_act', ?)")) {
                    st.setString(1, privilege);
                    try (ResultSet rs = st.executeQuery()) {
                        rs.next();
                        if (rs.getBoolean(1)) {
                            held.add(privilege);
                        }
                    }
                }
            }
            assertThat(held).as("the table privileges of kumbuka_worklist on "
                + "worklist.item_type_act").containsExactlyInAnyOrder("SELECT", "INSERT");
            try (PreparedStatement st = c.prepareStatement("SELECT a.attname "
                    + "FROM pg_catalog.pg_attribute a "
                    + "WHERE a.attrelid = 'worklist.item_type_act'::regclass AND a.attnum > 0 "
                    + "AND NOT a.attisdropped "
                    + "AND has_column_privilege(current_user, a.attrelid, a.attnum, 'UPDATE')");
                 ResultSet rs = st.executeQuery()) {
                assertThat(rs.next()).as("and UPDATE of no column of it").isFalse();
            }
            c.commit();
        }
    }

    // ------------------------------------------------------------------
    // An act is never changed.
    // ------------------------------------------------------------------

    @Test
    void an_update_and_a_delete_of_an_act_are_refused_by_the_database() throws SQLException {
        Planted planted = plant(tenantA);
        for (String statement : List.of(
                "UPDATE worklist.item_type_act SET actor_subject = 'someone else' WHERE id = "
                    + planted.act(),
                "UPDATE worklist.item_type_act SET permission = 'worklist.view.read' WHERE id = "
                    + planted.act(),
                "DELETE FROM worklist.item_type_act WHERE id = " + planted.act())) {
            assertThat(sqlState(tenantA, statement)).as("%s under the runtime role", statement)
                .isEqualTo(REFUSED);
        }
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenantA);
            assertThat(count(c, "id = " + planted.act() + " AND actor_subject = 'planter'"))
                .as("the act reads back as written").isEqualTo(1);
            c.rollback();
        }
    }

    // ------------------------------------------------------------------
    // The tenancy.
    // ------------------------------------------------------------------

    /**
     * Without the tenant setting the runtime role reads no act, neither with
     * the setting reset nor with it set to the empty text; bound to its tenant
     * it reads the act it wrote, so "no row" is not an empty table.
     */
    @Test
    void without_the_tenant_setting_the_runtime_role_reads_no_act() throws SQLException {
        plant(tenantA);
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenantA);
            assertThat(count(c, "true")).as("bound to its tenant, it reads its acts")
                .isPositive();
            Db.bindTenant(c, null);
            assertThat(count(c, "true")).as("with no tenant bound, no act").isZero();
            Db.exec(c, "SELECT set_config('app.tenant_id', '', false)");
            assertThat(count(c, "true")).as("and none with the binding set to the empty text")
                .isZero();
            c.rollback();
        }
    }

    @Test
    void an_act_of_another_tenant_is_neither_readable_nor_insertable() throws SQLException {
        Planted a = plant(tenantA);
        Planted b = plant(tenantB);
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenantA);
            assertThat(count(c, "tenant_id <> '" + tenantA + "'"))
                .as("bound to tenant A, no act of another tenant is read").isZero();
            assertThat(count(c, "id = " + b.act())).as("the act of tenant B among them")
                .isZero();
            assertThat(count(c, "id = " + a.act())).as("and its own act is").isEqualTo(1);
            c.rollback();
        }
        assertThat(sqlState(tenantA, "INSERT INTO worklist.item_type_act (tenant_id, scope_id, "
                + "item_type_id, sequence, kind, actor_subject, permission, path, at) VALUES ('"
                + tenantB + "', '" + scope + "', " + b.type() + ", 2, 'declare', 'planter', "
                + "'worklist.schema.manage', 'interface', now())"))
            .as("an act of tenant B, inserted while bound to tenant A, is refused by the policy")
            .isEqualTo(REFUSED);
    }

    // ------------------------------------------------------------------
    // The keys and the checks.
    // ------------------------------------------------------------------

    /** A define naming a version of another item type of the scope is refused by the key. */
    @Test
    void a_version_of_another_item_type_is_refused_by_the_foreign_key() throws SQLException {
        Planted first = plant(tenantA);
        Planted other = plant(tenantA);
        assertThat(sqlState(tenantA, act(first.type(), other.version(), 2, "define")))
            .as("a version of another type, named by an act on this one")
            .isEqualTo(FOREIGN_KEY_VIOLATION);
        assertThat(sqlState(tenantA, act(first.type(), first.version(), 2, "define")))
            .as("the same statement with a version of its own type is taken")
            .isNull();
    }

    @Test
    void a_declaration_with_a_version_and_a_definition_without_one_are_refused_by_the_check()
            throws SQLException {
        Planted planted = plant(tenantA);
        assertThat(sqlState(tenantA, act(planted.type(), planted.version(), 2, "declare")))
            .as("a declaration naming a version").isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(tenantA, act(planted.type(), null, 2, "define")))
            .as("a definition naming none").isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(tenantA, act(planted.type(), null, 2, "activate")))
            .as("an activation naming none").isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(tenantA, act(planted.type(), planted.version(), 2, "activate")))
            .as("an activation naming its version is taken").isNull();
    }

    @Test
    void an_authentication_level_stands_on_the_console_path_alone() throws SQLException {
        Planted planted = plant(tenantA);
        String interfaceCall = "INSERT INTO worklist.item_type_act (tenant_id, scope_id, "
            + "item_type_id, definition_version_id, sequence, kind, actor_subject, permission, "
            + "path, authentication_level, at) VALUES ('" + tenantA + "', '" + scope + "', "
            + planted.type() + ", " + planted.version() + ", 2, 'define', 'planter', "
            + "'worklist.schema.manage', '%s', 'aal2', now())";
        assertThat(sqlState(tenantA, interfaceCall.formatted("interface")))
            .as("an authentication level on the interface path").isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(tenantA, interfaceCall.formatted("console")))
            .as("on the console path it is taken").isNull();
    }

    // ------------------------------------------------------------------
    // Planting and reading.
    // ------------------------------------------------------------------

    /** A type, a version of it and its declaration, as the runtime role plants them. */
    private record Planted(long type, long version, long act) {
    }

    private Planted plant(UUID tenant) throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenant);
            long type = returning(c, "INSERT INTO worklist.item_type (tenant_id, scope_id, name, "
                + "created_at) VALUES ('" + tenant + "', '" + scope + "', 'planted-"
                + UUID.randomUUID().toString().substring(0, 8) + "', now()) RETURNING id");
            long version = returning(c, "INSERT INTO worklist.type_schema_version (tenant_id, "
                + "scope_id, item_type_id, version, state, created_at) VALUES ('" + tenant
                + "', '" + scope + "', " + type + ", 1, 'draft', now()) RETURNING id");
            long act = returning(c, "INSERT INTO worklist.item_type_act (tenant_id, scope_id, "
                + "item_type_id, sequence, kind, actor_subject, permission, path, at) VALUES ('"
                + tenant + "', '" + scope + "', " + type + ", 1, 'declare', 'planter', "
                + "'worklist.schema.manage', 'interface', now()) RETURNING id");
            c.commit();
            return new Planted(type, version, act);
        }
    }

    /** An act on a type of tenant A, naming the version given or none. */
    private String act(long type, Long version, int sequence, String kind) {
        return "INSERT INTO worklist.item_type_act (tenant_id, scope_id, item_type_id, "
            + "definition_version_id, sequence, kind, actor_subject, permission, path, at) "
            + "VALUES ('" + tenantA + "', '" + scope + "', " + type + ", " + version + ", "
            + sequence + ", '" + kind + "', 'planter', 'worklist.schema.manage', 'interface', "
            + "now())";
    }

    /**
     * Runs one statement as the runtime role bound to the tenant, rolled back
     * whatever it did: the SQL state it was refused with, or {@code null} where
     * it was taken.
     */
    private static String sqlState(UUID tenant, String statement) throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenant);
            try {
                Db.exec(c, statement);
                return null;
            } catch (SQLException refused) {
                return refused.getSQLState();
            } finally {
                c.rollback();
            }
        }
    }

    private static long returning(Connection c, String statement) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(statement)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static long count(Connection c, String where) throws SQLException {
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT count(*) FROM worklist.item_type_act WHERE "
                 + where)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static List<String> columns(Connection c) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("SELECT a.attname "
                + "FROM pg_catalog.pg_attribute a "
                + "WHERE a.attrelid = 'worklist.item_type_act'::regclass AND a.attnum > 0 "
                + "AND NOT a.attisdropped ORDER BY a.attnum");
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                columns.add(rs.getString(1));
            }
        }
        return columns;
    }

    private static boolean keysTheTenant(String predicate) {
        return predicate != null && predicate.contains("tenant_id")
            && predicate.contains("app.tenant_id") && predicate.contains("NULLIF");
    }
}
