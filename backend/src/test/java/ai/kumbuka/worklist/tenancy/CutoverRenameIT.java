/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static ai.kumbuka.worklist.tenancy.CutoverStock.LEGACY;
import static ai.kumbuka.worklist.tenancy.CutoverStock.NOT_REFUSED;
import static ai.kumbuka.worklist.tenancy.CutoverStock.OLD_SCHEMA;
import static ai.kumbuka.worklist.tenancy.CutoverStock.RENAME;
import static ai.kumbuka.worklist.tenancy.CutoverStock.REVERSE;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_A;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rename of the cut-over ({@code migration/cutover-rename.sql}) and its
 * way back ({@code migration/cutover-rename-reverse.sql}), each case on a
 * database of its own with the previous line applied and the stock of
 * {@link CutoverStock} planted, the scripts run as the superuser of the
 * container, the administrative role of the tests.
 *
 * <ul>
 *   <li>R1: the rename leaves in {@code worklist_legacy.cutover_tenant} the
 *       two planted tenants, in {@code worklist_legacy.cutover} one row whose
 *       {@code opened_at} is empty; the migrator reads both without a bound
 *       tenant and may update {@code opened_at} and nothing else; the runtime
 *       role reaches neither.</li>
 *   <li>R2: after the rename and the way back the catalogue and the digest of
 *       every table of the stock are those before the rename, and neither
 *       table nor the schema {@code worklist_legacy} remains.</li>
 *   <li>R3: the rename refuses a second run, a database without the schema
 *       {@code worklist}, the line at V34 and at a planted V36, a role that
 *       row level security would bind and a schema owned by a superuser, and
 *       leaves catalogue and stock as they were.</li>
 *   <li>R4: the way back refuses an opened cut-over, a schema {@code worklist}
 *       beside {@code worklist_legacy} and a database without {@code
 *       worklist_legacy}, and leaves everything as it was.</li>
 *   <li>R7: a read of the stock with one tenant bound answers no row of the
 *       other, before and after the rename.</li>
 * </ul>
 *
 * <p>Every expected value is a literal written here: the tenants, the counts
 * and the privileges as the order names them, and the reason of each refusal
 * in the wording the scripts give it, so a refusal for another reason does not
 * pass. None is read from a script at run time. Before the scripts exist
 * every case is red at its first run of a script, which stops on the missing
 * file.
 */
class CutoverRenameIT {

    /** The superuser of the container (MigrationHarness), the administrative role here. */
    private static final String ADMIN = "postgres_admin";

    /** Two tenants beside the stock, each with one row in one table alone. */
    private static final UUID TENANT_C = UUID.fromString("0000000c-0000-4000-8000-00000000000c");
    private static final UUID TENANT_D = UUID.fromString("0000000d-0000-4000-8000-00000000000d");

    private static MigrationHarness harness;

    @BeforeAll
    static void start() throws SQLException {
        harness = MigrationHarness.start();
        CutoverStock.createMigrator(harness);
    }

    @AfterAll
    static void stop() {
        if (harness != null) {
            harness.close();
        }
    }

    // ------------------------------------------------------------------
    // R1
    // ------------------------------------------------------------------

    @Test
    void the_rename_leaves_the_two_tenants_one_unopened_mark_and_only_the_named_grants()
            throws SQLException {
        String url = CutoverStock.legacyLine(harness, "rename_marks", null);
        CutoverStock.stageAll(url);
        List<String> catalogueBefore;
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            catalogueBefore = CutoverStock.catalogue(admin, OLD_SCHEMA);
        }
        Map<String, String> rowsBefore = CutoverStock.digests(url, OLD_SCHEMA);

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename ran")
                .isEqualTo(NOT_REFUSED);
        }

        try (Connection migrator = CutoverStock.asMigrator(url)) {
            assertThat(CutoverStock.scalar(migrator,
                    "SELECT coalesce(current_setting('app.tenant_id', true), '')"))
                .as("the migrator reads with no tenant bound").isEmpty();
            assertThat(CutoverStock.column(migrator,
                    "SELECT tenant_id::text FROM worklist_legacy.cutover_tenant ORDER BY 1"))
                .as("cutover_tenant holds exactly the two planted tenants")
                .containsExactly("0000000a-0000-4000-8000-00000000000a",
                    "0000000b-0000-4000-8000-00000000000b");
            assertThat(CutoverStock.scalar(migrator,
                    "SELECT count(*) || ' ' || count(opened_at) FROM worklist_legacy.cutover"))
                .as("cutover holds exactly one row, opened_at empty").isEqualTo("1 0");

            assertThat(CutoverStock.attempt(migrator,
                    "INSERT INTO worklist_legacy.cutover (opened_at) VALUES (now())"))
                .as("the migrator may not insert into cutover")
                .isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(migrator, "DELETE FROM worklist_legacy.cutover"))
                .as("nor delete from it").isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_legacy.cutover SET singleton = true"))
                .as("nor update another column than opened_at")
                .isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(migrator, "TRUNCATE worklist_legacy.cutover"))
                .as("nor truncate it").isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_legacy.cutover SET opened_at = now()"))
                .as("RED STATE, observed: the update of opened_at is taken")
                .isEqualTo(NOT_REFUSED);
            CutoverStock.exec(migrator, "UPDATE worklist_legacy.cutover SET opened_at = NULL");

            assertThat(CutoverStock.attempt(migrator, "INSERT INTO worklist_legacy.cutover_tenant "
                    + "VALUES ('0000000c-0000-4000-8000-00000000000c')"))
                .as("the migrator may not insert into cutover_tenant")
                .isEqualTo("permission denied for table cutover_tenant");
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_legacy.cutover_tenant SET tenant_id = tenant_id"))
                .as("nor update it").isEqualTo("permission denied for table cutover_tenant");
            assertThat(CutoverStock.attempt(migrator, "DELETE FROM worklist_legacy.cutover_tenant"))
                .as("nor delete from it").isEqualTo("permission denied for table cutover_tenant");
            assertThat(CutoverStock.attempt(migrator, "TRUNCATE worklist_legacy.cutover_tenant"))
                .as("nor truncate it").isEqualTo("permission denied for table cutover_tenant");
        }

        try (Connection runtime = CutoverStock.asRuntime(url)) {
            assertThat(CutoverStock.attempt(runtime, "SELECT * FROM worklist_legacy.cutover"))
                .as("the runtime role may not read cutover")
                .isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(runtime,
                    "UPDATE worklist_legacy.cutover SET opened_at = now()"))
                .as("nor write it").isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(runtime,
                    "SELECT * FROM worklist_legacy.cutover_tenant"))
                .as("nor read cutover_tenant")
                .isEqualTo("permission denied for table cutover_tenant");
            assertThat(CutoverStock.attempt(runtime, "INSERT INTO worklist_legacy.cutover_tenant "
                    + "VALUES ('0000000c-0000-4000-8000-00000000000c')"))
                .as("nor write it").isEqualTo("permission denied for table cutover_tenant");
        }

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.column(admin, """
                    SELECT cl.relname || ' owner=' || pg_get_userbyid(cl.relowner)
                           || ' rls=' || cl.relrowsecurity
                      FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace
                     WHERE n.nspname = 'worklist_legacy'
                       AND cl.relname IN ('cutover', 'cutover_tenant')
                     ORDER BY 1"""))
                .as("both tables belong to the administrative role and carry no row level "
                    + "security")
                .containsExactly("cutover owner=" + ADMIN + " rls=false",
                    "cutover_tenant owner=" + ADMIN + " rls=false");
            assertThat(CutoverStock.column(admin, """
                    SELECT cl.relname || ' ' || CASE WHEN g.grantee = 0 THEN 'PUBLIC'
                           ELSE pg_get_userbyid(g.grantee) END || ' ' || g.privilege_type
                      FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace,
                           LATERAL aclexplode(cl.relacl) g
                     WHERE n.nspname = 'worklist_legacy'
                       AND cl.relname IN ('cutover', 'cutover_tenant')
                       AND g.grantee <> cl.relowner
                     ORDER BY 1"""))
                .as("beside the owner, the migrator alone holds a privilege on a table: SELECT")
                .containsExactly("cutover kumbuka_worklist_migrator SELECT",
                    "cutover_tenant kumbuka_worklist_migrator SELECT");
            assertThat(CutoverStock.column(admin, """
                    SELECT cl.relname || '.' || a.attname || ' ' || CASE WHEN g.grantee = 0
                           THEN 'PUBLIC' ELSE pg_get_userbyid(g.grantee) END || ' '
                           || g.privilege_type
                      FROM pg_attribute a JOIN pg_class cl ON cl.oid = a.attrelid
                      JOIN pg_namespace n ON n.oid = cl.relnamespace,
                           LATERAL aclexplode(a.attacl) g
                     WHERE n.nspname = 'worklist_legacy'
                       AND cl.relname IN ('cutover', 'cutover_tenant')
                     ORDER BY 1"""))
                .as("and of a column, UPDATE of cutover.opened_at alone")
                .containsExactly("cutover.opened_at kumbuka_worklist_migrator UPDATE");

            assertThat(CutoverStock.scalar(admin, "SELECT to_regnamespace('worklist') IS NULL"))
                .as("no schema worklist stands after the rename").isEqualTo("t");
            assertThat(CutoverStock.underOldName(CutoverStock.catalogue(admin, LEGACY)).stream()
                    .filter(fact -> !CutoverStock.aboutTheMark(fact)).toList())
                .as("beside the two tables, the renamed schema carries every relation, column, "
                    + "constraint, index, policy, trigger, function, owner and privilege of the "
                    + "previous line")
                .isEqualTo(catalogueBefore);
        }
        assertThat(CutoverStock.digests(url, LEGACY)).as("and every row of the stock")
            .isEqualTo(rowsBefore);
    }

    /**
     * The tenants are the union over every table with a column tenant_id: a
     * tenant that holds a row in one table alone, and not in the item table,
     * is recorded as well.
     */
    @Test
    void a_tenant_with_rows_in_one_table_alone_is_recorded() throws SQLException {
        String url = CutoverStock.legacyLine(harness, "rename_union", null);
        CutoverStock.stageAll(url);
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            CutoverStock.bind(migrator, TENANT_C);
            CutoverStock.exec(migrator, "INSERT INTO worklist.scope_usage (tenant_id, scope_id, "
                + "name) VALUES ('" + TENANT_C + "', '" + TENANT_C + "', 'priority')");
            CutoverStock.bind(migrator, TENANT_D);
            CutoverStock.exec(migrator, "INSERT INTO worklist.view_preference (tenant_id, "
                + "scope_id, actor) VALUES ('" + TENANT_D + "', '" + TENANT_D + "', 'lead-d')");
        }

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).isEqualTo(NOT_REFUSED);
        }
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            assertThat(CutoverStock.column(migrator,
                    "SELECT tenant_id::text FROM worklist_legacy.cutover_tenant ORDER BY 1"))
                .as("the tenants of every table, each once")
                .containsExactly("0000000a-0000-4000-8000-00000000000a",
                    "0000000b-0000-4000-8000-00000000000b",
                    "0000000c-0000-4000-8000-00000000000c",
                    "0000000d-0000-4000-8000-00000000000d");
        }
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.attempt(admin,
                    "INSERT INTO worklist_legacy.cutover (opened_at) VALUES (NULL)"))
                .as("and cutover takes no second row, not even from its owner")
                .startsWith("duplicate key value violates unique constraint \"pk_cutover\"");
            assertThat(CutoverStock.attempt(admin,
                    "INSERT INTO worklist_legacy.cutover (singleton) VALUES (false)"))
                .as("nor one beside it")
                .startsWith("new row for relation \"cutover\" violates check constraint "
                    + "\"ck_cutover_singleton\"");
        }
    }

    // ------------------------------------------------------------------
    // R2
    // ------------------------------------------------------------------

    @Test
    void the_rename_and_its_way_back_leave_the_catalogue_and_the_stock_as_they_were()
            throws SQLException {
        String url = CutoverStock.legacyLine(harness, "rename_way_back", null);
        CutoverStock.stageAll(url);
        List<String> catalogueBefore;
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            catalogueBefore = CutoverStock.catalogue(admin, OLD_SCHEMA);
        }
        Map<String, String> rowsBefore = CutoverStock.digests(url, OLD_SCHEMA);
        assertThat(rowsBefore)
            .as("the digest covers the 21 tables of the stock in both tenants and the history, "
                + "and the stock holds rows in each of them")
            .hasSize(43)
            .doesNotContainValue("0:");

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename ran")
                .isEqualTo(NOT_REFUSED);
            assertThat(CutoverStock.outcome(admin, REVERSE))
                .as("RED STATE, observed: the way back runs on the unopened mark")
                .isEqualTo(NOT_REFUSED);
        }

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.catalogue(admin, OLD_SCHEMA))
                .as("after the way back the catalogue of worklist is the one before the rename")
                .isEqualTo(catalogueBefore);
            assertThat(CutoverStock.scalar(admin, "SELECT (to_regnamespace('worklist_legacy') "
                    + "IS NULL)::text || ' ' || (to_regclass('worklist.cutover') IS NULL)::text "
                    + "|| ' ' || (to_regclass('worklist.cutover_tenant') IS NULL)::text"))
                .as("no schema worklist_legacy, no cutover and no cutover_tenant remain")
                .isEqualTo("true true true");
        }
        assertThat(CutoverStock.digests(url, OLD_SCHEMA))
            .as("and every table of the stock holds the rows it held").isEqualTo(rowsBefore);
    }

    // ------------------------------------------------------------------
    // R3
    // ------------------------------------------------------------------

    @Test
    void a_second_rename_is_refused_and_changes_nothing() throws SQLException {
        String url = CutoverStock.legacyLine(harness, "rename_twice", null);
        CutoverStock.stageAll(url);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).isEqualTo(NOT_REFUSED);
        }
        Snapshot before = Snapshot.of(url, LEGACY);

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME))
                .as("a second rename is refused: worklist_legacy stands already")
                .isEqualTo("cutover rename refused: the schema worklist_legacy exists already");
        }
        assertThat(Snapshot.of(url, LEGACY)).as("and changes nothing").isEqualTo(before);
    }

    @Test
    void a_rename_without_the_schema_worklist_is_refused_and_changes_nothing()
            throws SQLException {
        String url = CutoverStock.freshDatabase(harness, "rename_nothing");
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            List<String> schemas = schemas(admin);
            assertThat(CutoverStock.outcome(admin, RENAME))
                .as("a rename on a database without the schema worklist is refused")
                .isEqualTo("cutover rename refused: there is no schema worklist");
            assertThat(schemas(admin)).as("and creates no schema").isEqualTo(schemas);
        }
    }

    @Test
    void a_rename_of_the_line_at_v34_is_refused_and_changes_nothing() throws SQLException {
        String url = CutoverStock.legacyLine(harness, "rename_v34", "34");
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            CutoverStock.stageBeforeV35(migrator, TENANT_A, CutoverStock.SCOPE_A1, "a1");
            CutoverStock.stageBeforeV35(migrator, TENANT_B, CutoverStock.SCOPE_B1, "b1");
        }
        Snapshot before = Snapshot.of(url, OLD_SCHEMA);

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME))
                .as("the rename refuses the line at V34")
                .isEqualTo("cutover rename refused: the schema worklist stands at version 34, "
                    + "expected 35");
        }
        assertThat(Snapshot.of(url, OLD_SCHEMA)).as("and changes nothing").isEqualTo(before);
    }

    @Test
    void a_rename_of_the_line_at_a_planted_v36_is_refused_and_changes_nothing()
            throws SQLException, IOException {
        Path planted = Files.createTempDirectory("legacy-line-v36");
        Files.writeString(planted.resolve("V36__planted.sql"),
            "COMMENT ON SCHEMA worklist IS 'a version after the line';\n");
        String url = CutoverStock.legacyLine(harness, "rename_v36", null,
            "filesystem:" + planted.toAbsolutePath());
        CutoverStock.stageAll(url);
        Snapshot before = Snapshot.of(url, OLD_SCHEMA);

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME))
                .as("the rename refuses the line at a planted V36")
                .isEqualTo("cutover rename refused: the schema worklist stands at version 36, "
                    + "expected 35");
        }
        assertThat(Snapshot.of(url, OLD_SCHEMA)).as("and changes nothing").isEqualTo(before);
    }

    /**
     * The two preconditions the order leaves to the script: the role running
     * it must see every row, and the role the grants go to must be a migrator
     * row level security binds.
     */
    @Test
    void a_rename_by_a_bound_role_or_of_a_schema_a_superuser_owns_is_refused()
            throws SQLException {
        String url = CutoverStock.legacyLine(harness, "rename_roles", null);
        CutoverStock.stageAll(url);
        Snapshot before = Snapshot.of(url, OLD_SCHEMA);

        try (Connection migrator = CutoverStock.asMigrator(url)) {
            assertThat(CutoverStock.outcome(migrator, RENAME))
                .as("the rename refuses a role that row level security binds")
                .isEqualTo("cutover rename refused: the role running it is neither a superuser "
                    + "nor carries BYPASSRLS, so row level security would hide the stock from it");
        }
        assertThat(Snapshot.of(url, OLD_SCHEMA)).as("and changes nothing").isEqualTo(before);

        // The migrator keeps USAGE, so the snapshot below can still read the stock.
        CutoverStock.asAdmin(harness, url, "ALTER SCHEMA worklist OWNER TO " + ADMIN,
            "GRANT USAGE ON SCHEMA worklist TO kumbuka_worklist_migrator");
        Snapshot ownedByAdmin = Snapshot.of(url, OLD_SCHEMA);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME))
                .as("the rename refuses a schema whose owner is a superuser")
                .isEqualTo("cutover rename refused: the owner of the schema worklist is a "
                    + "superuser or carries BYPASSRLS, and no migrator may");
        }
        assertThat(Snapshot.of(url, OLD_SCHEMA)).as("and changes nothing")
            .isEqualTo(ownedByAdmin);

        CutoverStock.asAdmin(harness, url, "ALTER SCHEMA worklist OWNER TO kumbuka_worklist");
        Snapshot ownedByRuntime = Snapshot.of(url, OLD_SCHEMA);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME))
                .as("the rename refuses a schema whose owner is the runtime role")
                .isEqualTo("cutover rename refused: the owner of the schema worklist is the "
                    + "runtime role, which gets nothing");
        }
        assertThat(Snapshot.of(url, OLD_SCHEMA)).as("and changes nothing")
            .isEqualTo(ownedByRuntime);
    }

    @Test
    void a_rename_of_a_schema_without_history_or_with_a_failed_migration_is_refused()
            throws SQLException {
        String bare = CutoverStock.freshDatabase(harness, "rename_bare");
        try (Connection migrator = CutoverStock.asMigrator(bare)) {
            CutoverStock.exec(migrator, "CREATE SCHEMA worklist");
        }
        try (Connection admin = CutoverStock.asAdmin(harness, bare)) {
            List<String> before = CutoverStock.catalogue(admin, OLD_SCHEMA);
            assertThat(CutoverStock.outcome(admin, RENAME))
                .as("the rename refuses a schema worklist without a history")
                .isEqualTo("cutover rename refused: the schema worklist has no "
                    + "flyway_schema_history");
            assertThat(CutoverStock.catalogue(admin, OLD_SCHEMA)).as("and changes nothing")
                .isEqualTo(before);
        }

        String url = CutoverStock.legacyLine(harness, "rename_failed", null);
        CutoverStock.stageAll(url);
        CutoverStock.asAdmin(harness, url, "INSERT INTO worklist.flyway_schema_history "
            + "(installed_rank, version, description, type, script, checksum, installed_by, "
            + "execution_time, success) VALUES (99, '36', 'failed', 'SQL', 'V36__failed.sql', 0, "
            + "'" + ADMIN + "', 0, false)");
        Snapshot before = Snapshot.of(url, OLD_SCHEMA);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME))
                .as("the rename refuses a history that records a failed migration")
                .isEqualTo("cutover rename refused: the history of the schema worklist records "
                    + "1 failed migrations");
        }
        assertThat(Snapshot.of(url, OLD_SCHEMA)).as("and changes nothing").isEqualTo(before);
    }

    // ------------------------------------------------------------------
    // R4
    // ------------------------------------------------------------------

    @Test
    void the_way_back_after_the_opening_is_refused_and_changes_nothing() throws SQLException {
        String url = renamed("way_back_opened");
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            CutoverStock.exec(migrator, "UPDATE worklist_legacy.cutover SET opened_at = "
                + "'2026-12-27T12:00:00Z'");
        }
        Snapshot before = Snapshot.of(url, LEGACY);

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, REVERSE))
                .as("the way back is refused once the cut-over is opened")
                .isEqualTo("cutover way back refused: the new store is opened; the way back is "
                    + "lossless only until the opening");
        }
        assertThat(Snapshot.of(url, LEGACY)).as("and changes nothing").isEqualTo(before);
    }

    @Test
    void the_way_back_beside_a_schema_worklist_is_refused_and_changes_nothing()
            throws SQLException {
        String url = renamed("way_back_beside");
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            CutoverStock.exec(migrator, "CREATE SCHEMA worklist");
        }
        Snapshot before = Snapshot.of(url, LEGACY);
        List<String> newSchema;
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            newSchema = CutoverStock.catalogue(admin, OLD_SCHEMA);
            assertThat(CutoverStock.outcome(admin, REVERSE))
                .as("the way back is refused while a schema worklist stands")
                .isEqualTo("cutover way back refused: a schema worklist exists; drop the new "
                    + "line first");
            assertThat(CutoverStock.catalogue(admin, OLD_SCHEMA))
                .as("and leaves that schema as it was").isEqualTo(newSchema);
        }
        assertThat(Snapshot.of(url, LEGACY)).as("and worklist_legacy").isEqualTo(before);
    }

    @Test
    void the_way_back_without_its_mark_is_refused_and_changes_nothing() throws SQLException {
        String url = renamed("way_back_unmarked");
        CutoverStock.asAdmin(harness, url, "DELETE FROM worklist_legacy.cutover");
        Snapshot withoutRow = Snapshot.of(url, LEGACY);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, REVERSE))
                .as("the way back refuses a mark without its row")
                .isEqualTo("cutover way back refused: worklist_legacy.cutover holds 0 rows, "
                    + "expected exactly one");
        }
        assertThat(Snapshot.of(url, LEGACY)).as("and changes nothing").isEqualTo(withoutRow);

        CutoverStock.asAdmin(harness, url, "DROP TABLE worklist_legacy.cutover");
        List<String> withoutTable;
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            withoutTable = CutoverStock.catalogue(admin, LEGACY);
            assertThat(CutoverStock.outcome(admin, REVERSE))
                .as("and a schema without the table cutover")
                .isEqualTo("cutover way back refused: worklist_legacy has no table cutover");
            assertThat(CutoverStock.catalogue(admin, LEGACY)).as("and changes nothing")
                .isEqualTo(withoutTable);
        }
    }

    @Test
    void the_way_back_without_worklist_legacy_is_refused_and_changes_nothing()
            throws SQLException {
        String url = CutoverStock.legacyLine(harness, "way_back_none", null);
        CutoverStock.stageAll(url);
        Snapshot before = Snapshot.of(url, OLD_SCHEMA);

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, REVERSE))
                .as("the way back is refused where nothing was renamed")
                .isEqualTo("cutover way back refused: there is no schema worklist_legacy");
        }
        assertThat(Snapshot.of(url, OLD_SCHEMA)).as("and changes nothing").isEqualTo(before);
    }

    // ------------------------------------------------------------------
    // R7
    // ------------------------------------------------------------------

    @Test
    void a_read_under_one_tenant_shows_no_row_of_the_other_before_and_after_the_rename()
            throws SQLException {
        String url = CutoverStock.legacyLine(harness, "rename_isolation", null);
        CutoverStock.stageAll(url);

        assertThat(CutoverStock.rowsOfOtherTenant(url, OLD_SCHEMA, TENANT_A, TENANT_B))
            .as("before the rename, bound to A: the rows of A and none of B")
            .isEqualTo(STOCK_ROWS_PER_TENANT + " own, 0 other");
        assertThat(CutoverStock.rowsOfOtherTenant(url, OLD_SCHEMA, TENANT_B, TENANT_A))
            .as("bound to B: the rows of B and none of A")
            .isEqualTo(STOCK_ROWS_PER_TENANT + " own, 0 other");

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).isEqualTo(NOT_REFUSED);
        }

        assertThat(CutoverStock.rowsOfOtherTenant(url, LEGACY, TENANT_A, TENANT_B))
            .as("after the rename, bound to A: the rows of A and none of B")
            .isEqualTo(STOCK_ROWS_PER_TENANT + " own, 0 other");
        assertThat(CutoverStock.rowsOfOtherTenant(url, LEGACY, TENANT_B, TENANT_A))
            .as("bound to B: the rows of B and none of A")
            .isEqualTo(STOCK_ROWS_PER_TENANT + " own, 0 other");
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            assertThat(CutoverStock.scalar(migrator, "SELECT count(*) FROM worklist_legacy.item"))
                .as("and with no tenant bound, no row at all").isEqualTo("0");
        }
    }

    /**
     * The rows the stock holds per tenant, as planted: two scopes, each of 5
     * selectors, 4 number spaces, 3 workstreams, 5 statuses, 4 relation
     * types, 4 milestones, 2 iterations, 9 attributes, 4 options, 6 items, 4
     * memberships, 2 references, 3 relations, 3 criteria, 3 fulfilments, 2
     * addenda, 3 tags, 1 setting, 3 usages, 1 view preference and 1
     * idempotency key: 72 rows a scope.
     */
    private static final int STOCK_ROWS_PER_TENANT = 144;

    // ------------------------------------------------------------------
    // Mechanics
    // ------------------------------------------------------------------

    /** A database with the stock, renamed. */
    private static String renamed(String name) throws SQLException {
        String url = CutoverStock.legacyLine(harness, name, null);
        CutoverStock.stageAll(url);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).isEqualTo(NOT_REFUSED);
        }
        return url;
    }

    private static List<String> schemas(Connection c) throws SQLException {
        return CutoverStock.column(c, "SELECT nspname FROM pg_namespace ORDER BY 1");
    }

    /**
     * The catalogue of a schema, the digest of every table of its stock, and
     * where the schema is worklist_legacy, the rows of its two tables.
     */
    private record Snapshot(List<String> catalogue, Map<String, String> rows, List<String> marks) {

        static Snapshot of(String url, String schema) throws SQLException {
            List<String> marks = List.of();
            if (LEGACY.equals(schema)) {
                try (Connection migrator = CutoverStock.asMigrator(url)) {
                    marks = CutoverStock.column(migrator, "SELECT 'cutover ' || count(*) || ' ' "
                        + "|| coalesce(max(opened_at)::text, '-') FROM worklist_legacy.cutover "
                        + "UNION ALL SELECT 'tenant ' || tenant_id "
                        + "FROM worklist_legacy.cutover_tenant ORDER BY 1");
                }
            }
            try (Connection admin = CutoverStock.asAdmin(harness, url)) {
                return new Snapshot(CutoverStock.catalogue(admin, schema),
                    CutoverStock.digests(url, schema), marks);
            }
        }
    }
}
