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
 * The phase of an item and of a status as the store line holds them (REA-0011
 * D11, TAR-0002 B2, B3): every item is in one of the four phases, an item
 * inserted without one is open and never a draft, and every status is bound
 * to the phase its predicates project.
 *
 * <h2>Why the service is not booted</h2>
 *
 * The question is what the store line itself holds, so the store is built by
 * the real migration chain with Flyway against a database of this class's
 * own, and rows are planted as a writer naming only the older columns plants
 * them.
 *
 * <h2>What this case was</h2>
 *
 * It was the probe of the data migration of the line of wave B that
 * introduced the phase, which placed the items a store held before it by
 * their status. The store line
 * that replaced that line starts on an empty schema and migrates no data
 * (REA-0019 section 4), so no migration places an item any more; what that
 * migration
 * made true -- the four phases, the default of the column, the generated
 * phase of a status -- the line carries from its first version, and that is
 * what this case probes now.
 *
 * <p>The red probe: with {@code ck_item_phase} widened to a fifth phase,
 * {@link #the_phase_of_an_item_is_one_of_four_and_an_item_planted_without_one_is_open}
 * fails on the planted fifth.
 */
class ItemPhaseMigrationIT {

    private static final String MIGRATOR = "phase_migrator";
    private static final String MIGRATOR_PASSWORD = "test-only-phase-password";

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

    @Test
    void the_phase_of_an_item_is_one_of_four_and_an_item_planted_without_one_is_open()
            throws SQLException {
        String url = freshDatabase("phase_items");
        migrate(url);
        UUID scope = UUID.randomUUID();
        plantScope(url, scope);

        assertThat(itemPhases(url, scope))
            .as("an item planted without a phase is open whatever its status answers, and "
                + "none is a draft: a draft is made by create alone (REA-0011 D12)")
            .containsExactlyInAnyOrderEntriesOf(Map.of(
                "an open item", "open",
                "an item in progress", "open",
                "a done item", "open",
                "a dropped item", "open"));
        assertThatThrownBy(() -> asSuperuser(url, "UPDATE worklist.item SET phase = 'parked' "
                + "WHERE scope_id = '" + scope + "'"))
            .as("a phase outside the four is refused by the store")
            .isInstanceOf(SQLException.class)
            .hasMessageContaining("ck_item_phase");
    }

    @Test
    void every_status_is_bound_to_the_phase_its_predicates_project() throws SQLException {
        String url = freshDatabase("phase_statuses");
        migrate(url);
        UUID scope = UUID.randomUUID();
        plantScope(url, scope);

        assertThat(statusPhases(url, scope))
            .as("closed binds the phase closed, in_progress the phase in progress, every "
                + "other status the phase open (TAR-0002 B2, B3)")
            .containsExactlyInAnyOrderEntriesOf(Map.of(
                "open", "open", "in_progress", "in_progress", "done", "closed",
                "dropped", "closed"));
    }

    /**
     * Inserts that name neither column store an item in the phase open and a
     * status bound by its predicates: the default of the column and the
     * generated phase of a status.
     */
    @Test
    void inserts_naming_no_phase_store_an_open_item_and_a_bound_status()
            throws SQLException {
        String url = freshDatabase("phase_previous_image");
        migrate(url);
        UUID scope = UUID.randomUUID();
        plantScope(url, scope);

        assertThat(itemPhases(url, scope).values())
            .as("an insert without the phase stores the column's default")
            .containsOnly("open");
        assertThat(statusPhases(url, scope))
            .containsEntry("done", "closed")
            .containsEntry("in_progress", "in_progress");
    }

    // ------------------------------------------------------------------
    // The store as the previous image writes it.
    // ------------------------------------------------------------------

    /**
     * A scope with its selectors, a default workstream, four statuses and one
     * item in each, every statement naming neither phase column. Written as
     * the superuser, which no policy binds.
     */
    private static void plantScope(String url, UUID scope) throws SQLException {
        try (Connection c = DriverManager.getConnection(url,
                postgres.username(), postgres.password())) {
            for (String view : Selector.VIEWS) {
                execute(c, "INSERT INTO worklist.selector (tenant_id, scope_id, token) "
                    + "VALUES (?::uuid, ?, ?)", tenant, scope, view);
            }
            execute(c, "INSERT INTO worklist.workstream "
                + "(tenant_id, scope_id, number, token, description, is_default, updated_at) "
                + "VALUES (?::uuid, ?, 1, 'default', 'planted', true, now())", tenant, scope);
            Map<String, Long> statuses = new LinkedHashMap<>();
            statuses.put("open", status(c, scope, "open", 1, true, false, false, false));
            statuses.put("in_progress",
                status(c, scope, "in_progress", 2, true, true, false, false));
            statuses.put("done", status(c, scope, "done", 3, false, false, true, true));
            statuses.put("dropped", status(c, scope, "dropped", 4, false, false, true, false));
            item(c, scope, 1, "an open item", statuses.get("open"));
            item(c, scope, 2, "an item in progress", statuses.get("in_progress"));
            item(c, scope, 3, "a done item", statuses.get("done"));
            item(c, scope, 4, "a dropped item", statuses.get("dropped"));
        }
    }

    private static long status(Connection c, UUID scope, String name, int rank,
                               boolean actionable, boolean inProgress, boolean closed,
                               boolean successful) throws SQLException {
        try (PreparedStatement st = prepare(c, "INSERT INTO worklist.item_status "
                + "(tenant_id, scope_id, name, rank, actionable, in_progress, closed, successful) "
                + "VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?) RETURNING pk",
                tenant, scope, name, rank, actionable, inProgress, closed, successful);
             ResultSet rs = st.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void item(Connection c, UUID scope, long number, String title, long status)
            throws SQLException {
        execute(c, "INSERT INTO worklist.item (tenant_id, scope_id, title, number, status_pk, "
            + "workstream_number, changed_at) VALUES (?::uuid, ?, ?, ?, ?, 1, now())",
            tenant, scope, title, number, status);
    }

    // ------------------------------------------------------------------
    // Reading it back.
    // ------------------------------------------------------------------

    private static Map<String, String> itemPhases(String url, UUID scope) throws SQLException {
        return pairs(url, "SELECT title, phase FROM worklist.item WHERE scope_id = ?", scope);
    }

    private static Map<String, String> statusPhases(String url, UUID scope) throws SQLException {
        return pairs(url, "SELECT name, phase FROM worklist.item_status WHERE scope_id = ?",
            scope);
    }

    /** Two columns of a query as a map, read under the runtime role with the tenant bound. */
    private static Map<String, String> pairs(String url, String sql, UUID scope)
            throws SQLException {
        Map<String, String> pairs = new LinkedHashMap<>();
        try (Connection c = DriverManager.getConnection(url,
                SubstrateDatabaseResource.SERVICE_ROLE, SubstrateDatabaseResource.SERVICE_PASSWORD)) {
            c.setAutoCommit(false);
            execute(c, "SELECT set_config('app.tenant_id', ?, false)", tenant);
            try (PreparedStatement st = prepare(c, sql, scope);
                 ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    pairs.put(rs.getString(1), rs.getString(2));
                }
            }
            c.rollback();
        }
        return pairs;
    }

    // ------------------------------------------------------------------
    // The harness.
    // ------------------------------------------------------------------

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
