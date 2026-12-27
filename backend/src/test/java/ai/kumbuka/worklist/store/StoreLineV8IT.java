/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.tenancy.MigrationHarness;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import ai.kumbuka.worklist.tenancy.TenantMigrationCallback;
import org.eclipse.microprofile.config.ConfigProvider;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V8 of the store line: the due date of an item, and the image before it on
 * the changed schema.
 *
 * <p>A database of this class's own is migrated by the real chain to V7, items
 * are planted as the image before V8 writes them, and the chain is then run to
 * its end. The probes of the image before write their rows straight into the
 * table under the runtime role {@code kumbuka_worklist}, logged in as itself,
 * with the tenant bound and row level security forced, naming the columns of
 * the item as that image names them: none is {@code due_date}.
 *
 * <ul>
 *   <li>N1 the items written before V8 come through it unchanged in every
 *       column they had, without a due date, and the chain runs to its end;</li>
 *   <li>N2 the image before V8 inserts and updates an item on the changed
 *       schema as it did before, and the item it inserts carries no due
 *       date;</li>
 *   <li>N3 the runtime role writes and empties the due date with the grant it
 *       holds on the whole table;</li>
 *   <li>N4 the catalogue shows {@code item.due_date} of the type {@code date},
 *       nullable and without a default.</li>
 * </ul>
 *
 * <p>Every expectation is a literal written here. Before V8 every case is red:
 * each reads or writes the column {@code due_date}, which does not exist.
 */
class StoreLineV8IT {

    private static final String MIGRATOR = "store_line_v8_migrator";
    private static final String MIGRATOR_PASSWORD = "test-only-store-line-v8-password";
    private static final String SERVICE = SubstrateDatabaseResource.SERVICE_ROLE;

    /** The columns of an item the image before V8 inserts, in the order it names them. */
    private static final String PREVIOUS_INSERT = "INSERT INTO worklist.item (tenant_id, "
        + "scope_id, title, number, status_pk, workstream_number, changed_at, phase) "
        + "VALUES (?::uuid, ?, ?, ?, ?, 1, now(), 'open')";

    private static MigrationHarness postgres;
    private static String tenant;
    private static String url;

    /** The scope the image before V8 wrote, and its status. */
    private static final UUID BEFORE = UUID.randomUUID();
    private static long statusBefore;
    private static List<String> itemsBeforeV8;
    private static MigrateResult toTheEnd;
    private static int pendingAfter;

    @BeforeAll
    static void aStoreOfV7WithItemsMigratedToTheEnd() throws SQLException {
        postgres = MigrationHarness.start();
        tenant = ConfigProvider.getConfig().getValue("worklist.tenant-id", String.class);
        asSuperuser(postgres.jdbcUrl(), "CREATE ROLE " + MIGRATOR + " LOGIN CREATEROLE "
            + "NOSUPERUSER NOBYPASSRLS PASSWORD '" + MIGRATOR_PASSWORD + "'");
        url = freshDatabase("store_line_v8");

        migrate("7");
        try (Connection c = superuser()) {
            statusBefore = scaffold(c, BEFORE);
        }
        try (Connection c = asService()) {
            execute(c, PREVIOUS_INSERT, tenant, BEFORE, "written before V8", 1, statusBefore);
            execute(c, PREVIOUS_INSERT, tenant, BEFORE, "also written before V8", 2,
                statusBefore);
        }
        itemsBeforeV8 = rows("SELECT to_jsonb(i)::text FROM worklist.item i "
            + "WHERE scope_id = ? ORDER BY number", BEFORE);

        toTheEnd = migrate("latest");
        pendingAfter = flyway("latest").info().pending().length;
    }

    @AfterAll
    static void stopDatabase() {
        if (postgres != null) {
            postgres.close();
        }
    }

    // ==================================================================
    // N1: the rows before V8 come through it unchanged.
    // ==================================================================

    @Test
    void n1_the_items_written_before_v8_come_through_it_unchanged_without_a_due_date()
            throws SQLException {
        assertThat(toTheEnd.success).as("the chain ran from V7 to its end").isTrue();
        assertThat(pendingAfter).as("and leaves no migration pending").isZero();
        assertThat(itemsBeforeV8).as("two items written before V8").hasSize(2);
        assertThat(rows("SELECT (to_jsonb(i) - 'due_date')::text FROM worklist.item i "
                + "WHERE scope_id = ? ORDER BY number", BEFORE))
            .as("every item stays as it was in every column it had")
            .isEqualTo(itemsBeforeV8);
        assertThat(rows("SELECT coalesce(due_date::text, 'none') FROM worklist.item "
                + "WHERE scope_id = ? ORDER BY number", BEFORE))
            .as("and carries no due date")
            .containsExactly("none", "none");
    }

    // ==================================================================
    // N2: the image before V8 writes on the changed schema.
    // ==================================================================

    @Test
    void n2_the_image_before_v8_inserts_and_updates_an_item_on_the_changed_schema()
            throws SQLException {
        UUID scope = UUID.randomUUID();
        long status;
        try (Connection c = superuser()) {
            status = scaffold(c, scope);
        }
        try (Connection c = asService()) {
            execute(c, PREVIOUS_INSERT, tenant, scope, "written by the image before V8", 1,
                status);
            execute(c, "UPDATE worklist.item SET title = ?, priority = ?, changed_at = now() "
                + "WHERE scope_id = ? AND number = 1", "renamed by it", "high", scope);
        }
        assertThat(rows("SELECT title || ' ' || priority || ' ' || coalesce(due_date::text, "
                + "'none') FROM worklist.item WHERE scope_id = ?", scope))
            .as("the insert and the update are taken, and the item carries no due date")
            .containsExactly("renamed by it high none");
    }

    // ==================================================================
    // N3: the runtime role writes and empties the due date.
    // ==================================================================

    @Test
    void n3_the_runtime_role_writes_and_empties_the_due_date() throws SQLException {
        UUID scope = UUID.randomUUID();
        long status;
        try (Connection c = superuser()) {
            status = scaffold(c, scope);
        }
        try (Connection c = asService()) {
            execute(c, "INSERT INTO worklist.item (tenant_id, scope_id, title, number, "
                + "status_pk, workstream_number, changed_at, phase, due_date) "
                + "VALUES (?::uuid, ?, 'due', 1, ?, 1, now(), 'draft', DATE '2031-03-04')",
                tenant, scope, status);
            assertThat(text(c, "SELECT due_date::text FROM worklist.item WHERE scope_id = ?",
                scope)).as("written at the insert").isEqualTo("2031-03-04");
            execute(c, "UPDATE worklist.item SET due_date = DATE '2031-03-05' "
                + "WHERE scope_id = ?", scope);
            assertThat(text(c, "SELECT due_date::text FROM worklist.item WHERE scope_id = ?",
                scope)).as("changed by an update").isEqualTo("2031-03-05");
            execute(c, "UPDATE worklist.item SET due_date = NULL WHERE scope_id = ?", scope);
            assertThat(text(c, "SELECT coalesce(due_date::text, 'none') FROM worklist.item "
                + "WHERE scope_id = ?", scope)).as("emptied by an update").isEqualTo("none");
        }
    }

    // ==================================================================
    // N4: the column in the catalogue.
    // ==================================================================

    @Test
    void n4_the_column_is_a_date_nullable_and_without_a_default() throws SQLException {
        assertThat(rows("SELECT data_type || ' ' || is_nullable || ' ' "
                + "|| coalesce(column_default, 'none') FROM information_schema.columns "
                + "WHERE table_schema = 'worklist' AND table_name = 'item' "
                + "AND column_name = 'due_date'"))
            .containsExactly("date YES none");
    }

    // ------------------------------------------------------------------
    // The scope.
    // ------------------------------------------------------------------

    /**
     * The selectors of a scope, its default workstream and a status of the
     * phase open, written as the superuser, which no policy binds; the pk of
     * the status.
     */
    private static long scaffold(Connection c, UUID scope) throws SQLException {
        for (String view : Selector.VIEWS) {
            execute(c, "INSERT INTO worklist.selector (tenant_id, scope_id, token) "
                + "VALUES (?::uuid, ?, ?)", tenant, scope, view);
        }
        execute(c, "INSERT INTO worklist.workstream "
            + "(tenant_id, scope_id, number, token, description, is_default, updated_at) "
            + "VALUES (?::uuid, ?, 1, 'default', 'planted', true, now())", tenant, scope);
        return returning(c, "INSERT INTO worklist.item_status (tenant_id, scope_id, "
            + "name, rank, actionable, in_progress, closed, successful) "
            + "VALUES (?::uuid, ?, 'open', 1, true, false, false, false) RETURNING pk",
            tenant, scope);
    }

    // ------------------------------------------------------------------
    // The harness.
    // ------------------------------------------------------------------

    private static Flyway flyway(String target) {
        return Flyway.configure()
            .dataSource(url, MIGRATOR, MIGRATOR_PASSWORD)
            .schemas("worklist")
            .defaultSchema("worklist")
            .createSchemas(true)
            .locations("classpath:db/migration")
            .target(target)
            .callbacks(new TenantMigrationCallback())
            .load();
    }

    /** The real chain, to the version given or to its end ({@code latest}). */
    private static MigrateResult migrate(String target) {
        return flyway(target).migrate();
    }

    /** A database of this class's own. */
    private static String freshDatabase(String name) throws SQLException {
        asSuperuser(postgres.jdbcUrl(), "DROP DATABASE IF EXISTS " + name,
            "CREATE DATABASE " + name,
            "GRANT CREATE ON DATABASE " + name + " TO " + MIGRATOR);
        return postgres.jdbcUrl().replace("/kumbuka?", "/" + name + "?");
    }

    private static Connection superuser() throws SQLException {
        return DriverManager.getConnection(url, postgres.username(), postgres.password());
    }

    /** The runtime role, logged in as itself, with the tenant bound. */
    private static Connection asService() throws SQLException {
        Connection c = DriverManager.getConnection(url, SERVICE,
            SubstrateDatabaseResource.SERVICE_PASSWORD);
        try (PreparedStatement st = prepare(c,
                "SELECT set_config('app.tenant_id', ?, false)", tenant)) {
            st.execute();
        }
        return c;
    }

    /** The first column of every row a query answers, read as the superuser. */
    private static List<String> rows(String sql, Object... values) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection c = superuser();
             PreparedStatement st = prepare(c, sql, values);
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                rows.add(rs.getString(1));
            }
        }
        return rows;
    }

    private static void asSuperuser(String database, String... statements) throws SQLException {
        try (Connection c = DriverManager.getConnection(database,
                postgres.username(), postgres.password());
             Statement s = c.createStatement()) {
            for (String statement : statements) {
                s.execute(statement);
            }
        }
    }

    private static long returning(Connection c, String sql, Object... values)
            throws SQLException {
        try (PreparedStatement st = prepare(c, sql, values); ResultSet rs = st.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static String text(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement st = prepare(c, sql, values); ResultSet rs = st.executeQuery()) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static void execute(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement st = prepare(c, sql, values)) {
            st.execute();
        }
    }

    private static PreparedStatement prepare(Connection c, String sql, Object... values)
            throws SQLException {
        PreparedStatement st = c.prepareStatement(sql);
        for (int i = 0; i < values.length; i++) {
            st.setObject(i + 1, values[i]);
        }
        return st;
    }
}
