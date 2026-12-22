/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.tenancy.MigrationHarness;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V6 of the store line, the acts on the schemas of item types and the
 * provenance of an act on an item, is additive: applied to a store that
 * carries V5 and holds rows in {@code item_act} and {@code
 * type_schema_version}, it runs, every row stays as it was in every column it
 * had, an existing act carries no owner, no permission and no authentication
 * level, an existing version is no seed, and the table of the acts on a
 * schema starts empty.
 *
 * <h2>Why the service is not booted</h2>
 *
 * The question is what the migration does to a store that holds rows, so the
 * store is built by the real migration chain with Flyway against a database of
 * this class's own, to V5, the rows are planted as the image before V6 writes
 * them, and the chain is then run to its end.
 *
 * <p>The red probe: a V6 that drops or renames a column of {@code item_act} or
 * {@code type_schema_version}, or adds a NOT NULL column without a default,
 * fails here, at the migration or at the comparison of the rows.
 */
class SchemaActMigrationIT {

    private static final String MIGRATOR = "schema_act_migrator";
    private static final String MIGRATOR_PASSWORD = "test-only-schema-act-password";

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
    void v6_runs_on_a_store_of_v5_with_rows_and_keeps_every_row() throws SQLException {
        String url = freshDatabase("schema_act_v5");
        migrate(url, "5");
        UUID scope = UUID.randomUUID();
        plant(url, scope);
        List<String> actsBefore = rows(url, "SELECT to_jsonb(a)::text FROM worklist.item_act a "
            + "WHERE scope_id = ? ORDER BY id", scope);
        List<String> versionsBefore = rows(url, "SELECT to_jsonb(v)::text "
            + "FROM worklist.type_schema_version v WHERE scope_id = ? ORDER BY id", scope);
        assertThat(actsBefore).as("the store of V5 holds an act").hasSize(1);
        assertThat(versionsBefore).as("and a version").hasSize(1);

        migrate(url, "latest");

        assertThat(rows(url, "SELECT max(version::int)::text FROM "
            + "worklist.flyway_schema_history WHERE success AND version IS NOT NULL", null))
            .as("the chain ran to V6").containsExactly("6");
        assertThat(rows(url, "SELECT (to_jsonb(a) - 'actor_owner_subject' - 'permission' "
                + "- 'authentication_level')::text FROM worklist.item_act a "
                + "WHERE scope_id = ? ORDER BY id", scope))
            .as("every act stays as it was in every column it had")
            .isEqualTo(actsBefore);
        assertThat(rows(url, "SELECT coalesce(actor_owner_subject, '-') || ' ' "
                + "|| coalesce(permission, '-') || ' ' || coalesce(authentication_level, '-') "
                + "FROM worklist.item_act WHERE scope_id = ?", scope))
            .as("an act written before V6 names no owner, no permission and no level")
            .containsExactly("- - -");
        assertThat(rows(url, "SELECT (to_jsonb(v) - 'seed')::text "
                + "FROM worklist.type_schema_version v WHERE scope_id = ? ORDER BY id", scope))
            .as("every version stays as it was in every column it had")
            .isEqualTo(versionsBefore);
        assertThat(rows(url, "SELECT seed::text FROM worklist.type_schema_version "
                + "WHERE scope_id = ?", scope))
            .as("a version written before V6 is no seed").containsExactly("false");
        assertThat(rows(url, "SELECT count(*)::text FROM worklist.item_type_act "
                + "WHERE scope_id = ?", scope))
            .as("and the acts on a schema start empty").containsExactly("0");
    }

    // ------------------------------------------------------------------
    // The store as the image before V6 writes it.
    // ------------------------------------------------------------------

    /**
     * A scope with its selectors, a default workstream, a status, an item type
     * with a version in force, and an open item of it with its first act.
     * Written as the superuser, which no policy binds, naming only the columns
     * V5 knows.
     */
    private static void plant(String url, UUID scope) throws SQLException {
        try (Connection c = DriverManager.getConnection(url,
                postgres.username(), postgres.password())) {
            for (String view : Selector.VIEWS) {
                execute(c, "INSERT INTO worklist.selector (tenant_id, scope_id, token) "
                    + "VALUES (?::uuid, ?, ?)", tenant, scope, view);
            }
            execute(c, "INSERT INTO worklist.workstream "
                + "(tenant_id, scope_id, number, token, description, is_default, updated_at) "
                + "VALUES (?::uuid, ?, 1, 'default', 'planted', true, now())", tenant, scope);
            long status = returning(c, "INSERT INTO worklist.item_status (tenant_id, scope_id, "
                + "name, rank, actionable, in_progress, closed, successful) "
                + "VALUES (?::uuid, ?, 'open', 1, true, false, false, false) RETURNING pk",
                tenant, scope);
            long type = returning(c, "INSERT INTO worklist.item_type (tenant_id, scope_id, name, "
                + "created_at) VALUES (?::uuid, ?, 'planted', now()) RETURNING id", tenant, scope);
            long version = returning(c, "INSERT INTO worklist.type_schema_version (tenant_id, "
                + "scope_id, item_type_id, version, state, activated_at, created_at) "
                + "VALUES (?::uuid, ?, ?, 1, 'active', now(), now()) RETURNING id",
                tenant, scope, type);
            execute(c, "INSERT INTO worklist.item (tenant_id, scope_id, title, number, status_pk, "
                + "workstream_number, changed_at, phase, item_type_id, type_schema_version_id) "
                + "VALUES (?::uuid, ?, 'a planted item', 1, ?, 1, now(), 'open', ?, ?)",
                tenant, scope, status, type, version);
            execute(c, "INSERT INTO worklist.item_act (tenant_id, scope_id, item_id, kind, "
                + "actor_subject, path, at) SELECT tenant_id, scope_id, id, 'submit', "
                + "'planter', 'interface', now() FROM worklist.item WHERE scope_id = ?", scope);
        }
    }

    // ------------------------------------------------------------------
    // The harness.
    // ------------------------------------------------------------------

    /** The real chain, to the version given or to its end ({@code latest}). */
    private static void migrate(String url, String target) {
        var configuration = Flyway.configure()
            .dataSource(url, MIGRATOR, MIGRATOR_PASSWORD)
            .schemas("worklist")
            .defaultSchema("worklist")
            .createSchemas(true)
            .locations("classpath:db/migration")
            .target(target)
            .callbacks(new TenantMigrationCallback());
        configuration.load().migrate();
    }

    /** A database of this case's own. */
    private static String freshDatabase(String name) throws SQLException {
        asSuperuser(postgres.jdbcUrl(), "DROP DATABASE IF EXISTS " + name,
            "CREATE DATABASE " + name,
            "GRANT CREATE ON DATABASE " + name + " TO " + MIGRATOR);
        return postgres.jdbcUrl().replace("/kumbuka?", "/" + name + "?");
    }

    /** The first column of every row a query answers, read as the superuser. */
    private static List<String> rows(String url, String sql, UUID scope) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection c = DriverManager.getConnection(url,
                postgres.username(), postgres.password());
             PreparedStatement st = scope == null ? prepare(c, sql) : prepare(c, sql, scope);
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                rows.add(rs.getString(1));
            }
        }
        return rows;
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

    private static long returning(Connection c, String sql, Object... values)
            throws SQLException {
        try (PreparedStatement st = prepare(c, sql, values); ResultSet rs = st.executeQuery()) {
            rs.next();
            return rs.getLong(1);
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
