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
 * V9 of the store line: the due date of an item, a nullable column without a
 * default, and a partial index over it. The image before V9 keeps running on
 * the schema V9 leaves.
 *
 * <p>A database of this class's own is migrated by the real chain to V8, the
 * act kind import, an item is planted as the image before V9 writes it, and
 * the chain is then run to its end, which applies V9 and nothing else. The
 * probes write under the runtime role {@code kumbuka_worklist}, logged in as
 * itself, with the tenant bound and row level security forced.
 *
 * <ul>
 *   <li>R1 the chain stood at V8 when the item was planted and applied V9
 *       alone; the item written before V9 comes through it unchanged in every
 *       column it had, and carries no due date;</li>
 *   <li>R2 the statements of the image before V9, which name the columns they
 *       write and read and know no due date, insert, update and read an item
 *       under the runtime role as before; a read of its own shows the due date
 *       of that item empty;</li>
 *   <li>R3 the runtime role writes, reads and removes a due date as a calendar
 *       day;</li>
 *   <li>R4 the catalogue shows the column as a nullable {@code date} without a
 *       default, and the index once, under its name, over the items that carry
 *       a due date.</li>
 * </ul>
 *
 * <p>Every expectation is a literal written here, except that R1 compares the
 * row with itself as it was read before V9. Without V9 the chain ends at V8,
 * and all four are red: R1 finds no version 9 applied, R2 and R3 find no
 * column {@code due_date}, and R4 finds the column missing from the catalogue.
 */
class StoreLineV9IT {

    private static final String MIGRATOR = "store_line_v9_migrator";
    private static final String MIGRATOR_PASSWORD = "test-only-store-line-v9-password";
    private static final String SERVICE = SubstrateDatabaseResource.SERVICE_ROLE;

    private static final String INDEX = "idx_item_due_date";

    private static MigrationHarness postgres;
    private static String tenant;
    private static String url;

    /** The scope of the item the image before V9 wrote. */
    private static final UUID BEFORE = UUID.randomUUID();
    private static String itemBeforeV9;
    private static String versionBefore;
    private static MigrateResult toTheEnd;
    private static int pendingAfter;

    @BeforeAll
    static void aStoreOfV8WithAnItemMigratedToTheEnd() throws SQLException {
        postgres = MigrationHarness.start();
        tenant = ConfigProvider.getConfig().getValue("worklist.tenant-id", String.class);
        asSuperuser(postgres.jdbcUrl(), "CREATE ROLE " + MIGRATOR + " LOGIN CREATEROLE "
            + "NOSUPERUSER NOBYPASSRLS PASSWORD '" + MIGRATOR_PASSWORD + "'");
        url = freshDatabase("store_line_v9");

        migrate("8");
        versionBefore = one("SELECT max(version::int)::text FROM worklist.flyway_schema_history "
            + "WHERE success AND version IS NOT NULL");
        try (Connection c = superuser()) {
            long status = scaffold(c, BEFORE);
            execute(c, "INSERT INTO worklist.item (tenant_id, scope_id, title, number, "
                + "status_pk, workstream_number, changed_at, phase, priority) VALUES "
                + "(?::uuid, ?, 'written before V9', 1, ?, 1, now(), 'open', 'high')",
                tenant, BEFORE, status);
        }
        itemBeforeV9 = one("SELECT to_jsonb(i)::text FROM worklist.item i WHERE scope_id = ?",
            BEFORE);

        toTheEnd = migrate("latest");
        pendingAfter = flyway("latest").info().pending().length;
    }

    @AfterAll
    static void stopDatabase() {
        if (postgres != null) {
            postgres.close();
        }
    }

    @Test
    void r1_the_item_written_before_v9_comes_through_it_unchanged() throws SQLException {
        assertThat(versionBefore).as("the item was planted on the chain at V8").isEqualTo("8");
        assertThat(toTheEnd.success).as("the chain ran from V8 to its end").isTrue();
        assertThat(toTheEnd.migrations.stream().map(m -> m.version).toList())
            .as("and applied V9 alone").containsExactly("9");
        assertThat(pendingAfter).as("and leaves no migration pending").isZero();
        assertThat(one("SELECT (to_jsonb(i) - 'due_date')::text FROM worklist.item i "
                + "WHERE scope_id = ?", BEFORE))
            .as("every column it had keeps its value")
            .isEqualTo(itemBeforeV9);
        assertThat(one("SELECT coalesce(due_date::text, 'none') FROM worklist.item "
                + "WHERE scope_id = ?", BEFORE))
            .as("and it carries no due date")
            .isEqualTo("none");
    }

    @Test
    void r2_the_statements_of_the_image_before_v9_run_as_before() throws SQLException {
        UUID scope = UUID.randomUUID();
        long status;
        try (Connection c = superuser()) {
            status = scaffold(c, scope);
        }
        try (Connection c = asService()) {
            String id = text(c, "INSERT INTO worklist.item (tenant_id, scope_id, title, number, "
                + "status_pk, workstream_number, changed_at, phase, priority, creator) VALUES "
                + "(?::uuid, ?, 'written by the image before V9', 1, ?, 1, now(), 'draft', "
                + "'low', 'subject') RETURNING id::text", tenant, scope, status);
            execute(c, "UPDATE worklist.item SET title = 'changed by it', priority = 'medium', "
                + "changed_at = now() WHERE id = ?::uuid", id);
            assertThat(text(c, "SELECT title || ' ' || priority FROM worklist.item "
                    + "WHERE id = ?::uuid", id))
                .as("read by the image before V9")
                .isEqualTo("changed by it medium");
            assertThat(text(c, "SELECT coalesce(due_date::text, 'none') FROM worklist.item "
                    + "WHERE id = ?::uuid", id))
                .as("and the due date of the item it wrote is empty")
                .isEqualTo("none");
        }
    }

    @Test
    void r3_the_runtime_role_writes_reads_and_removes_a_due_date() throws SQLException {
        UUID scope = UUID.randomUUID();
        long status;
        try (Connection c = superuser()) {
            status = scaffold(c, scope);
        }
        try (Connection c = asService()) {
            String id = text(c, "INSERT INTO worklist.item (tenant_id, scope_id, title, number, "
                + "status_pk, workstream_number, changed_at, phase, due_date) VALUES "
                + "(?::uuid, ?, 'dated', 1, ?, 1, now(), 'open', DATE '2031-02-28') "
                + "RETURNING id::text", tenant, scope, status);
            assertThat(text(c, "SELECT due_date::text FROM worklist.item WHERE id = ?::uuid", id))
                .isEqualTo("2031-02-28");
            execute(c, "UPDATE worklist.item SET due_date = DATE '2031-03-01' "
                + "WHERE id = ?::uuid", id);
            assertThat(text(c, "SELECT count(*)::text FROM worklist.item WHERE scope_id = ? "
                    + "AND due_date >= DATE '2031-03-01' AND due_date < DATE '2031-03-02'", scope))
                .as("found by the bounds a listing compares with")
                .isEqualTo("1");
            execute(c, "UPDATE worklist.item SET due_date = NULL WHERE id = ?::uuid", id);
            assertThat(text(c, "SELECT coalesce(due_date::text, 'none') FROM worklist.item "
                    + "WHERE id = ?::uuid", id))
                .isEqualTo("none");
        }
    }

    @Test
    void r4_the_column_and_the_index_stand_in_the_catalogue() throws SQLException {
        assertThat(one("SELECT data_type || ' ' || is_nullable || ' ' || "
                + "coalesce(column_default, 'none') FROM information_schema.columns "
                + "WHERE table_schema = 'worklist' AND table_name = 'item' "
                + "AND column_name = 'due_date'"))
            .isEqualTo("date YES none");
        assertThat(rows("SELECT pg_get_indexdef(c.oid) FROM pg_class c "
                + "WHERE c.relkind = 'i' AND c.relname = ?", INDEX))
            .containsExactly("CREATE INDEX idx_item_due_date ON worklist.item USING btree "
                + "(tenant_id, scope_id, due_date) WHERE (due_date IS NOT NULL)");
    }

    // ------------------------------------------------------------------
    // The scaffold.
    // ------------------------------------------------------------------

    /**
     * The scope with its selectors, a default workstream and a status, written
     * as the superuser, which no policy binds; the pk of the status.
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

    /** The first column of the one row a query answers, read as the superuser. */
    private static String one(String sql, Object... values) throws SQLException {
        List<String> rows = rows(sql, values);
        assertThat(rows).as("one row of %s", sql).hasSize(1);
        return rows.get(0);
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
