/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.tenancy.MigrationHarness;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import ai.kumbuka.worklist.tenancy.TenantMigrationCallback;
import org.eclipse.microprofile.config.ConfigProvider;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Every counter is keyed by its view, and hands out the next number of that
 * view and of no other.
 *
 * <h2>Why the service is not booted</h2>
 *
 * The question is what the store line holds, so the store is built by the
 * real migration chain with Flyway against a database of this class's own, a
 * scope is planted as a writer of the rows plants it, and the next number is
 * then drawn under the runtime role, by the statement the registry runs: lock
 * the counter of (scope, view), move it by one.
 *
 * <h2>What this case was</h2>
 *
 * It was the probe of the migration of the line of wave B that keyed the
 * counters of a store left behind by their view and opened the ones a scope
 * lacked.
 * The store line that replaced that line keys every counter by its view from
 * its first version and migrates no data (REA-0019 section 4), so what that
 * migration
 * made true is probed here on the line itself; the opening of a missing
 * counter, a data migration, has no counterpart.
 *
 * <h2>The marks are different per view, and none is zero</h2>
 *
 * A key that swapped two views would still find a counter for each, and with
 * equal marks it would hand out the same numbers. So every view stands at a
 * mark of its own — item 7, iteration 3, milestone 5, workstream 4 — and a
 * swapped key turns into a wrong next number.
 */
class NumberSpaceViewMigrationIT {

    private static final String MIGRATOR = "view_key_migrator";
    private static final String MIGRATOR_PASSWORD = "test-only-view-key-password";

    private static final Map<String, Long> MARKS = marks();

    private static MigrationHarness postgres;
    private static String tenant;

    @BeforeAll
    static void startDatabase() throws SQLException {
        postgres = MigrationHarness.start();
        tenant = ConfigProvider.getConfig().getValue("worklist.tenant-id", String.class);
        asSuperuser(postgres.jdbcUrl(), "CREATE ROLE " + MIGRATOR + " LOGIN CREATEROLE "
            + "NOSUPERUSER NOBYPASSRLS PASSWORD '" + MIGRATOR_PASSWORD + "'");
    }

    @AfterAll
    static void stopDatabase() {
        if (postgres != null) {
            postgres.close();
        }
    }

    /** Every view draws from its own counter, and the next number is its mark plus one. */
    @Test
    void every_view_hands_out_its_mark_plus_one() throws SQLException {
        String url = freshDatabase("view_key_marks");
        migrate(url);
        UUID scope = UUID.randomUUID();
        plantScope(url, scope, MARKS);

        Map<String, Long> next = new LinkedHashMap<>();
        for (String view : Selector.VIEWS) {
            next.put(view, allocateAsService(url, scope, view));
        }
        assertThat(next)
            .as("each view draws from its own counter, keyed by the view, and the number it "
                + "hands out is its mark plus one — item 8, iteration 4, milestone 6, "
                + "workstream 5")
            .containsExactlyInAnyOrderEntriesOf(Map.of(
                Selector.ITEM, 8L, Selector.ITERATION, 4L,
                Selector.MILESTONE, 6L, Selector.WORKSTREAM, 5L));
    }

    /**
     * A view whose counter a scope lacks hands out no number: the store line
     * opens no counter by migration (REA-0019 section 4), and a view is open
     * in a scope where its counter stands. The counter of a scope is opened
     * with its selector by the registry, and by the bootstrap of a scope.
     */
    @Test
    void a_selector_without_its_counter_has_no_number_to_hand_out() throws SQLException {
        String url = freshDatabase("view_key_gap");
        migrate(url);
        UUID scope = UUID.randomUUID();
        Map<String, Long> withoutWorkstream = new LinkedHashMap<>(MARKS);
        withoutWorkstream.remove(Selector.WORKSTREAM);
        plantScope(url, scope, withoutWorkstream);

        try (Connection c = asService(url);
             PreparedStatement st = prepare(c, "UPDATE worklist.number_space "
                 + "SET high_water_mark = high_water_mark + 1 "
                 + "WHERE scope_id = ? AND view = ? RETURNING high_water_mark",
                 scope, Selector.WORKSTREAM);
             ResultSet rs = st.executeQuery()) {
            assertThat(rs.next())
                .as("no counter of the workstream view stands, and nothing is drawn")
                .isFalse();
            c.rollback();
        }
        assertThat(allocateAsService(url, scope, Selector.ITEM))
            .as("while the item view draws from its own")
            .isEqualTo(8L);
    }

    /**
     * A writer may name either key of a counter: the selector or the view.
     * The trigger fills the other, so a counter always carries both, and the
     * selector rows a reader reads keep their counters.
     */
    @Test
    void a_counter_written_with_either_key_carries_both() throws SQLException {
        String url = freshDatabase("view_key_both");
        migrate(url);
        UUID scope = UUID.randomUUID();

        try (Connection c = asService(url)) {
            for (String view : Selector.VIEWS) {
                execute(c, "INSERT INTO worklist.selector (tenant_id, scope_id, token) "
                    + "VALUES (?::uuid, ?, ?)", tenant, scope, view);
            }
            // A writer naming the selector alone.
            execute(c, "INSERT INTO worklist.number_space (tenant_id, scope_id, selector_pk) "
                + "SELECT tenant_id, scope_id, pk FROM worklist.selector "
                + "WHERE scope_id = ? AND token = 'item'", scope);
            // A writer naming the view alone.
            execute(c, "INSERT INTO worklist.number_space (tenant_id, scope_id, view) "
                + "VALUES (?::uuid, ?, 'iteration')", tenant, scope);
            c.commit();

            assertThat(keysOf(c, scope))
                .as("each counter carries the view and the selector of the same token, "
                    + "whichever of the two its writer named")
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                    Selector.ITEM, Selector.ITEM, Selector.ITERATION, Selector.ITERATION));
        }
    }

    /**
     * A counter is the counter of one of the four views, and the address of
     * the selector it names never moves: the store refuses a fifth view and a
     * renamed selector, so a counter cannot come to hand out the numbers of
     * another view.
     */
    @Test
    void a_counter_names_one_of_the_four_views_and_its_selector_never_moves()
            throws SQLException {
        String url = freshDatabase("view_key_withdrawn");
        migrate(url);
        UUID scope = UUID.randomUUID();
        plantScope(url, scope, MARKS);

        assertThatThrownBy(() -> asSuperuser(url, "INSERT INTO worklist.number_space "
                + "(tenant_id, scope_id, selector_pk, view) SELECT tenant_id, scope_id, pk, "
                + "'parked' FROM worklist.selector WHERE scope_id = '" + scope
                + "' AND token = 'milestone'"))
            .as("RED STATE, observed: a counter of a fifth view must be refused")
            .isInstanceOf(SQLException.class)
            .hasMessageContaining("ck_number_space_view");
        assertThatThrownBy(() -> asSuperuser(url, "UPDATE worklist.selector SET token = "
                + "'parked' WHERE scope_id = '" + scope + "' AND token = 'milestone'"))
            .as("and the address of a selector never moves")
            .isInstanceOf(SQLException.class)
            .hasMessageContaining("immutable");
    }

    // ------------------------------------------------------------------
    // The store a writer leaves.
    // ------------------------------------------------------------------

    /**
     * A scope: a selector per view, a counter per entry of {@code marks} at
     * that mark, named by its selector, and rows in each view numbered 1 up to
     * the view's mark. Written as the superuser, which no policy binds.
     */
    private static void plantScope(String url, UUID scope, Map<String, Long> marks)
            throws SQLException {
        try (Connection c = DriverManager.getConnection(url,
                postgres.username(), postgres.password())) {
            for (String view : Selector.VIEWS) {
                execute(c, "INSERT INTO worklist.selector (tenant_id, scope_id, token) "
                    + "VALUES (?::uuid, ?, ?)", tenant, scope, view);
            }
            for (Map.Entry<String, Long> mark : marks.entrySet()) {
                execute(c, "INSERT INTO worklist.number_space "
                    + "(tenant_id, scope_id, selector_pk, high_water_mark) "
                    + "SELECT tenant_id, scope_id, pk, ? FROM worklist.selector "
                    + "WHERE scope_id = ? AND token = ?", mark.getValue(), scope, mark.getKey());
            }
            long status;
            try (PreparedStatement st = prepare(c, "INSERT INTO worklist.item_status "
                    + "(tenant_id, scope_id, name, rank, actionable, in_progress, closed, "
                    + "successful) VALUES (?::uuid, ?, 'open', 1, true, false, false, false) "
                    + "RETURNING pk", tenant, scope);
                 ResultSet rs = st.executeQuery()) {
                rs.next();
                status = rs.getLong(1);
            }
            for (long n = 1; n <= MARKS.get(Selector.WORKSTREAM); n++) {
                execute(c, "INSERT INTO worklist.workstream "
                    + "(tenant_id, scope_id, number, token, description, is_default, updated_at) "
                    + "VALUES (?::uuid, ?, ?, ?, 'planted', ?, now())",
                    tenant, scope, n, "ws-" + n, n == 1);
            }
            for (long n = 1; n <= MARKS.get(Selector.ITEM); n++) {
                execute(c, "INSERT INTO worklist.item (tenant_id, scope_id, title, number, "
                    + "status_pk, workstream_number, changed_at) "
                    + "VALUES (?::uuid, ?, 't', ?, ?, 1, now())",
                    tenant, scope, n, status);
            }
            for (long n = 1; n <= MARKS.get(Selector.ITERATION); n++) {
                execute(c, "INSERT INTO worklist.iteration "
                    + "(id, tenant_id, scope_id, number, title, motto, description, updated_at) "
                    + "VALUES (gen_random_uuid(), ?::uuid, ?, ?, 't', 'm', 'd', now())",
                    tenant, scope, n);
            }
            for (long n = 1; n <= MARKS.get(Selector.MILESTONE); n++) {
                execute(c, "INSERT INTO worklist.milestone "
                    + "(id, tenant_id, scope_id, number, title, kind, status, updated_at) "
                    + "VALUES (gen_random_uuid(), ?::uuid, ?, ?, 't', 'milestone', 'planned', "
                    + "now())",
                    tenant, scope, n);
            }
        }
    }

    // ------------------------------------------------------------------
    // Reading it back as the service.
    // ------------------------------------------------------------------

    /** The registry's allocation, as the runtime role: the counter of (scope, view), plus one. */
    private static long allocateAsService(String url, UUID scope, String view)
            throws SQLException {
        try (Connection c = asService(url);
             PreparedStatement st = prepare(c, "UPDATE worklist.number_space "
                 + "SET high_water_mark = high_water_mark + 1 "
                 + "WHERE scope_id = ? AND view = ? RETURNING high_water_mark", scope, view);
             ResultSet rs = st.executeQuery()) {
            assertThat(rs.next())
                .as("the scope has a counter for %s", view)
                .isTrue();
            long next = rs.getLong(1);
            c.rollback();
            return next;
        }
    }

    /** Each counter's view, mapped to the token of the selector it names. */
    private static Map<String, String> keysOf(Connection c, UUID scope) throws SQLException {
        Map<String, String> keys = new LinkedHashMap<>();
        try (PreparedStatement st = prepare(c, "SELECT n.view, s.token "
                + "FROM worklist.number_space n JOIN worklist.selector s "
                + "ON s.tenant_id = n.tenant_id AND s.pk = n.selector_pk "
                + "WHERE n.scope_id = ?", scope);
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                keys.put(rs.getString(1), rs.getString(2));
            }
        }
        return keys;
    }

    /** The runtime role with the tenant bound, as the service runs; autocommit off. */
    private static Connection asService(String url) throws SQLException {
        Connection c = DriverManager.getConnection(url,
            SubstrateDatabaseResource.SERVICE_ROLE, SubstrateDatabaseResource.SERVICE_PASSWORD);
        c.setAutoCommit(false);
        execute(c, "SELECT set_config('app.tenant_id', ?, false)", tenant);
        return c;
    }

    // ------------------------------------------------------------------
    // The harness.
    // ------------------------------------------------------------------

    private static Map<String, Long> marks() {
        Map<String, Long> marks = new LinkedHashMap<>();
        marks.put(Selector.ITEM, 7L);
        marks.put(Selector.ITERATION, 3L);
        marks.put(Selector.MILESTONE, 5L);
        marks.put(Selector.WORKSTREAM, 4L);
        return marks;
    }

    /** The real chain, to its end. */
    private static void migrate(String url) {
        var configuration = Flyway.configure()
            .dataSource(url, MIGRATOR, MIGRATOR_PASSWORD)
            .schemas("worklist")
            .defaultSchema("worklist")
            .createSchemas(true)
            .locations("classpath:db/migration")
            .callbacks(new TenantMigrationCallback());
        configuration.load().migrate();
    }

    /** A database of this case's own: each case starts from nothing. */
    private static String freshDatabase(String name) throws SQLException {
        asSuperuser(postgres.jdbcUrl(), "DROP DATABASE IF EXISTS " + name,
            "CREATE DATABASE " + name,
            "GRANT CREATE ON DATABASE " + name + " TO " + MIGRATOR);
        return postgres.jdbcUrl().replace("/kumbuka?", "/" + name + "?");
    }

    private static void asSuperuser(String url, String... statements) throws SQLException {
        try (Connection c = DriverManager.getConnection(url,
                postgres.username(), postgres.password());
             Statement s = c.createStatement()) {
            for (String statement : statements) {
                s.execute(statement);
            }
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
