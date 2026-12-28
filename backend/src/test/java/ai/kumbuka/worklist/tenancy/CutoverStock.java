/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import org.flywaydb.core.Flyway;
import org.postgresql.util.PSQLException;
import org.postgresql.util.PSQLWarning;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * The stock the cut-over probes plant in the previous line, and the way they
 * build the databases, run the scripts of {@code migration/} and look at what
 * the scripts leave.
 *
 * <h2>The previous line</h2>
 *
 * The 35 migrations of 0.16.0 lie byte for byte under
 * {@value #LEGACY_LINE_RESOURCES} of the test class path (its README names the
 * source). {@link #legacyLine} applies them with Flyway as 0.16.0 applied
 * them: into the schema {@code worklist}, which Flyway creates, under the
 * migrator {@value #MIGRATOR} with {@code CREATEROLE} and without {@code
 * SUPERUSER} and {@code BYPASSRLS}, with {@link TenantMigrationCallback}
 * binding the configured tenant before every migration.
 *
 * <h2>The stock</h2>
 *
 * {@link #stage} writes one scope of one tenant as the migrator with the
 * tenant bound, never as the superuser: row level security is forced on every
 * table of the line, so a row of the wrong tenant is refused at the write. A
 * probe stages two tenants with two scopes each ({@link #stageAll}). Every
 * value is written here; the probes compare what the scripts leave with what
 * stood before, and expect nothing read from a script.
 *
 * <p>The stock is built in layers so that the cut of a later piece of work
 * can add cases without rebuilding it: {@link #stageBeforeV35} writes
 * everything the line knows up to V34, and {@link #stage} adds the cancelled
 * edges of V35 on top, and the cases of the copy ({@link #stageCopyCases}).
 * A further case is one more call in {@link #stage}. {@link #stageAll} adds
 * to each scope with items the cases of the correction of the copy ({@link
 * #stageCorrectionCases}), and to each tenant a third scope that declares
 * attributes and holds no item ({@link #stageDeclarationsOnly}) and a fourth
 * whose attribute type is a choice ({@link #stageChoiceType}); the stock of
 * a service probe ({@link CutoverStoreResource}) is {@link #stage} alone.
 *
 * <h2>The names of the scopes</h2>
 *
 * The copy takes the name of every scope from a file (D15), which the
 * platform's scope directory gives in a cut-over. Here {@link #SCOPES} names
 * each scope {@link #stageAll} plants, and {@link #scopes} writes the file
 * from it into the database container.
 *
 * <h2>The scripts</h2>
 *
 * {@link #outcome} reads a script from {@code migration/} of the repository,
 * as it is run with psql, and runs it through one JDBC statement with its own
 * BEGIN and COMMIT; a missing file stops the probe instead of passing it. A
 * refusal is answered as its message. The copy uses psql's meta-commands, so
 * {@link #copy} runs it with psql itself, inside the database container, as
 * the migrator; {@link #report} and {@link #error} read what psql wrote.
 *
 * <h2>Reading</h2>
 *
 * {@link #catalogue} reads the catalogue, which holds no content.
 * {@link #digests} and {@link #rowsOfOtherTenant} read the stock as the
 * migrator with one tenant bound at a time, so every read of content goes
 * through the policies of the line.
 */
public final class CutoverStock {

    /** The migration line of 0.16.0, on the test class path. */
    public static final String LEGACY_LINE_RESOURCES = "db/legacy-line/migration/";

    static final String LEGACY_LINE = "classpath:db/legacy-line/migration";
    static final String NEW_LINE = "classpath:db/migration";

    static final String MIGRATOR = "kumbuka_worklist_migrator";
    static final String MIGRATOR_PASSWORD = "test-only-cutover-migrator";

    /** The runtime role, with the placeholder password V2 of the previous line gives it. */
    static final String RUNTIME = "kumbuka_worklist";
    static final String RUNTIME_PASSWORD = "change-me-kumbuka-worklist";

    static final String RENAME = "cutover-rename.sql";
    static final String REVERSE = "cutover-rename-reverse.sql";
    static final String COPY = "cutover-copy.sql";

    /** What {@link #outcome} answers for a script that ran to its end. */
    static final String NOT_REFUSED = "not refused: the script ran";

    static final String OLD_SCHEMA = "worklist";
    static final String LEGACY = "worklist_legacy";

    /** The schema of the two tables of the cut-over, beside the renamed stock. */
    static final String CUTOVER = "worklist_cutover";

    static final UUID TENANT_A = UUID.fromString("0000000a-0000-4000-8000-00000000000a");
    static final UUID SCOPE_A1 = UUID.fromString("0000000a-0000-4000-8000-0000000000a1");
    static final UUID SCOPE_A2 = UUID.fromString("0000000a-0000-4000-8000-0000000000a2");
    static final UUID TENANT_B = UUID.fromString("0000000b-0000-4000-8000-00000000000b");
    static final UUID SCOPE_B1 = UUID.fromString("0000000b-0000-4000-8000-0000000000b1");
    static final UUID SCOPE_B2 = UUID.fromString("0000000b-0000-4000-8000-0000000000b2");

    /** Per tenant a third scope that declares attributes and holds no item. */
    static final UUID SCOPE_A3 = UUID.fromString("0000000a-0000-4000-8000-0000000000a3");
    static final UUID SCOPE_B3 = UUID.fromString("0000000b-0000-4000-8000-0000000000b3");

    /** Per tenant a fourth scope, whose attribute type is a choice. */
    static final UUID SCOPE_A4 = UUID.fromString("0000000a-0000-4000-8000-0000000000a4");
    static final UUID SCOPE_B4 = UUID.fromString("0000000b-0000-4000-8000-0000000000b4");

    /** A scope of the stock, its tenant and the name the platform gives it. */
    record StockScope(UUID tenant, UUID scope, String name) {
    }

    /** Every scope {@link #stageAll} plants, with its name. */
    static final List<StockScope> SCOPES = List.of(
        new StockScope(TENANT_A, SCOPE_A1, "scope-a1"),
        new StockScope(TENANT_A, SCOPE_A2, "scope-a2"),
        new StockScope(TENANT_A, SCOPE_A3, "scope-a3"),
        new StockScope(TENANT_A, SCOPE_A4, "scope-a4"),
        new StockScope(TENANT_B, SCOPE_B1, "scope-b1"),
        new StockScope(TENANT_B, SCOPE_B2, "scope-b2"),
        new StockScope(TENANT_B, SCOPE_B3, "scope-b3"),
        new StockScope(TENANT_B, SCOPE_B4, "scope-b4"));

    private CutoverStock() {
    }

    // -----------------------------------------------------------------------
    // Databases.
    // -----------------------------------------------------------------------

    /** The migrator of every database of the harness; roles are cluster-wide. */
    static void createMigrator(MigrationHarness harness) throws SQLException {
        asAdmin(harness, harness.jdbcUrl(), "CREATE ROLE " + MIGRATOR + " LOGIN CREATEROLE "
            + "NOSUPERUSER NOBYPASSRLS PASSWORD '" + MIGRATOR_PASSWORD + "'");
    }

    /** An empty database of its own, on which the migrator may create a schema. */
    static String freshDatabase(MigrationHarness harness, String name) throws SQLException {
        asAdmin(harness, harness.jdbcUrl(), "DROP DATABASE IF EXISTS " + name,
            "CREATE DATABASE " + name, "GRANT CREATE ON DATABASE " + name + " TO " + MIGRATOR);
        return harness.jdbcUrl().replace("/kumbuka?", "/" + name + "?");
    }

    /**
     * A database of its own with the previous line applied, to {@code target}
     * or, where it is null, to its end at V35; further locations add their
     * migrations to the run.
     */
    static String legacyLine(MigrationHarness harness, String name, String target,
                             String... moreLocations) throws SQLException {
        String url = freshDatabase(harness, name);
        List<String> locations = new ArrayList<>(List.of(LEGACY_LINE));
        locations.addAll(List.of(moreLocations));
        migrate(url, locations, target);
        return url;
    }

    /** The store line, V1 to its latest version, into the empty schema worklist. */
    static void newLine(String url) {
        migrate(url, List.of(NEW_LINE), null);
    }

    /**
     * The store line into the empty schema worklist, to {@code target} or,
     * where it is null, to its latest version; further locations add their
     * migrations to the run.
     */
    static void newLine(String url, String target, String... moreLocations) {
        List<String> locations = new ArrayList<>(List.of(NEW_LINE));
        locations.addAll(List.of(moreLocations));
        migrate(url, locations, target);
    }

    /**
     * The previous line, V1 to V35, into the schema worklist of a database
     * another harness set up, under its migrator.
     */
    static void legacyLine(String url, String migrator, String password) {
        migrate(url, migrator, password, List.of(LEGACY_LINE), null);
    }

    private static void migrate(String url, List<String> locations, String target) {
        migrate(url, MIGRATOR, MIGRATOR_PASSWORD, locations, target);
    }

    private static void migrate(String url, String migrator, String password,
                                List<String> locations, String target) {
        var configuration = Flyway.configure()
            .dataSource(url, migrator, password)
            .schemas(OLD_SCHEMA)
            .defaultSchema(OLD_SCHEMA)
            .createSchemas(true)
            .locations(locations.toArray(String[]::new))
            .callbacks(new TenantMigrationCallback());
        if (target != null) {
            configuration = configuration.target(target);
        }
        configuration.load().migrate();
    }

    static Connection asAdmin(MigrationHarness harness, String url) throws SQLException {
        return DriverManager.getConnection(url, harness.username(), harness.password());
    }

    static void asAdmin(MigrationHarness harness, String url, String... statements)
            throws SQLException {
        try (Connection c = asAdmin(harness, url)) {
            for (String statement : statements) {
                exec(c, statement);
            }
        }
    }

    static Connection asMigrator(String url) throws SQLException {
        return DriverManager.getConnection(url, MIGRATOR, MIGRATOR_PASSWORD);
    }

    static Connection asRuntime(String url) throws SQLException {
        return DriverManager.getConnection(url, RUNTIME, RUNTIME_PASSWORD);
    }

    // -----------------------------------------------------------------------
    // The scripts.
    // -----------------------------------------------------------------------

    /**
     * Runs a script of migration/ and answers {@link #NOT_REFUSED}, or the
     * message it was refused with. A refused script leaves its transaction
     * aborted; it is rolled back here, so the connection serves the next case.
     */
    static String outcome(Connection c, String script) throws SQLException {
        String sql = read(script);
        try (Statement s = c.createStatement()) {
            // The script runs as psql runs it: no JDBC escape is rewritten.
            s.setEscapeProcessing(false);
            s.execute(sql);
            return NOT_REFUSED;
        } catch (SQLException refused) {
            exec(c, "ROLLBACK");
            return messageOf(refused);
        }
    }

    /**
     * Runs one statement and answers {@link #NOT_REFUSED} or the message it
     * was refused with; for the statements a role may or may not make.
     */
    static String attempt(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
            return NOT_REFUSED;
        } catch (SQLException refused) {
            if (!c.getAutoCommit()) {
                c.rollback();
            }
            return messageOf(refused);
        }
    }

    /**
     * Runs one statement and answers {@link #NOT_REFUSED} or the SQLSTATE it
     * was refused with; for the cases where the class of the refusal is the
     * observation.
     */
    static String refusalState(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
            return NOT_REFUSED;
        } catch (SQLException refused) {
            if (!c.getAutoCommit()) {
                c.rollback();
            }
            return String.valueOf(refused.getSQLState());
        }
    }

    /**
     * Runs a script of migration/ like {@link #outcome} and answers the
     * messages it raised as notices, in their order; a refusal stops the
     * probe, since a refused script has no notice of its end to show.
     */
    static List<String> notices(Connection c, String script) throws SQLException {
        String sql = read(script);
        List<String> notices = new ArrayList<>();
        try (Statement s = c.createStatement()) {
            s.setEscapeProcessing(false);
            s.execute(sql);
            for (SQLWarning w = s.getWarnings(); w != null; w = w.getNextWarning()) {
                notices.add(w instanceof PSQLWarning server && server.getServerErrorMessage() != null
                    ? String.valueOf(server.getServerErrorMessage().getMessage())
                    : String.valueOf(w.getMessage()));
            }
        }
        return notices;
    }

    /**
     * Runs the copy of migration/ with psql inside the database container,
     * against the database {@code database}, as the migrator, with the given
     * {@code -v} variables; as the copy is run in a cut-over.
     */
    static MigrationHarness.Psql copy(MigrationHarness harness, String database,
                                      String... variables) {
        try {
            return harness.psql(database, MIGRATOR, MIGRATOR_PASSWORD, read(COPY), variables);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * The file of the scope names of {@link #SCOPES}, as the copy reads it:
     * one line per scope, tenant_id, scope_id and name separated by a tab.
     */
    static String scopesFile(List<StockScope> scopes) {
        StringBuilder file = new StringBuilder();
        for (StockScope scope : scopes) {
            file.append(scope.tenant()).append('\t').append(scope.scope()).append('\t')
                .append(scope.name()).append('\n');
        }
        return file.toString();
    }

    /**
     * Writes the file of the scope names of the whole stock into the database
     * container and answers the psql variable that names it.
     */
    static String scopes(MigrationHarness harness) {
        return "scopes=" + harness.file(scopesFile(SCOPES));
    }

    /**
     * The lines of the report of the copy in what psql wrote to its standard
     * output: every line that begins with the field {@code cutover copy}, its
     * fields split at the tab.
     */
    static List<List<String>> report(String stdout) {
        return stdout.lines()
            .filter(line -> line.startsWith("cutover copy\t"))
            .map(line -> List.of(line.split("\t", -1)))
            .toList();
    }

    /** The message of the first ERROR psql wrote to its standard error, without its prefix. */
    static String error(String stderr) {
        return stderr.lines()
            .filter(line -> line.contains("ERROR:  "))
            .map(line -> line.substring(line.indexOf("ERROR:  ") + "ERROR:  ".length()))
            .findFirst()
            .orElse("no error: " + stderr);
    }

    /** The primary message the server raised, without the context PgJDBC appends. */
    private static String messageOf(SQLException refused) {
        if (refused instanceof PSQLException server && server.getServerErrorMessage() != null) {
            return String.valueOf(server.getServerErrorMessage().getMessage());
        }
        return String.valueOf(refused.getMessage());
    }

    /** A script of migration/, as it is run with psql. */
    static String script(String script) {
        return read(script);
    }

    private static String read(String script) {
        Path file = Path.of("..", "migration", script);
        if (!Files.isRegularFile(file)) {
            throw new IllegalStateException("the script " + file.toAbsolutePath()
                + " is not there; the probe runs the file that is run with psql");
        }
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // -----------------------------------------------------------------------
    // Snapshots.
    // -----------------------------------------------------------------------

    /**
     * What the catalogue says about a schema: its owner and privileges, every
     * relation with its owner, security and privileges, every column,
     * constraint, index, policy, trigger and function. One fact per line.
     */
    static List<String> catalogue(Connection c, String schema) throws SQLException {
        List<String> facts = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("""
                SELECT f FROM (
                  SELECT 'schema owner=' || pg_get_userbyid(n.nspowner)
                         || ' acl=' || coalesce(n.nspacl::text, '') AS f
                    FROM pg_namespace n WHERE n.nspname = ?1
                  UNION ALL
                  SELECT 'relation ' || cl.relname || ' kind=' || cl.relkind::text
                         || ' owner=' || pg_get_userbyid(cl.relowner)
                         || ' rls=' || cl.relrowsecurity || ' force=' || cl.relforcerowsecurity
                         || ' acl=' || coalesce(cl.relacl::text, '')
                    FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace
                   WHERE n.nspname = ?1
                  UNION ALL
                  SELECT 'column ' || cl.relname || '.' || a.attname || ' '
                         || format_type(a.atttypid, a.atttypmod) || ' notnull=' || a.attnotnull
                         || ' default=' || coalesce(pg_get_expr(d.adbin, d.adrelid), '')
                         || ' identity=' || a.attidentity::text
                         || ' generated=' || a.attgenerated::text
                         || ' acl=' || coalesce(a.attacl::text, '')
                    FROM pg_attribute a JOIN pg_class cl ON cl.oid = a.attrelid
                    JOIN pg_namespace n ON n.oid = cl.relnamespace
                    LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
                   WHERE n.nspname = ?1 AND a.attnum > 0 AND NOT a.attisdropped
                  UNION ALL
                  SELECT 'constraint ' || cl.relname || ' ' || k.conname || ' '
                         || pg_get_constraintdef(k.oid)
                    FROM pg_constraint k JOIN pg_class cl ON cl.oid = k.conrelid
                    JOIN pg_namespace n ON n.oid = cl.relnamespace
                   WHERE n.nspname = ?1
                  UNION ALL
                  SELECT 'index ' || pg_get_indexdef(i.indexrelid)
                    FROM pg_index i JOIN pg_class cl ON cl.oid = i.indrelid
                    JOIN pg_namespace n ON n.oid = cl.relnamespace
                   WHERE n.nspname = ?1
                  UNION ALL
                  SELECT 'policy ' || p.tablename || ' ' || p.policyname || ' '
                         || p.permissive || ' ' || p.cmd || ' '
                         || coalesce(p.qual, '') || ' ' || coalesce(p.with_check, '')
                         || ' ' || p.roles::text
                    FROM pg_policies p WHERE p.schemaname = ?1
                  UNION ALL
                  SELECT 'trigger ' || cl.relname || ' ' || t.tgname || ' ' || t.tgenabled::text
                         || ' ' || pg_get_triggerdef(t.oid)
                    FROM pg_trigger t JOIN pg_class cl ON cl.oid = t.tgrelid
                    JOIN pg_namespace n ON n.oid = cl.relnamespace
                   WHERE n.nspname = ?1 AND NOT t.tgisinternal
                  UNION ALL
                  SELECT 'function ' || p.proname || '(' || pg_get_function_identity_arguments(p.oid)
                         || ') owner=' || pg_get_userbyid(p.proowner)
                         || ' security_definer=' || p.prosecdef
                         || ' acl=' || coalesce(p.proacl::text, '') || ' ' || p.prosrc
                    FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                   WHERE n.nspname = ?1
                ) facts
                ORDER BY f
                """.replace("?1", "?"))) {
            for (int i = 1; i <= 8; i++) {
                st.setString(i, schema);
            }
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    facts.add(rs.getString(1));
                }
            }
        }
        return facts;
    }

    /** The facts of a catalogue of worklist_legacy, as they read under the name worklist. */
    static List<String> underOldName(List<String> facts) {
        return facts.stream().map(fact -> fact.replace(LEGACY + ".", OLD_SCHEMA + ".")).toList();
    }

    /**
     * A digest of every table of the stock in a schema: per table with a
     * column tenant_id one entry per tenant, read as the migrator with that
     * tenant bound; the history of Flyway, which belongs to no tenant, as the
     * migrator with none.
     */
    static Map<String, String> digests(String url, String schema) throws SQLException {
        Map<String, String> digests = new TreeMap<>();
        try (Connection c = asMigrator(url)) {
            for (String table : stockTables(c, schema)) {
                String digest = "SELECT count(*) || ':' || coalesce(md5(string_agg(t::text, '|' "
                    + "ORDER BY t::text)), '') FROM " + schema + "." + table + " t";
                if (hasTenant(c, schema, table)) {
                    for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
                        bind(c, tenant);
                        digests.put(table + "@" + tenant, scalar(c, digest));
                    }
                } else {
                    unbind(c);
                    digests.put(table, scalar(c, digest));
                }
            }
        }
        return digests;
    }

    /**
     * How many rows of {@code other} a read of every table of the stock
     * answers with {@code bound} bound, and how many of its own; as
     * {@code "<own> own, <other> other"}.
     */
    static String rowsOfOtherTenant(String url, String schema, UUID bound, UUID other)
            throws SQLException {
        long own = 0;
        long foreign = 0;
        try (Connection c = asMigrator(url)) {
            bind(c, bound);
            for (String table : stockTables(c, schema)) {
                if (!hasTenant(c, schema, table)) {
                    continue;
                }
                own += Long.parseLong(scalar(c, "SELECT count(*) FROM " + schema + "." + table
                    + " WHERE tenant_id = '" + bound + "'"));
                foreign += Long.parseLong(scalar(c, "SELECT count(*) FROM " + schema + "." + table
                    + " WHERE tenant_id = '" + other + "'"));
            }
        }
        return own + " own, " + foreign + " other";
    }

    /**
     * The base tables of a schema, by name. The two tables of the cut-over lie
     * in a schema of their own, so every base table of the renamed schema is
     * one of the stock.
     */
    static Set<String> stockTables(Connection c, String schema) throws SQLException {
        Set<String> tables = new TreeSet<>();
        try (PreparedStatement st = c.prepareStatement("""
                SELECT cl.relname FROM pg_class cl
                JOIN pg_namespace n ON n.oid = cl.relnamespace
                WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
                """)) {
            st.setString(1, schema);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    tables.add(rs.getString(1));
                }
            }
        }
        return tables;
    }

    private static boolean hasTenant(Connection c, String schema, String table)
            throws SQLException {
        try (PreparedStatement st = c.prepareStatement("""
                SELECT count(*) FROM pg_attribute a
                JOIN pg_class cl ON cl.oid = a.attrelid
                JOIN pg_namespace n ON n.oid = cl.relnamespace
                WHERE n.nspname = ? AND cl.relname = ? AND a.attname = 'tenant_id'
                  AND NOT a.attisdropped
                """)) {
            st.setString(1, schema);
            st.setString(2, table);
            try (ResultSet rs = st.executeQuery()) {
                rs.next();
                return rs.getLong(1) == 1;
            }
        }
    }

    /** Binds a tenant for the session, as the policies of the line read it. */
    static void bind(Connection c, UUID tenant) throws SQLException {
        try (PreparedStatement st = c.prepareStatement(
                "SELECT set_config('app.tenant_id', ?, false)")) {
            st.setString(1, tenant.toString());
            st.execute();
        }
    }

    /** Takes the binding back: the policies then compare against NULL. */
    static void unbind(Connection c) throws SQLException {
        exec(c, "SELECT set_config('app.tenant_id', '', false)");
    }

    static String scalar(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    static List<String> column(Connection c, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }

    static void exec(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    // -----------------------------------------------------------------------
    // The stock.
    // -----------------------------------------------------------------------

    /**
     * The whole stock: two tenants, two scopes each with items and the cases
     * of the correction of the copy, a third scope each that declares
     * attributes and holds no item, and a fourth whose attribute type is a
     * choice, as the migrator.
     */
    static void stageAll(String url) throws SQLException {
        try (Connection c = asMigrator(url)) {
            stageCorrectionCases(stage(c, TENANT_A, SCOPE_A1, "a1"));
            stageCorrectionCases(stage(c, TENANT_A, SCOPE_A2, "a2"));
            stageDeclarationsOnly(c, TENANT_A, SCOPE_A3);
            stageChoiceType(c, TENANT_A, SCOPE_A4, SCOPE_A3, "a4");
            stageCorrectionCases(stage(c, TENANT_B, SCOPE_B1, "b1"));
            stageCorrectionCases(stage(c, TENANT_B, SCOPE_B2, "b2"));
            stageDeclarationsOnly(c, TENANT_B, SCOPE_B3);
            stageChoiceType(c, TENANT_B, SCOPE_B4, SCOPE_B3, "b4");
        }
    }

    /**
     * Two spent idempotency keys in the first scope with items of each
     * tenant, first seen 40 and 60 hours before they are written; for the
     * count of the keys younger than 24 hours at the rename (D9, D16).
     */
    static void stageAgedKeys(String url) throws SQLException {
        try (Connection c = asMigrator(url)) {
            for (StockScope scope : List.of(SCOPES.get(0), SCOPES.get(4))) {
                bind(c, scope.tenant());
                Legacy l = new Legacy(c, scope.tenant(), scope.scope());
                l.agedIdempotencyKey("aged-40-hours", 40);
                l.agedIdempotencyKey("aged-60-hours", 60);
            }
        }
    }

    /**
     * One scope of one tenant on the line at V35: everything of
     * {@link #stageBeforeV35}, and the cancelled edges of V35 (an ended
     * reference and an ended relation, with who ended them and why).
     */
    static Legacy stage(Connection c, UUID tenant, UUID scope, String tag) throws SQLException {
        Legacy l = stageBeforeV35(c, tenant, scope, tag);
        long ended = l.reference(2, 1, "superseded spec " + tag, "https://example.org/" + tag
            + "/old-spec", "withdrawn");
        l.endReference(ended, "lead-" + tag, "the spec moved");
        l.relation(2, 4, l.relationType("relates"), "withdrawn");
        l.endRelation(2, 4, l.relationType("relates"), "lead-" + tag, "no longer related");
        stageCopyCases(l, tag);
        return l;
    }

    /** A key of the old grammar longer than the 63 characters of control_field.name. */
    private static final String LONG_KEY =
        "an_attribute_key_that_is_longer_than_the_sixty_three_characters_of_a_field";

    /**
     * The cases of the copy, on top of what {@link #stageBeforeV35} wrote in
     * the same scope:
     *
     * <pre>
     *   attributes  type (text); retired (withdrawn, no value); a key of 74
     *               characters, outside the name grammar of control_field.name
     *   options     an option of colour whose name has 201 characters
     *   items       7 draft of type story with values; 8 closed done of type
     *               bug with values: a withdrawn option, a multi-choice list
     *               with a duplicate, a ref in address form, a value of the
     *               long key and a value under a key no definition has;
     *               9 open with a type of blanks only and the long option;
     *               10 in progress with a type of 201 characters and a value
     *               outside the options of colour
     *   numbers     the high-water mark of item raised to 10
     *   settings    an idempotency key spent an hour before it is written
     * </pre>
     *
     * Items 1 to 6 carry no value of type.
     */
    static void stageCopyCases(Legacy l, String tag) throws SQLException {
        String lead = "lead-" + tag;
        long open = l.statusNamed("open");
        long doing = l.statusNamed("doing");
        long done = l.statusNamed("done");
        long summary = l.attributeKeyed("summary");
        long effort = l.attributeKeyed("effort");
        long urgent = l.attributeKeyed("urgent");
        long colour = l.attributeKeyed("colour");
        long labels = l.attributeKeyed("labels");
        long blocker = l.attributeKeyed("blocker_ref");
        long notes = l.attributeKeyed("notes");
        long red = l.optionNamed(colour, "red");
        long green = l.optionNamed(colour, "green");
        long alpha = l.optionNamed(labels, "alpha");
        long beta = l.optionNamed(labels, "beta");

        long type = l.attribute("type", "Type", "text", false, "declared");
        l.attribute("retired", "Retired", "text", false, "withdrawn");
        long longKey = l.attribute(LONG_KEY, "Long", "text", false, "declared");
        long longOption = l.option(colour, "o".repeat(201), 3, "declared");

        l.item(7, "A draft with values of " + tag, "draft", open, 1).creator(lead)
            .attributes("{\"" + type + "\": \"story\", \"" + summary + "\": \"A draft summary of "
                + tag + "\", \"" + colour + "\": \"" + red + "\", \"" + labels + "\": [\"" + beta
                + "\"], \"" + notes + "\": [\"draft note\"]}").insert();
        l.item(8, "A closed item with values of " + tag, "closed", done, 1).creator(lead)
            .closeDate("2026-11-17T10:00:00Z")
            .attributes("{\"" + type + "\": \"bug\", \"" + summary + "\": \"A closed summary of "
                + tag + "\", \"" + effort + "\": 2, \"" + colour + "\": \"" + green + "\", \""
                + labels + "\": [\"" + alpha + "\", \"" + beta + "\", \"" + alpha + "\"], \""
                + blocker + "\": \"worklist://" + tag + "/item/2\", \"" + longKey
                + "\": \"a value under a long key\", \"999999\": \"a value of no definition\"}")
            .insert();
        l.item(9, "An item of a blank type of " + tag, "open", open, 2)
            .attributes("{\"" + type + "\": \"   \", \"" + colour + "\": \"" + longOption
                + "\", \"" + urgent + "\": false}").insert();
        l.item(10, "An item of an overlong type of " + tag, "in_progress", doing, 2)
            .attributes("{\"" + type + "\": \"" + "t".repeat(201) + "\", \"" + colour
                + "\": \"0\", \"" + summary + "\": \"An overlong summary of " + tag + "\"}")
            .insert();
        l.raiseNumberSpace("item", 10);
        l.recentIdempotencyKey("recent-key-" + tag, "create", "recent-digest-" + tag, "item", 7);
    }

    /**
     * The cases of the correction of the copy, on top of {@link #stage} in the
     * same scope:
     *
     * <pre>
     *   items  11 open, whose values are all refused: a colour outside the
     *          options and a reference in no form of an address;
     *          12 closed done, whose values are all refused: an effort that
     *          is no number and a reference whose scope is no name;
     *          13 open with an empty multi-choice and an empty text list and
     *          a reference by number alone;
     *          14 draft with an empty text list and a reference item/6
     *   numbers the high-water mark of item raised to 14
     * </pre>
     */
    static void stageCorrectionCases(Legacy l) throws SQLException {
        long open = l.statusNamed("open");
        long done = l.statusNamed("done");
        long effort = l.attributeKeyed("effort");
        long colour = l.attributeKeyed("colour");
        long labels = l.attributeKeyed("labels");
        long blocker = l.attributeKeyed("blocker_ref");
        long notes = l.attributeKeyed("notes");

        l.item(11, "An item with refused values only", "open", open, 1)
            .attributes("{\"" + colour + "\": \"0\", \"" + blocker + "\": \"see item four\"}")
            .insert();
        l.item(12, "A closed item with refused values only", "closed", done, 1)
            .closeDate("2026-11-18T10:00:00Z")
            .attributes("{\"" + effort + "\": \"a lot\", \"" + blocker
                + "\": \"worklist://Not_A_Label/item/3\"}").insert();
        l.item(13, "An item with empty lists", "open", open, 2)
            .attributes("{\"" + labels + "\": [], \"" + notes + "\": [], \"" + blocker
                + "\": \"5\"}").insert();
        l.item(14, "A draft with an empty list", "draft", open, 2)
            .attributes("{\"" + notes + "\": [], \"" + blocker + "\": \"item/6\"}").insert();
        l.raiseNumberSpace("item", 14);
    }

    /**
     * A scope whose attribute type is a choice, with an option the copy
     * carries and the three it does not:
     *
     * <pre>
     *   statuses   open
     *   workstreams 1 default
     *   attributes type (choice)
     *   options    task; one of 201 characters; epic and " epic", equal after
     *              trimming; spike, which lies in the scope {@code foreign}
     *   items      1 of type task; 2 of the option of 201 characters; 3 of
     *              epic; 4 of spike; none holds another value
     * </pre>
     */
    static void stageChoiceType(Connection c, UUID tenant, UUID scope, UUID foreign, String tag)
            throws SQLException {
        bind(c, tenant);
        Legacy l = new Legacy(c, tenant, scope);
        long open = l.status("open", 1, true, false, false, false, false, "declared");
        l.workstream(1, "default", "The default workstream of " + tag, true, "declared");
        long type = l.attribute("type", "Type", "choice", false, "declared");
        long task = l.option(type, "task", 1, "declared");
        long overlong = l.option(type, "p".repeat(201), 2, "declared");
        long epic = l.option(type, "epic", 3, "declared");
        l.option(type, " epic", 4, "declared");
        long spike = new Legacy(c, tenant, foreign).option(type, "spike", 5, "declared");
        int number = 1;
        for (long option : List.of(task, overlong, epic, spike)) {
            l.item(number, "An item of a chosen type of " + tag, "open", open, 1)
                .attributes("{\"" + type + "\": \"" + option + "\"}").insert();
            number++;
        }
    }

    /**
     * A scope that declares attributes and holds no item: a text attribute
     * and a choice with two options, and nothing else.
     */
    static void stageDeclarationsOnly(Connection c, UUID tenant, UUID scope) throws SQLException {
        bind(c, tenant);
        Legacy l = new Legacy(c, tenant, scope);
        l.attribute("summary", "Summary", "text", false, "declared");
        long size = l.attribute("size", "Size", "choice", false, "declared");
        l.option(size, "small", 1, "declared");
        l.option(size, "large", 2, "declared");
    }

    /**
     * One scope of one tenant with what the line knows up to V34:
     *
     * <pre>
     *   selectors   item, iteration, milestone, workstream; archive withdrawn
     *   numbers     the high-water mark of each of the four views
     *   workstreams 1 default, 2 platform, 3 retired (withdrawn)
     *   statuses    open, doing, done (closed, successful, reviewed, approved,
     *               verified), rejected (closed), obsolete (withdrawn)
     *   relations   blocks, relates, duplicate_of (target rejected),
     *               superseded (withdrawn)
     *   milestones  1 a goal (active, vision, mission), 2 not_assessed,
     *               3 off_path (closed), 4 no_vision
     *   iterations  1 closed, 2 current
     *   items       1 draft; 2 open with every attribute, two references,
     *               criteria, an addendum and two tags; 3 in progress, child of
     *               2, blocks 2; 4 closed done, child of 2, fulfilment, a
     *               delegated addendum, a tag; 5 closed rejected, duplicate of
     *               4; 6 open under the withdrawn status and workstream, a
     *               value of the withdrawn attribute
     *   memberships iteration 1: 4 done, 5 dropped; iteration 2: 3 active, 2 todo
     *   attributes  one of each of the eight types and a withdrawn one; options
     *               of choice (one withdrawn) and multi_choice
     *   settings    the scope's setting, three usages, a view preference and
     *               a spent idempotency key
     * </pre>
     */
    static Legacy stageBeforeV35(Connection c, UUID tenant, UUID scope, String tag)
            throws SQLException {
        bind(c, tenant);
        Legacy l = new Legacy(c, tenant, scope);
        String lead = "lead-" + tag;

        for (String view : List.of("item", "iteration", "milestone", "workstream")) {
            l.selector(view, "declared");
        }
        l.selector("archive", "withdrawn");

        l.workstream(1, "default", "The default workstream of " + tag, true, "declared");
        l.workstream(2, "platform", "The platform work of " + tag, false, "declared");
        l.workstream(3, "retired", "A retired workstream of " + tag, false, "withdrawn");

        long open = l.status("open", 1, true, false, false, false, false, "declared");
        long doing = l.status("doing", 2, true, true, false, false, false, "declared");
        long done = l.status("done", 3, false, false, true, true, true, "declared");
        long rejected = l.status("rejected", 4, false, false, true, false, false, "declared");
        long obsolete = l.status("obsolete", 5, true, false, false, false, false, "withdrawn");

        l.relationType("blocks", true, null, "declared");
        l.relationType("relates", false, null, "declared");
        l.relationType("duplicate_of", false, rejected, "declared");
        l.relationType("superseded", false, null, "withdrawn");

        l.milestone(1, "The goal of " + tag, "milestone", "active", "A vision", "A mission");
        l.milestone(2, "Unassessed " + tag, "not_assessed", "planned", null, null);
        l.milestone(3, "Off the path " + tag, "off_path", "closed", null, null);
        l.milestone(4, "Without a vision " + tag, "no_vision", "planned", null, null);

        l.iteration(1, "The first iteration of " + tag, "Ship it", "What it was for", true);
        l.iteration(2, "The second iteration of " + tag, "Keep going", "What it is for", false);

        long summary = l.attribute("summary", "Summary", "text", false, "declared");
        long effort = l.attribute("effort", "Effort", "number", true, "declared");
        long due = l.attribute("due", "Due", "date", true, "declared");
        long urgent = l.attribute("urgent", "Urgent", "boolean", false, "declared");
        long colour = l.attribute("colour", "Colour", "choice", false, "declared");
        long labels = l.attribute("labels", "Labels", "multi_choice", false, "declared");
        long blocker = l.attribute("blocker_ref", "Blocker", "item_reference", false, "declared");
        long notes = l.attribute("notes", "Notes", "text_list", false, "declared");
        long legacy = l.attribute("legacy", "Legacy", "text", false, "withdrawn");
        long red = l.option(colour, "red", 1, "declared");
        l.option(colour, "green", 2, "withdrawn");
        long alpha = l.option(labels, "alpha", 1, "declared");
        long beta = l.option(labels, "beta", 2, "declared");

        String everyAttribute = "{\"" + summary + "\": \"A summary of " + tag + "\", \""
            + effort + "\": 3.5, \"" + due + "\": \"2026-11-30\", \"" + urgent + "\": true, \""
            + colour + "\": \"" + red + "\", \"" + labels + "\": [\"" + alpha + "\", \"" + beta
            + "\"], \"" + blocker + "\": \"item/4\", \"" + notes
            + "\": [\"first\", \"second\", \"first\"]}";

        l.item(1, "A draft of " + tag, "draft", open, 1).insert();
        l.item(2, "An open item of " + tag, "open", open, 2).milestone(1)
            .priority("high").severity("major").creator(lead)
            .contributors("[\"" + lead + "\", \"exec-" + tag + "\"]")
            .description("What the open item of " + tag + " is about")
            .attributes(everyAttribute).insert();
        l.item(3, "An item in progress of " + tag, "in_progress", doing, 2).parent(2)
            .milestone(2).priority("medium").severity("critical").insert();
        l.item(4, "A closed item of " + tag, "closed", done, 1).parent(2).milestone(3)
            .priority("low").severity("minor").closeDate("2026-11-15T10:00:00Z").insert();
        l.item(5, "A rejected item of " + tag, "closed", rejected, 1).milestone(4)
            .priority("unassigned").severity("blocker").closeDate("2026-11-16T10:00:00Z")
            .insert();
        l.item(6, "An item under withdrawn words of " + tag, "open", obsolete, 3)
            .severity("normal").attributes("{\"" + legacy + "\": \"a kept value\"}").insert();

        l.numberSpace("item", 6);
        l.numberSpace("iteration", 2);
        l.numberSpace("milestone", 4);
        l.numberSpace("workstream", 3);

        l.membership(1, 4, 0, "done");
        l.membership(1, 5, 1, "dropped");
        l.membership(2, 3, 0, "active");
        l.membership(2, 2, 1, "todo");

        l.reference(2, 0, "spec " + tag, "https://example.org/" + tag + "/spec", "asserted");
        l.relation(3, 2, l.relationType("blocks"), "asserted");
        l.relation(5, 4, l.relationType("duplicate_of"), "asserted");

        l.criterion(2, 1, "The first criterion of " + tag, "asserted");
        l.criterion(2, 2, "A withdrawn criterion of " + tag, "withdrawn");
        l.criterion(4, 1, "The criterion of the closed item of " + tag, "asserted");
        l.fulfilment(4, 1, "release-" + tag, "met", "The release notes of " + tag, lead);
        l.fulfilment(2, 1, "review-" + tag, "not_met", "The review of " + tag, lead);
        l.fulfilment(2, 2, "review-" + tag, "not_applicable", "Withdrawn before review", lead);

        l.addendum(2, "An addendum to the open item of " + tag, lead, null);
        l.addendum(4, "A delegated addendum of " + tag, "exec-" + tag, "agent-" + tag);

        l.tag(2, tagOf(tag, 1), lead);
        l.tag(2, tagOf(tag, 2), lead);
        l.tag(4, tagOf(tag, 3), "exec-" + tag);

        l.setting(2);
        for (String usage : List.of("reviewed", "priority", "severity")) {
            l.usage(usage);
        }
        l.viewPreference(lead, "{title,status,priority}");
        l.idempotencyKey("key-" + tag, "create", "digest-" + tag, "item", 2);
        return l;
    }

    /** A tag of the platform, one per scope and number. */
    static UUID tagOf(String tag, int n) {
        return UUID.nameUUIDFromBytes(("tag-" + tag + "-" + n).getBytes(StandardCharsets.UTF_8));
    }

    /** Writes into one tenant and scope of the previous line, as the migrator. */
    static final class Legacy {

        private final Connection c;
        private final UUID tenant;
        private final UUID scope;

        Legacy(Connection c, UUID tenant, UUID scope) {
            this.c = c;
            this.tenant = tenant;
            this.scope = scope;
        }

        void selector(String token, String status) throws SQLException {
            write("INSERT INTO worklist.selector (tenant_id, scope_id, token, status) "
                + "VALUES (?, ?, ?, ?)", token, status);
        }

        void numberSpace(String view, long highWaterMark) throws SQLException {
            write("INSERT INTO worklist.number_space (tenant_id, scope_id, view, high_water_mark) "
                + "VALUES (?, ?, ?, ?)", view, highWaterMark);
        }

        void workstream(long number, String token, String description, boolean isDefault,
                        String status) throws SQLException {
            write("INSERT INTO worklist.workstream (tenant_id, scope_id, number, token, "
                + "description, is_default, status) VALUES (?, ?, ?, ?, ?, ?, ?)",
                number, token, description, isDefault, status);
        }

        long status(String name, int rank, boolean actionable, boolean inProgress,
                    boolean closed, boolean successful, boolean assured, String status)
                throws SQLException {
            return id("INSERT INTO worklist.item_status (tenant_id, scope_id, name, rank, "
                + "actionable, in_progress, closed, successful, reviewed, approved, verified, "
                + "status) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING pk",
                name, rank, actionable, inProgress, closed, successful, assured, assured,
                assured, status);
        }

        void relationType(String name, boolean blocks, Long targetStatus, String status)
                throws SQLException {
            write("INSERT INTO worklist.relation_type (tenant_id, scope_id, name, blocks, "
                + "target_status_pk, status) VALUES (?, ?, ?, ?, ?, ?)",
                name, blocks, targetStatus, status);
        }

        long relationType(String name) throws SQLException {
            return id("SELECT pk FROM worklist.relation_type WHERE tenant_id = ? "
                + "AND scope_id = ? AND name = ?", name);
        }

        void milestone(long number, String title, String kind, String status, String vision,
                       String mission) throws SQLException {
            write("INSERT INTO worklist.milestone (tenant_id, scope_id, number, title, kind, "
                + "status, vision, mission) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                number, title, kind, status, vision, mission);
        }

        void iteration(long number, String title, String motto, String description,
                       boolean closed) throws SQLException {
            write("INSERT INTO worklist.iteration (tenant_id, scope_id, number, title, motto, "
                + "description, closed_at) VALUES (?, ?, ?, ?, ?, ?, "
                + (closed ? "'2026-11-01T08:00:00Z'::timestamptz" : "NULL") + ")",
                number, title, motto, description);
        }

        long attribute(String key, String name, String type, boolean sortable, String status)
                throws SQLException {
            return id("INSERT INTO worklist.attribute_definition (tenant_id, scope_id, key, name, "
                + "description, type, sortable, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                + "RETURNING pk", key, name, "The attribute " + key, type, sortable, status);
        }

        long option(long definition, String name, int rank, String status) throws SQLException {
            return id("INSERT INTO worklist.attribute_option (tenant_id, scope_id, "
                + "definition_pk, name, rank, status) VALUES (?, ?, ?, ?, ?, ?) RETURNING pk",
                definition, name, rank, status);
        }

        Item item(long number, String title, String phase, long status, long workstream) {
            return new Item(number, title, phase, status, workstream);
        }

        void membership(long iteration, long item, int position, String status)
                throws SQLException {
            write("INSERT INTO worklist.iteration_membership (tenant_id, scope_id, "
                + "iteration_number, item_number, position, status) VALUES (?, ?, ?, ?, ?, ?)",
                iteration, item, position, status);
        }

        long reference(long item, int ordinal, String label, String target, String status)
                throws SQLException {
            return id("INSERT INTO worklist.item_reference (tenant_id, scope_id, item_number, "
                + "ordinal, label, target, status) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING pk",
                item, ordinal, label, target, status);
        }

        void endReference(long reference, String by, String reason) throws SQLException {
            update("UPDATE worklist.item_reference SET ended_at = '2026-11-20T09:00:00Z', "
                + "ended_by = ?, end_reason = ? WHERE tenant_id = ? AND scope_id = ? AND pk = ?",
                by, reason, tenant, scope, reference);
        }

        void relation(long from, long to, long type, String status) throws SQLException {
            write("INSERT INTO worklist.item_relation (tenant_id, scope_id, from_item_number, "
                + "to_item_number, relation_type_pk, status) VALUES (?, ?, ?, ?, ?, ?)",
                from, to, type, status);
        }

        void endRelation(long from, long to, long type, String by, String reason)
                throws SQLException {
            update("UPDATE worklist.item_relation SET ended_at = '2026-11-21T09:00:00Z', "
                + "ended_by = ?, end_reason = ? WHERE tenant_id = ? AND scope_id = ? "
                + "AND from_item_number = ? AND to_item_number = ? AND relation_type_pk = ?",
                by, reason, tenant, scope, from, to, type);
        }

        void criterion(long item, long number, String text, String status) throws SQLException {
            write("INSERT INTO worklist.item_criterion (tenant_id, scope_id, item_number, number, "
                + "text, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, "
                + "'2026-10-02T08:00:00Z', '2026-10-03T08:00:00Z')", item, number, text, status);
        }

        void fulfilment(long item, long criterion, String instance, String status,
                        String evidence, String actor) throws SQLException {
            write("INSERT INTO worklist.item_fulfilment (tenant_id, scope_id, item_number, "
                + "criterion_number, instance, status, evidence, actor, booked_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, '2026-10-04T08:00:00Z')",
                item, criterion, instance, status, evidence, actor);
        }

        void addendum(long item, String text, String author, String delegated)
                throws SQLException {
            write("INSERT INTO worklist.item_addendum (tenant_id, scope_id, item_number, text, "
                + "author, delegated_identity, written_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, '2026-10-05T08:00:00Z')",
                item, text, author, delegated);
        }

        void tag(long item, UUID tagId, String by) throws SQLException {
            write("INSERT INTO worklist.item_tag (tenant_id, scope_id, item_number, tag_id, "
                + "attached_by) VALUES (?, ?, ?, ?, ?)", item, tagId, by);
        }

        void setting(long currentIteration) throws SQLException {
            write("INSERT INTO worklist.scope_setting (tenant_id, scope_id, "
                + "current_iteration_number) VALUES (?, ?, ?)", currentIteration);
        }

        void usage(String name) throws SQLException {
            write("INSERT INTO worklist.scope_usage (tenant_id, scope_id, name) "
                + "VALUES (?, ?, ?)", name);
        }

        void viewPreference(String actor, String columns) throws SQLException {
            write("INSERT INTO worklist.view_preference (tenant_id, scope_id, actor, columns) "
                + "VALUES (?, ?, ?, ?::text[])", actor, columns);
        }

        long statusNamed(String name) throws SQLException {
            return id("SELECT pk FROM worklist.item_status WHERE tenant_id = ? AND scope_id = ? "
                + "AND name = ?", name);
        }

        long attributeKeyed(String key) throws SQLException {
            return id("SELECT pk FROM worklist.attribute_definition WHERE tenant_id = ? "
                + "AND scope_id = ? AND key = ?", key);
        }

        long optionNamed(long definition, String name) throws SQLException {
            return id("SELECT pk FROM worklist.attribute_option WHERE tenant_id = ? "
                + "AND scope_id = ? AND definition_pk = ? AND name = ?", definition, name);
        }

        void raiseNumberSpace(String view, long highWaterMark) throws SQLException {
            update("UPDATE worklist.number_space SET high_water_mark = ? WHERE tenant_id = ? "
                + "AND scope_id = ? AND view = ?", highWaterMark, tenant, scope, view);
        }

        /** A spent key an hour old when it is written, so younger than 24 hours at the rename. */
        void recentIdempotencyKey(String key, String call, String digest, String view, long number)
                throws SQLException {
            write("INSERT INTO worklist.idempotency_key (tenant_id, scope_id, idempotency_key, "
                + "call_name, argument_digest, produced_view, produced_number, first_seen_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, now() - interval '1 hour')",
                key, call, digest, view, number);
        }

        /** A spent key first seen the given number of hours before it is written. */
        void agedIdempotencyKey(String key, int hours) throws SQLException {
            write("INSERT INTO worklist.idempotency_key (tenant_id, scope_id, idempotency_key, "
                + "call_name, argument_digest, produced_view, produced_number, first_seen_at) "
                + "VALUES (?, ?, ?, 'create', ?, 'item', 1, now() - make_interval(hours => ?))",
                key, "digest-" + key, hours);
        }

        void idempotencyKey(String key, String call, String digest, String view, long number)
                throws SQLException {
            write("INSERT INTO worklist.idempotency_key (tenant_id, scope_id, idempotency_key, "
                + "call_name, argument_digest, produced_view, produced_number, first_seen_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, '2026-10-06T08:00:00Z')",
                key, call, digest, view, number);
        }

        /** A statement whose first two parameters are the tenant and the scope. */
        private void write(String sql, Object... values) throws SQLException {
            try (PreparedStatement st = prepare(sql, values)) {
                st.executeUpdate();
            }
        }

        /** An update of exactly one row, with every parameter named by the caller. */
        private void update(String sql, Object... parameters) throws SQLException {
            try (PreparedStatement st = c.prepareStatement(sql)) {
                for (int i = 0; i < parameters.length; i++) {
                    st.setObject(i + 1, parameters[i]);
                }
                if (st.executeUpdate() != 1) {
                    throw new IllegalStateException("not exactly one row: " + sql);
                }
            }
        }

        private long id(String sql, Object... values) throws SQLException {
            try (PreparedStatement st = prepare(sql, values); ResultSet rs = st.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException("no row: " + sql);
                }
                return rs.getLong(1);
            }
        }

        private PreparedStatement prepare(String sql, Object... values) throws SQLException {
            List<Object> parameters = new ArrayList<>();
            parameters.add(tenant);
            parameters.add(scope);
            parameters.addAll(Arrays.asList(values));
            PreparedStatement st = c.prepareStatement(sql);
            for (int i = 0; i < parameters.size(); i++) {
                st.setObject(i + 1, parameters.get(i));
            }
            return st;
        }

        /** An item of the previous line, written by {@link #insert}. */
        final class Item {

            private final long number;
            private final String title;
            private final String phase;
            private final long status;
            private final long workstream;
            private Long milestone;
            private Long parent;
            private String priority;
            private String severity;
            private String creator;
            private String contributors;
            private String description;
            private String closeDate;
            private String attributes = "{}";

            private Item(long number, String title, String phase, long status, long workstream) {
                this.number = number;
                this.title = title;
                this.phase = phase;
                this.status = status;
                this.workstream = workstream;
            }

            Item milestone(long value) {
                milestone = value;
                return this;
            }

            Item parent(long value) {
                parent = value;
                return this;
            }

            Item priority(String value) {
                priority = value;
                return this;
            }

            Item severity(String value) {
                severity = value;
                return this;
            }

            Item creator(String value) {
                creator = value;
                return this;
            }

            Item contributors(String json) {
                contributors = json;
                return this;
            }

            Item description(String value) {
                description = value;
                return this;
            }

            Item closeDate(String instant) {
                closeDate = instant;
                return this;
            }

            Item attributes(String json) {
                attributes = json;
                return this;
            }

            void insert() throws SQLException {
                write("INSERT INTO worklist.item (tenant_id, scope_id, number, title, phase, "
                    + "status_pk, workstream_number, milestone_number, parent_number, priority, "
                    + "severity, creator, contributor, description, close_date, attributes) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?::timestamptz, "
                    + "?::jsonb)", number, title, phase, status, workstream, milestone, parent,
                    priority, severity, creator, contributors, description, closeDate, attributes);
            }
        }
    }
}
