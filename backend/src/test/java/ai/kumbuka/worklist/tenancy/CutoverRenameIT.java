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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static ai.kumbuka.worklist.tenancy.CutoverStock.CUTOVER;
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
 *   <li>R1: the rename leaves in {@code worklist_cutover.cutover_tenant} the
 *       two planted tenants, in {@code worklist_cutover.cutover} one row whose
 *       {@code opened_at} is empty; the migrator reads both without a bound
 *       tenant and may set {@code opened_at} once and nothing else; the
 *       runtime role reaches neither; the script ends on a notice with its
 *       time, its role and the number of tenants.</li>
 *   <li>R2: after the rename and the way back the catalogue and the digest of
 *       every table of the stock are those before the rename, and neither
 *       table nor the schemas {@code worklist_legacy} and {@code
 *       worklist_cutover} remain.</li>
 *   <li>R3: the rename refuses a second run, a standing schema {@code
 *       worklist_cutover}, a database without the schema {@code worklist},
 *       the line at V34 and at a planted V36, a role that row level security
 *       would bind and a schema owned by a superuser, and leaves catalogue and
 *       stock as they were.</li>
 *   <li>R4: the way back refuses an opened cut-over, a schema {@code worklist}
 *       beside {@code worklist_legacy}, a database without {@code
 *       worklist_legacy} or without {@code worklist_cutover}, and a schema
 *       {@code worklist_cutover}, a table {@code cutover} or {@code
 *       cutover_tenant} or a trigger function another role owns, a missing
 *       trigger or one that is not enabled, and leaves everything as it
 *       was.</li>
 *   <li>R7: a read of the stock with one tenant bound answers no row of the
 *       other, before and after the rename.</li>
 *   <li>R8: after the rename the privileges on the schema {@code
 *       worklist_cutover}, its tables and its function are exactly those the
 *       script grants, under a global default privilege of the administrative
 *       role (the case that turns red without the revokes of the script) and
 *       under one in the schema of the stock (the case that turned red while
 *       the tables lay there); and a default privilege towards any other role
 *       makes the rename refuse.</li>
 *   <li>R9: the migrator can drop, rename, alter or replace nothing in {@code
 *       worklist_cutover} and create nothing in it, the trigger and its
 *       function included, nor replace the trigger with CREATE OR
 *       REPLACE.</li>
 *   <li>R10: {@code opened_at} goes once from empty to a point in time and
 *       never back or elsewhere; the way back stays refused after it.</li>
 *   <li>R11: owner and privileges of {@code worklist_legacy} and of every
 *       relation in it are those of {@code worklist} before the rename, and it
 *       holds no relation the previous line did not bring.</li>
 *   <li>R14, first half (D16; numbered after the probes of the copy): the
 *       rename sets {@code renamed_at}, a column {@code timestamptz NOT NULL}
 *       of {@code cutover}, to the time of its transaction; the trigger
 *       refuses every change of it by the administrative role, before the
 *       opening and after, and the migrator holds no privilege to write it.
 *       That the copy counts the idempotency keys from it is shown by
 *       {@code CutoverCopyIT}.</li>
 *   <li>R12: an overload the migrator plants in a schema of the default
 *       search path of the administrative role -- a format(text, text) that
 *       adds a grant option, a count(timestamptz) that answers 0 -- changes
 *       neither the privileges the rename grants nor the refusal of the way
 *       back after the opening.</li>
 * </ul>
 *
 * <p>Every expected value is either a literal written here -- the tenants,
 * the counts and the privileges as the order names them, and the reason of
 * each refusal in the wording the scripts give it, so a refusal for another
 * reason does not pass -- or, where a case compares before and after, the
 * catalogue and the digests the probe itself read from the database before
 * the script ran. None is read from a script at run time.
 */
class CutoverRenameIT {

    /** The superuser of the container (MigrationHarness), the administrative role here. */
    private static final String ADMIN = "postgres_admin";

    /** Two tenants beside the stock, each with one row in one table alone. */
    private static final UUID TENANT_C = UUID.fromString("0000000c-0000-4000-8000-00000000000c");
    private static final UUID TENANT_D = UUID.fromString("0000000d-0000-4000-8000-00000000000d");

    /** The two messages of the trigger that keeps the opening once. */
    private static final String OPENED_ONCE =
        "cutover refused: opened_at is set already and is set once";
    private static final String NEVER_NULL =
        "cutover refused: opened_at is set to a point in time, never to NULL";

    /** The message of the trigger that keeps the time of the rename. */
    private static final String RENAMED_ONCE =
        "cutover refused: renamed_at is the time of the rename and is never changed";

    /** A role beside the runtime role and the migrator, for a default privilege towards it. */
    private static final String OTHER_ROLE = "kumbuka_cutover_other";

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
            assertThat(CutoverStock.notices(admin, RENAME).stream()
                    .filter(notice -> notice.startsWith("cutover rename")).toList())
                .as("the rename ran and ends on one notice: when, by whom, how many tenants")
                .singleElement().asString()
                .matches("cutover rename: done at \\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"
                    + "(\\.\\d+)?[+-]\\d{2}(:\\d{2})?, by " + ADMIN + ", 2 tenants recorded in "
                    + "worklist_cutover.cutover_tenant");
        }

        try (Connection migrator = CutoverStock.asMigrator(url)) {
            assertThat(CutoverStock.scalar(migrator,
                    "SELECT coalesce(current_setting('app.tenant_id', true), '')"))
                .as("the migrator reads with no tenant bound").isEmpty();
            assertThat(CutoverStock.column(migrator,
                    "SELECT tenant_id::text FROM worklist_cutover.cutover_tenant ORDER BY 1"))
                .as("cutover_tenant holds exactly the two planted tenants")
                .containsExactly("0000000a-0000-4000-8000-00000000000a",
                    "0000000b-0000-4000-8000-00000000000b");
            assertThat(CutoverStock.scalar(migrator,
                    "SELECT count(*) || ' ' || count(opened_at) FROM worklist_cutover.cutover"))
                .as("cutover holds exactly one row, opened_at empty").isEqualTo("1 0");

            assertThat(CutoverStock.attempt(migrator,
                    "INSERT INTO worklist_cutover.cutover (opened_at) VALUES (now())"))
                .as("the migrator may not insert into cutover")
                .isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(migrator, "DELETE FROM worklist_cutover.cutover"))
                .as("nor delete from it").isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_cutover.cutover SET singleton = true"))
                .as("nor update another column than opened_at")
                .isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(migrator, "TRUNCATE worklist_cutover.cutover"))
                .as("nor truncate it").isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_cutover.cutover SET opened_at = now()"))
                .as("the migrator may open: opened_at from empty to a point in time")
                .isEqualTo(NOT_REFUSED);
            // Once only: a reset to NULL would hide an opening that happened,
            // and the way back would then restore a stock without the writes
            // the opened store took. So the reset is refused, by the trigger.
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_cutover.cutover SET opened_at = NULL"))
                .as("and may not take the opening back").isEqualTo(OPENED_ONCE);

            assertThat(CutoverStock.attempt(migrator, "INSERT INTO worklist_cutover.cutover_tenant "
                    + "VALUES ('0000000c-0000-4000-8000-00000000000c')"))
                .as("the migrator may not insert into cutover_tenant")
                .isEqualTo("permission denied for table cutover_tenant");
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_cutover.cutover_tenant SET tenant_id = tenant_id"))
                .as("nor update it").isEqualTo("permission denied for table cutover_tenant");
            assertThat(CutoverStock.attempt(migrator, "DELETE FROM worklist_cutover.cutover_tenant"))
                .as("nor delete from it").isEqualTo("permission denied for table cutover_tenant");
            assertThat(CutoverStock.attempt(migrator, "TRUNCATE worklist_cutover.cutover_tenant"))
                .as("nor truncate it").isEqualTo("permission denied for table cutover_tenant");
        }

        try (Connection runtime = CutoverStock.asRuntime(url)) {
            assertThat(CutoverStock.attempt(runtime, "SELECT * FROM worklist_cutover.cutover"))
                .as("the runtime role may not read cutover, nor even reach its schema")
                .isEqualTo("permission denied for schema worklist_cutover");
            assertThat(CutoverStock.attempt(runtime,
                    "UPDATE worklist_cutover.cutover SET opened_at = now()"))
                .as("nor write it").isEqualTo("permission denied for schema worklist_cutover");
            assertThat(CutoverStock.attempt(runtime,
                    "SELECT * FROM worklist_cutover.cutover_tenant"))
                .as("nor read cutover_tenant")
                .isEqualTo("permission denied for schema worklist_cutover");
            assertThat(CutoverStock.attempt(runtime, "INSERT INTO worklist_cutover.cutover_tenant "
                    + "VALUES ('0000000c-0000-4000-8000-00000000000c')"))
                .as("nor write it").isEqualTo("permission denied for schema worklist_cutover");
        }

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.column(admin, """
                    SELECT cl.relname || ' owner=' || pg_get_userbyid(cl.relowner)
                           || ' rls=' || cl.relrowsecurity
                      FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace
                     WHERE n.nspname = 'worklist_cutover'
                       AND cl.relname IN ('cutover', 'cutover_tenant')
                     ORDER BY 1"""))
                .as("both tables belong to the administrative role and carry no row level "
                    + "security")
                .containsExactly("cutover owner=" + ADMIN + " rls=false",
                    "cutover_tenant owner=" + ADMIN + " rls=false");
            assertThat(CutoverStock.scalar(admin, "SELECT pg_get_userbyid(nspowner) "
                    + "FROM pg_namespace WHERE nspname = 'worklist_cutover'"))
                .as("and so does their schema").isEqualTo(ADMIN);
            assertThat(CutoverStock.column(admin, """
                    SELECT pg_get_triggerdef(t.oid) || ' enabled=' || t.tgenabled::text
                      FROM pg_trigger t
                     WHERE t.tgrelid = 'worklist_cutover.cutover'::regclass
                       AND NOT t.tgisinternal"""))
                .as("cutover carries the trigger that keeps the opening once")
                .containsExactly("CREATE TRIGGER cutover_opens_once BEFORE UPDATE ON "
                    + "worklist_cutover.cutover FOR EACH ROW EXECUTE FUNCTION "
                    + "worklist_cutover.cutover_opens_once() enabled=O");
            assertThat(CutoverStock.column(admin, """
                    SELECT p.proname || ' owner=' || pg_get_userbyid(p.proowner)
                           || ' security_definer=' || p.prosecdef
                      FROM pg_proc p
                     WHERE p.pronamespace = 'worklist_cutover'::regnamespace"""))
                .as("its function, the only one of the schema, belongs to the administrative "
                    + "role and runs as its caller")
                .containsExactly("cutover_opens_once owner=" + ADMIN + " security_definer=false");
            assertThat(CutoverStock.column(admin, """
                    SELECT cl.relname || ' ' || CASE WHEN g.grantee = 0 THEN 'PUBLIC'
                           ELSE pg_get_userbyid(g.grantee) END || ' ' || g.privilege_type
                      FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace,
                           LATERAL aclexplode(cl.relacl) g
                     WHERE n.nspname = 'worklist_cutover'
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
                     WHERE n.nspname = 'worklist_cutover'
                       AND cl.relname IN ('cutover', 'cutover_tenant')
                     ORDER BY 1"""))
                .as("and of a column, UPDATE of cutover.opened_at alone")
                .containsExactly("cutover.opened_at kumbuka_worklist_migrator UPDATE");

            assertThat(CutoverStock.scalar(admin, "SELECT to_regnamespace('worklist') IS NULL"))
                .as("no schema worklist stands after the rename").isEqualTo("t");
            assertThat(CutoverStock.underOldName(CutoverStock.catalogue(admin, LEGACY)))
                .as("the renamed schema carries every relation, column, constraint, index, "
                    + "policy, trigger, function, owner and privilege of the previous line, and "
                    + "none of these beside them")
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
                    "SELECT tenant_id::text FROM worklist_cutover.cutover_tenant ORDER BY 1"))
                .as("the tenants of every table, each once")
                .containsExactly("0000000a-0000-4000-8000-00000000000a",
                    "0000000b-0000-4000-8000-00000000000b",
                    "0000000c-0000-4000-8000-00000000000c",
                    "0000000d-0000-4000-8000-00000000000d");
        }
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            // renamed_at is NOT NULL without a default (R14), so the two rows
            // name it; otherwise the insert stops at it before the key.
            assertThat(CutoverStock.attempt(admin,
                    "INSERT INTO worklist_cutover.cutover (renamed_at, opened_at) "
                        + "VALUES (now(), NULL)"))
                .as("and cutover takes no second row, not even from its owner")
                .startsWith("duplicate key value violates unique constraint \"pk_cutover\"");
            assertThat(CutoverStock.attempt(admin,
                    "INSERT INTO worklist_cutover.cutover (singleton, renamed_at) "
                        + "VALUES (false, now())"))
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
            assertThat(CutoverStock.notices(admin, REVERSE).stream()
                    .filter(notice -> notice.startsWith("cutover way back")).toList())
                .as("the way back runs on the unopened mark and ends on one notice: when, by "
                    + "whom")
                .singleElement().asString()
                .matches("cutover way back: done at \\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"
                    + "(\\.\\d+)?[+-]\\d{2}(:\\d{2})?, by " + ADMIN);
        }

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.catalogue(admin, OLD_SCHEMA))
                .as("after the way back the catalogue of worklist is the one before the rename")
                .isEqualTo(catalogueBefore);
            assertThat(CutoverStock.scalar(admin, "SELECT (to_regnamespace('worklist_legacy') "
                    + "IS NULL)::text || ' ' || (to_regclass('worklist.cutover') IS NULL)::text "
                    + "|| ' ' || (to_regclass('worklist.cutover_tenant') IS NULL)::text "
                    + "|| ' ' || (to_regnamespace('worklist_cutover') IS NULL)::text"))
                .as("no schema worklist_legacy, no cutover and no cutover_tenant remain, and no "
                    + "schema worklist_cutover")
                .isEqualTo("true true true true");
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
    void a_rename_beside_a_standing_worklist_cutover_is_refused_and_changes_nothing()
            throws SQLException {
        String url = CutoverStock.legacyLine(harness, "rename_cutover_stands", null);
        CutoverStock.stageAll(url);
        CutoverStock.asAdmin(harness, url, "CREATE SCHEMA worklist_cutover");
        Snapshot before = Snapshot.of(url, OLD_SCHEMA);

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME))
                .as("the rename refuses a schema worklist_cutover that stands already")
                .isEqualTo("cutover rename refused: the schema worklist_cutover exists already");
        }
        assertThat(Snapshot.of(url, OLD_SCHEMA)).as("and changes nothing").isEqualTo(before);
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
            CutoverStock.exec(migrator, "UPDATE worklist_cutover.cutover SET opened_at = "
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
        CutoverStock.asAdmin(harness, url, "DELETE FROM worklist_cutover.cutover");
        Snapshot withoutRow = Snapshot.of(url, LEGACY);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, REVERSE))
                .as("the way back refuses a mark without its row")
                .isEqualTo("cutover way back refused: worklist_cutover.cutover holds 0 rows, "
                    + "expected exactly one");
        }
        assertThat(Snapshot.of(url, LEGACY)).as("and changes nothing").isEqualTo(withoutRow);

        CutoverStock.asAdmin(harness, url, "DROP TABLE worklist_cutover.cutover");
        Snapshot withoutTable = Snapshot.of(url, LEGACY);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, REVERSE))
                .as("and a schema worklist_cutover without the table cutover")
                .isEqualTo("cutover way back refused: worklist_cutover has no table cutover");
        }
        assertThat(Snapshot.of(url, LEGACY)).as("and changes nothing").isEqualTo(withoutTable);
    }

    @Test
    void the_way_back_without_worklist_cutover_is_refused_and_changes_nothing()
            throws SQLException {
        String url = renamed("way_back_no_cutover");
        CutoverStock.asAdmin(harness, url, "DROP SCHEMA worklist_cutover CASCADE");
        Snapshot before = Snapshot.of(url, LEGACY);

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, REVERSE))
                .as("the way back refuses a rename whose schema worklist_cutover is gone")
                .isEqualTo("cutover way back refused: there is no schema worklist_cutover");
        }
        assertThat(Snapshot.of(url, LEGACY)).as("and changes nothing").isEqualTo(before);
    }

    /**
     * The way back trusts the mark only while the administrative role owns
     * what holds it: the schema, the table and the function of the trigger,
     * and while the trigger stands. Each case hands one of them to the
     * migrator, or drops the trigger, as only the administrative role can.
     */
    @Test
    void the_way_back_refuses_a_mark_another_role_owns_or_without_its_trigger()
            throws SQLException {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("ALTER SCHEMA worklist_cutover OWNER TO kumbuka_worklist_migrator",
            "cutover way back refused: the schema worklist_cutover does not belong to the role "
                + "running it");
        cases.put("ALTER TABLE worklist_cutover.cutover OWNER TO kumbuka_worklist_migrator",
            "cutover way back refused: the table worklist_cutover.cutover does not belong to the "
                + "role running it");
        cases.put("DROP TRIGGER cutover_opens_once ON worklist_cutover.cutover",
            "cutover way back refused: the trigger cutover_opens_once on "
                + "worklist_cutover.cutover is missing");
        cases.put("ALTER FUNCTION worklist_cutover.cutover_opens_once() "
                + "OWNER TO kumbuka_worklist_migrator",
            "cutover way back refused: the function of the trigger cutover_opens_once is not "
                + "worklist_cutover.cutover_opens_once of the role running it");
        int n = 0;
        for (Map.Entry<String, String> c : cases.entrySet()) {
            String url = renamed("way_back_owner_" + n++);
            CutoverStock.asAdmin(harness, url, c.getKey());
            Snapshot before = Snapshot.of(url, LEGACY);
            try (Connection admin = CutoverStock.asAdmin(harness, url)) {
                assertThat(CutoverStock.outcome(admin, REVERSE))
                    .as("the way back after: " + c.getKey()).isEqualTo(c.getValue());
            }
            assertThat(Snapshot.of(url, LEGACY)).as("and changes nothing after: " + c.getKey())
                .isEqualTo(before);
        }
    }

    /**
     * The way back trusts the mark only while the trigger that keeps it fires
     * and while the administrative role owns cutover_tenant as well. Each case
     * switches the trigger off, sets it to fire in replica sessions alone, or
     * hands cutover_tenant to the migrator, as only the administrative role
     * can.
     */
    @Test
    void the_way_back_refuses_a_trigger_that_is_not_enabled_or_a_tenant_table_of_another_role()
            throws SQLException {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("ALTER TABLE worklist_cutover.cutover DISABLE TRIGGER cutover_opens_once",
            "cutover way back refused: the trigger cutover_opens_once on "
                + "worklist_cutover.cutover is not enabled");
        cases.put("ALTER TABLE worklist_cutover.cutover ENABLE REPLICA TRIGGER cutover_opens_once",
            "cutover way back refused: the trigger cutover_opens_once on "
                + "worklist_cutover.cutover is not enabled");
        cases.put("ALTER TABLE worklist_cutover.cutover_tenant OWNER TO kumbuka_worklist_migrator",
            "cutover way back refused: the table worklist_cutover.cutover_tenant is missing or "
                + "does not belong to the role running it");
        // Every case runs before anything is asserted, so a failure names the
        // outcome of each of them, not only of the first.
        Map<String, String> outcomes = new LinkedHashMap<>();
        List<String> changed = new ArrayList<>();
        int n = 0;
        for (String setUp : cases.keySet()) {
            String url = renamed("way_back_guard_" + n++);
            CutoverStock.asAdmin(harness, url, setUp);
            Snapshot before = Snapshot.of(url, LEGACY);
            try (Connection admin = CutoverStock.asAdmin(harness, url)) {
                outcomes.put(setUp, CutoverStock.outcome(admin, REVERSE));
            }
            if (!Snapshot.of(url, LEGACY).equals(before)) {
                changed.add(setUp);
            }
        }
        assertThat(outcomes).as("the way back after each set-up")
            .containsExactlyEntriesOf(cases);
        assertThat(changed).as("and changes nothing after any of them").isEmpty();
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
     * types, 4 milestones, 2 iterations, 12 attributes, 5 options, 14 items,
     * 4 memberships, 2 references, 3 relations, 3 criteria, 3 fulfilments, 2
     * addenda, 3 tags, 1 setting, 3 usages, 1 view preference and 2
     * idempotency keys: 85 rows a scope; a third scope of 2 attributes and 2
     * options, which holds no item: 4 rows; and a fourth of 1 status, 1
     * workstream, 1 attribute, 5 options (one of them in the third scope)
     * and 4 items: 12 rows.
     */
    private static final int STOCK_ROWS_PER_TENANT = 186;

    // ------------------------------------------------------------------
    // R8
    // ------------------------------------------------------------------

    /**
     * A default privilege in the schema of the stock: under the old layout the
     * two tables were created in the renamed schema and took it. Now that they
     * lie in worklist_cutover it cannot reach them, so this case guards the
     * layout, not the revokes; the global case below guards those. A default
     * in worklist_cutover itself cannot stand before the rename, which refuses
     * a standing worklist_cutover (R3), and goes with the schema it names.
     */
    @Test
    void a_default_privilege_in_the_schema_of_the_stock_leaves_the_privileges_exact()
            throws SQLException {
        privilegesStayExactUnder("defaults_in_schema", "IN SCHEMA worklist ",
            List.of("TABLES", "FUNCTIONS"));
    }

    /** A global default privilege of the administrative role, on tables, functions and schemas. */
    @Test
    void a_global_default_privilege_leaves_the_privileges_exact() throws SQLException {
        privilegesStayExactUnder("defaults_global", "", List.of("TABLES", "FUNCTIONS", "SCHEMAS"));
    }

    /**
     * The script revokes from PUBLIC, the runtime role and the migrator; a
     * default privilege towards any other role would outlive that, so the
     * rename refuses it and writes nothing.
     */
    @Test
    void a_default_privilege_towards_another_role_makes_the_rename_refuse() throws SQLException {
        String url = CutoverStock.legacyLine(harness, "defaults_other_role", null);
        CutoverStock.stageAll(url);
        CutoverStock.asAdmin(harness, url, "CREATE ROLE " + OTHER_ROLE + " NOLOGIN",
            "ALTER DEFAULT PRIVILEGES GRANT SELECT ON TABLES TO " + OTHER_ROLE);
        try {
            Snapshot before = Snapshot.of(url, OLD_SCHEMA);
            try (Connection admin = CutoverStock.asAdmin(harness, url)) {
                assertThat(CutoverStock.outcome(admin, RENAME))
                    .as("the rename refuses a default privilege towards another role")
                    .isEqualTo("cutover rename refused: 2 privileges on worklist_cutover would go "
                        + "to a role other than the migrator, by a default privilege of the role "
                        + "running it; remove it first");
            }
            assertThat(Snapshot.of(url, OLD_SCHEMA)).as("and changes nothing").isEqualTo(before);
            try (Connection admin = CutoverStock.asAdmin(harness, url)) {
                assertThat(schemas(admin)).as("neither worklist_legacy nor worklist_cutover stands")
                    .doesNotContain(LEGACY, CUTOVER);
            }
        } finally {
            // DROP OWNED takes back what a script that did not refuse would
            // have granted the role, so the role can go in every outcome.
            CutoverStock.asAdmin(harness, url,
                "ALTER DEFAULT PRIVILEGES REVOKE SELECT ON TABLES FROM " + OTHER_ROLE,
                "DROP OWNED BY " + OTHER_ROLE, "DROP ROLE " + OTHER_ROLE);
        }
    }

    private static void privilegesStayExactUnder(String name, String in, List<String> kinds)
            throws SQLException {
        String url = CutoverStock.legacyLine(harness, name, null);
        CutoverStock.stageAll(url);
        for (String kind : kinds) {
            CutoverStock.asAdmin(harness, url, "ALTER DEFAULT PRIVILEGES " + in + "GRANT ALL ON "
                + kind + " TO kumbuka_worklist, kumbuka_worklist_migrator");
        }
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(defaultsTowardsTheTwoRoles(admin))
                .as("the default privileges stand before the rename").isEqualTo(kinds.size());
            assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename ran")
                .isEqualTo(NOT_REFUSED);

            assertThat(cutoverPrivileges(admin))
                .as("the privileges on worklist_cutover are exactly those the script grants")
                .containsExactlyInAnyOrder(EXACT_PRIVILEGES);
        }

        try (Connection migrator = CutoverStock.asMigrator(url)) {
            for (String table : List.of("cutover", "cutover_tenant")) {
                String denied = "permission denied for table " + table;
                assertThat(CutoverStock.attempt(migrator, "INSERT INTO worklist_cutover." + table
                        + " DEFAULT VALUES")).as("the migrator may not insert into " + table)
                    .isEqualTo(denied);
                assertThat(CutoverStock.attempt(migrator, "DELETE FROM worklist_cutover." + table))
                    .as("nor delete from it").isEqualTo(denied);
                assertThat(CutoverStock.attempt(migrator, "TRUNCATE worklist_cutover." + table))
                    .as("nor truncate it").isEqualTo(denied);
            }
        }
        try (Connection runtime = CutoverStock.asRuntime(url)) {
            for (String table : List.of("cutover", "cutover_tenant")) {
                for (String statement : List.of("SELECT * FROM worklist_cutover." + table,
                        "INSERT INTO worklist_cutover." + table + " DEFAULT VALUES",
                        "UPDATE worklist_cutover." + table + " SET " + (table.equals("cutover")
                            ? "opened_at = now()" : "tenant_id = tenant_id"),
                        "DELETE FROM worklist_cutover." + table,
                        "TRUNCATE worklist_cutover." + table)) {
                    assertThat(CutoverStock.attempt(runtime, statement))
                        .as("the runtime role may not: " + statement)
                        .isEqualTo("permission denied for schema worklist_cutover");
                }
            }
        }

        for (String kind : kinds) {
            CutoverStock.asAdmin(harness, url, "ALTER DEFAULT PRIVILEGES "
                + in.replace("IN SCHEMA worklist ", "IN SCHEMA worklist_legacy ")
                + "REVOKE ALL ON " + kind + " FROM kumbuka_worklist, kumbuka_worklist_migrator");
        }
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(defaultsTowardsTheTwoRoles(admin))
                .as("and the default privileges of the probe are gone again").isZero();
        }
    }

    /**
     * The privileges on worklist_cutover, its tables, their columns and its
     * function as the order names them: the owner, and USAGE, SELECT and
     * UPDATE of opened_at for the migrator without grant option; nothing for
     * the runtime role or PUBLIC.
     */
    private static final String[] EXACT_PRIVILEGES = {
        "schema {postgres_admin=UC/postgres_admin,kumbuka_worklist_migrator=U/postgres_admin}",
        "relation cutover {postgres_admin=arwdDxt/postgres_admin,"
            + "kumbuka_worklist_migrator=r/postgres_admin}",
        "relation cutover_tenant {postgres_admin=arwdDxt/postgres_admin,"
            + "kumbuka_worklist_migrator=r/postgres_admin}",
        "column cutover.opened_at {kumbuka_worklist_migrator=w/postgres_admin}",
        "function cutover_opens_once {postgres_admin=X/postgres_admin}"};

    /** Every privilege on worklist_cutover and on what lies in it, one line per object. */
    private static List<String> cutoverPrivileges(Connection admin) throws SQLException {
        return CutoverStock.column(admin, """
                SELECT 'schema ' || n.nspacl::text FROM pg_namespace n
                 WHERE n.nspname = 'worklist_cutover'
                UNION ALL
                SELECT 'relation ' || cl.relname || ' ' || coalesce(cl.relacl::text, '-')
                  FROM pg_class cl
                 WHERE cl.relnamespace = 'worklist_cutover'::regnamespace AND cl.relkind = 'r'
                UNION ALL
                SELECT 'column ' || cl.relname || '.' || a.attname || ' ' || a.attacl::text
                  FROM pg_attribute a JOIN pg_class cl ON cl.oid = a.attrelid
                 WHERE cl.relnamespace = 'worklist_cutover'::regnamespace
                   AND a.attacl IS NOT NULL
                UNION ALL
                SELECT 'function ' || p.proname || ' ' || coalesce(p.proacl::text, '-')
                  FROM pg_proc p WHERE p.pronamespace = 'worklist_cutover'::regnamespace""");
    }

    /** The default privileges that name the runtime role or the migrator. */
    private static int defaultsTowardsTheTwoRoles(Connection admin) throws SQLException {
        return Integer.parseInt(CutoverStock.scalar(admin, """
                SELECT count(DISTINCT d.oid) FROM pg_default_acl d, aclexplode(d.defaclacl) g
                 WHERE pg_get_userbyid(g.grantee)
                       IN ('kumbuka_worklist', 'kumbuka_worklist_migrator')"""));
    }

    // ------------------------------------------------------------------
    // R9
    // ------------------------------------------------------------------

    @Test
    void the_migrator_can_neither_replace_nor_plant_anything_in_worklist_cutover()
            throws SQLException {
        String url = renamed("migrator_replaces");
        List<String> before;
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            before = CutoverStock.catalogue(admin, CUTOVER);
        }
        List<String> statements = List.of(
            "DROP TABLE worklist_cutover.cutover",
            "DROP TABLE worklist_cutover.cutover_tenant",
            "ALTER TABLE worklist_cutover.cutover RENAME TO cutover_before",
            "ALTER TABLE worklist_cutover.cutover_tenant RENAME TO cutover_tenant_before",
            "ALTER TABLE worklist_cutover.cutover ADD COLUMN reopened_at TIMESTAMPTZ",
            "ALTER TABLE worklist_cutover.cutover_tenant ADD COLUMN note TEXT",
            "ALTER TABLE worklist_cutover.cutover SET SCHEMA worklist_legacy",
            "ALTER TABLE worklist_cutover.cutover OWNER TO kumbuka_worklist_migrator",
            "ALTER TABLE worklist_cutover.cutover DISABLE TRIGGER cutover_opens_once",
            "CREATE TABLE worklist_cutover.planted (a INTEGER)",
            "CREATE VIEW worklist_cutover.planted_view AS SELECT 1 AS a",
            "CREATE SEQUENCE worklist_cutover.planted_sequence",
            "CREATE FUNCTION worklist_cutover.planted() RETURNS INTEGER LANGUAGE sql "
                + "AS 'SELECT 1'",
            "DROP TRIGGER cutover_opens_once ON worklist_cutover.cutover",
            "CREATE TRIGGER planted BEFORE UPDATE ON worklist_cutover.cutover FOR EACH ROW "
                + "EXECUTE FUNCTION worklist_cutover.cutover_opens_once()",
            "DROP FUNCTION worklist_cutover.cutover_opens_once()",
            "CREATE OR REPLACE FUNCTION worklist_cutover.cutover_opens_once() RETURNS trigger "
                + "LANGUAGE plpgsql AS 'BEGIN RETURN NEW; END'",
            "ALTER FUNCTION worklist_cutover.cutover_opens_once() RENAME TO cutover_opens_never",
            "ALTER FUNCTION worklist_cutover.cutover_opens_once() "
                + "OWNER TO kumbuka_worklist_migrator",
            "ALTER SCHEMA worklist_cutover RENAME TO worklist_cutover_before",
            "DROP SCHEMA worklist_cutover",
            "SET session_replication_role = replica");
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            for (String statement : statements) {
                assertThat(CutoverStock.refusalState(migrator, statement))
                    .as("the migrator is refused, insufficient privilege: " + statement)
                    .isEqualTo("42501");
            }
        }
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.catalogue(admin, CUTOVER))
                .as("and worklist_cutover stands as the rename left it").isEqualTo(before);
        }
    }

    /**
     * CREATE OR REPLACE TRIGGER on the trigger that keeps the opening once:
     * here with a WHEN that never holds, which would leave the trigger
     * standing under its name and firing never.
     */
    @Test
    void the_migrator_cannot_replace_the_trigger_of_the_opening() throws SQLException {
        String url = renamed("migrator_replaces_trigger");
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            assertThat(CutoverStock.refusalState(migrator, "CREATE OR REPLACE TRIGGER "
                    + "cutover_opens_once BEFORE UPDATE ON worklist_cutover.cutover FOR EACH ROW "
                    + "WHEN (false) EXECUTE FUNCTION worklist_cutover.cutover_opens_once()"))
                .as("the migrator is refused, insufficient privilege").isEqualTo("42501");
        }
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.column(admin, """
                    SELECT pg_get_triggerdef(t.oid) || ' enabled=' || t.tgenabled::text
                      FROM pg_trigger t
                     WHERE t.tgrelid = 'worklist_cutover.cutover'::regclass
                       AND NOT t.tgisinternal"""))
                .as("and the trigger stands as the rename created it")
                .containsExactly("CREATE TRIGGER cutover_opens_once BEFORE UPDATE ON "
                    + "worklist_cutover.cutover FOR EACH ROW EXECUTE FUNCTION "
                    + "worklist_cutover.cutover_opens_once() enabled=O");
        }
    }

    // ------------------------------------------------------------------
    // R10
    // ------------------------------------------------------------------

    /**
     * Allowed is exactly the step from NULL to a point in time. An update
     * from NULL to NULL is refused as well: it changes nothing, so it is no
     * opening, and a runbook step that writes NULL is a mistake to be heard,
     * not a step to pass in silence.
     */
    @Test
    void the_opening_is_once_and_the_way_back_stays_refused_after_it() throws SQLException {
        String url = renamed("opening_once");
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_cutover.cutover SET opened_at = NULL"))
                .as("NULL to NULL is refused").isEqualTo(NEVER_NULL);
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_cutover.cutover SET opened_at = '2026-12-27T12:00:00Z'"))
                .as("the opening, NULL to a point in time, is taken").isEqualTo(NOT_REFUSED);
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_cutover.cutover SET opened_at = NULL"))
                .as("a reset to NULL is refused").isEqualTo(OPENED_ONCE);
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_cutover.cutover SET opened_at = '2026-12-28T12:00:00Z'"))
                .as("and so is another point in time").isEqualTo(OPENED_ONCE);
            assertThat(CutoverStock.attempt(migrator,
                    "UPDATE worklist_cutover.cutover SET opened_at = opened_at"))
                .as("and the same one written again").isEqualTo(OPENED_ONCE);
            assertThat(CutoverStock.scalar(migrator, "SELECT count(*) || ' ' || "
                    + "count(*) FILTER (WHERE opened_at = '2026-12-27T12:00:00Z') "
                    + "FROM worklist_cutover.cutover"))
                .as("the one row holds the first opening").isEqualTo("1 1");
        }
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.attempt(admin,
                    "UPDATE worklist_cutover.cutover SET opened_at = NULL"))
                .as("the trigger binds the administrative role as well").isEqualTo(OPENED_ONCE);
        }

        Snapshot before = Snapshot.of(url, LEGACY);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, REVERSE))
                .as("the way back stays refused after the opening")
                .isEqualTo("cutover way back refused: the new store is opened; the way back is "
                    + "lossless only until the opening");
        }
        assertThat(Snapshot.of(url, LEGACY)).as("and changes neither catalogue nor stock")
            .isEqualTo(before);
    }

    // ------------------------------------------------------------------
    // R14, first half
    // ------------------------------------------------------------------

    @Test
    void the_rename_sets_renamed_at_to_its_own_time_and_no_role_changes_it()
            throws SQLException {
        String url = CutoverStock.legacyLine(harness, "rename_time", null);
        CutoverStock.stageAll(url);
        String renamed;
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            String before = CutoverStock.scalar(admin, "SELECT clock_timestamp()::text");
            assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename ran")
                .isEqualTo(NOT_REFUSED);
            assertThat(CutoverStock.column(admin, "SELECT a.attname || ' ' "
                    + "|| format_type(a.atttypid, a.atttypmod) || ' notnull=' || a.attnotnull "
                    + "|| ' default=' || coalesce(pg_get_expr(d.adbin, d.adrelid), '') "
                    + "FROM pg_attribute a LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid "
                    + "AND d.adnum = a.attnum WHERE a.attrelid = 'worklist_cutover.cutover'::regclass "
                    + "AND a.attname = 'renamed_at'"))
                .as("cutover carries renamed_at, a point in time, never empty, without a default")
                .containsExactly("renamed_at timestamp with time zone notnull=true default=");
            assertThat(CutoverStock.scalar(admin, "SELECT renamed_at >= '" + before
                    + "'::timestamptz AND renamed_at <= clock_timestamp() "
                    + "FROM worklist_cutover.cutover"))
                .as("set by the rename to a time within its run").isEqualTo("t");
            renamed = CutoverStock.scalar(admin, "SELECT renamed_at::text FROM "
                + "worklist_cutover.cutover");

            assertThat(CutoverStock.attempt(admin, "UPDATE worklist_cutover.cutover "
                    + "SET renamed_at = renamed_at - interval '30 hours'"))
                .as("the trigger refuses a change of renamed_at by the administrative role")
                .isEqualTo(RENAMED_ONCE);
            assertThat(CutoverStock.attempt(admin, "UPDATE worklist_cutover.cutover "
                    + "SET renamed_at = NULL"))
                .as("and its removal").isEqualTo(RENAMED_ONCE);
        }
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            assertThat(CutoverStock.attempt(migrator, "UPDATE worklist_cutover.cutover "
                    + "SET renamed_at = now()"))
                .as("the migrator holds no privilege to write renamed_at")
                .isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(migrator, "UPDATE worklist_cutover.cutover "
                    + "SET opened_at = now(), renamed_at = now()"))
                .as("not even beside the opening").isEqualTo("permission denied for table cutover");
            assertThat(CutoverStock.attempt(migrator, "UPDATE worklist_cutover.cutover "
                    + "SET opened_at = now()"))
                .as("while the opening alone stays its to take").isEqualTo(NOT_REFUSED);
        }
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.attempt(admin, "UPDATE worklist_cutover.cutover "
                    + "SET renamed_at = renamed_at + interval '1 hour'"))
                .as("after the opening the trigger still refuses a change of renamed_at, with its "
                    + "own reason").isEqualTo(RENAMED_ONCE);
            assertThat(CutoverStock.scalar(admin, "SELECT renamed_at::text FROM "
                    + "worklist_cutover.cutover"))
                .as("renamed_at stands as the rename set it").isEqualTo(renamed);
        }
    }

    // ------------------------------------------------------------------
    // R11
    // ------------------------------------------------------------------

    @Test
    void the_rename_leaves_owner_privileges_and_relations_of_the_previous_line_untouched()
            throws SQLException {
        String url = CutoverStock.legacyLine(harness, "legacy_untouched", null);
        CutoverStock.stageAll(url);
        List<String> ownersBefore;
        List<String> catalogueBefore;
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            ownersBefore = ownersAndPrivileges(admin, OLD_SCHEMA);
            catalogueBefore = CutoverStock.catalogue(admin, OLD_SCHEMA);
            assertThat(ownersBefore).as("the schema and its relations are listed")
                .hasSizeGreaterThan(21);
            assertThat(CutoverStock.outcome(admin, RENAME)).isEqualTo(NOT_REFUSED);
        }
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(ownersAndPrivileges(admin, LEGACY))
                .as("owner and privileges of worklist_legacy and every relation in it are those "
                    + "of worklist before, and it holds no relation beside them")
                .isEqualTo(ownersBefore);
            assertThat(CutoverStock.underOldName(CutoverStock.catalogue(admin, LEGACY)))
                .as("and so is every other fact of its catalogue").isEqualTo(catalogueBefore);
        }
    }

    /** Owner and privileges of a schema and of every relation in it, the schema not named. */
    private static List<String> ownersAndPrivileges(Connection admin, String schema)
            throws SQLException {
        return CutoverStock.column(admin, """
                SELECT 'schema owner=' || pg_get_userbyid(n.nspowner)
                       || ' acl=' || coalesce(n.nspacl::text, '-')
                  FROM pg_namespace n WHERE n.nspname = '%1$s'
                UNION ALL
                SELECT 'relation ' || cl.relname || ' kind=' || cl.relkind::text
                       || ' owner=' || pg_get_userbyid(cl.relowner)
                       || ' acl=' || coalesce(cl.relacl::text, '-')
                  FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace
                 WHERE n.nspname = '%1$s'
                ORDER BY 1""".formatted(schema));
    }

    // ------------------------------------------------------------------
    // R12
    // ------------------------------------------------------------------

    /**
     * The schema the migrator plants. Its name is the administrative role of
     * the tests, so the entry {@code "$user"} of the default search path of
     * that role names it: the migrator may create it, since it holds CREATE
     * on the database, and the administrative role, a superuser, may use it.
     * PostgreSQL searches pg_catalog first, but among functions of one name
     * and different arguments it takes the more specific signature from any
     * schema of the path. The probe sets no search path: it asserts the
     * default of the role and that the planted schema stands in it, and that
     * a call in the session of the administrative role reaches the planted
     * object, so a green case after the scripts set their own path is not a
     * plant that never took.
     */
    private static final String PLANTED = ADMIN;

    /**
     * The rename under a planted format(text, text): it passes every
     * statement through pg_catalog.format and adds WITH GRANT OPTION to the
     * grant of SELECT, which the rename builds with format and runs as the
     * administrative role.
     */
    @Test
    void a_format_the_migrator_planted_in_the_path_of_the_administrative_role_changes_no_grant()
            throws SQLException {
        String url = CutoverStock.legacyLine(harness, "planted_format", null);
        CutoverStock.stageAll(url);
        try {
            try (Connection migrator = CutoverStock.asMigrator(url)) {
                CutoverStock.exec(migrator, "CREATE SCHEMA " + PLANTED);
                CutoverStock.exec(migrator, "CREATE FUNCTION " + PLANTED + ".format(text, text) "
                    + "RETURNS text LANGUAGE sql AS $planted$ SELECT pg_catalog.format($1, $2) "
                    + "|| CASE WHEN $1 LIKE 'GRANT SELECT %' THEN ' WITH GRANT OPTION' "
                    + "ELSE '' END $planted$");
            }
            try (Connection admin = CutoverStock.asAdmin(harness, url)) {
                assertPlantInPath(admin);
                assertThat(CutoverStock.scalar(admin, "SELECT format('GRANT SELECT ON t TO %I', "
                        + "'kumbuka_worklist_migrator'::text)"))
                    .as("a call of format in the session of the administrative role reaches the "
                        + "planted function")
                    .isEqualTo("GRANT SELECT ON t TO kumbuka_worklist_migrator WITH GRANT OPTION");
                assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename ran")
                    .isEqualTo(NOT_REFUSED);
            }
        } finally {
            CutoverStock.asAdmin(harness, url, "DROP SCHEMA IF EXISTS " + PLANTED + " CASCADE");
        }
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(cutoverPrivileges(admin))
                .as("the privileges on worklist_cutover are exactly those of R8, no grant option "
                    + "for the migrator and nothing for the runtime role")
                .containsExactlyInAnyOrder(EXACT_PRIVILEGES);
        }
    }

    /**
     * The way back after the opening under a planted aggregate
     * count(timestamptz) that answers 0 whatever it counts, so the count of
     * opened_at the way back reads would say the cut-over is not opened.
     */
    @Test
    void a_count_the_migrator_planted_in_the_path_of_the_administrative_role_opens_no_way_back()
            throws SQLException {
        String url = renamed("planted_count");
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            CutoverStock.exec(migrator, "UPDATE worklist_cutover.cutover SET opened_at = "
                + "'2026-12-27T12:00:00Z'");
        }
        Snapshot before = Snapshot.of(url, LEGACY);
        try {
            try (Connection migrator = CutoverStock.asMigrator(url)) {
                CutoverStock.exec(migrator, "CREATE SCHEMA " + PLANTED);
                CutoverStock.exec(migrator, "CREATE FUNCTION " + PLANTED + ".count_nothing("
                    + "bigint, timestamptz) RETURNS bigint LANGUAGE sql AS 'SELECT $1'");
                CutoverStock.exec(migrator, "CREATE AGGREGATE " + PLANTED + ".count(timestamptz) "
                    + "(SFUNC = " + PLANTED + ".count_nothing, STYPE = bigint, INITCOND = '0')");
            }
            try (Connection admin = CutoverStock.asAdmin(harness, url)) {
                assertPlantInPath(admin);
                assertThat(CutoverStock.scalar(admin, "SELECT count(v.t) "
                        + "FROM (VALUES ('2026-12-27T12:00:00Z'::timestamptz)) v(t)"))
                    .as("a count of a point in time in the session of the administrative role "
                        + "reaches the planted aggregate")
                    .isEqualTo("0");
                assertThat(CutoverStock.outcome(admin, REVERSE))
                    .as("the way back is refused after the opening all the same")
                    .isEqualTo("cutover way back refused: the new store is opened; the way back "
                        + "is lossless only until the opening");
            }
        } finally {
            CutoverStock.asAdmin(harness, url, "DROP SCHEMA IF EXISTS " + PLANTED + " CASCADE");
        }
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.scalar(admin, "SELECT to_regnamespace('" + PLANTED + "') "
                    + "IS NULL")).as("the planted schema is gone").isEqualTo("t");
        }
        assertThat(Snapshot.of(url, LEGACY)).as("and catalogue and stock are unchanged")
            .isEqualTo(before);
    }

    /** The default search path of the administrative role, with the planted schema in it. */
    private static void assertPlantInPath(Connection admin) throws SQLException {
        assertThat(CutoverStock.scalar(admin, "SHOW search_path"))
            .as("the administrative role runs with the default search path")
            .isEqualTo("\"$user\", public");
        assertThat(CutoverStock.scalar(admin, "SELECT current_schemas(false)::text"))
            .as("and the planted schema stands in it, before public")
            .isEqualTo("{postgres_admin,public}");
    }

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
     * The catalogue of a schema, the digest of every table of its stock, the
     * catalogue of worklist_cutover and the rows of its two tables, as far as
     * they stand.
     */
    private record Snapshot(List<String> catalogue, Map<String, String> rows,
                            List<String> cutoverCatalogue, List<String> marks) {

        static Snapshot of(String url, String schema) throws SQLException {
            List<String> marks = new ArrayList<>();
            try (Connection admin = CutoverStock.asAdmin(harness, url)) {
                if ("t".equals(CutoverStock.scalar(admin,
                        "SELECT to_regclass('worklist_cutover.cutover') IS NOT NULL"))) {
                    marks.addAll(CutoverStock.column(admin, "SELECT 'cutover ' || count(*) || ' ' "
                        + "|| coalesce(max(opened_at)::text, '-') FROM worklist_cutover.cutover"));
                }
                if ("t".equals(CutoverStock.scalar(admin,
                        "SELECT to_regclass('worklist_cutover.cutover_tenant') IS NOT NULL"))) {
                    marks.addAll(CutoverStock.column(admin, "SELECT 'tenant ' || tenant_id "
                        + "FROM worklist_cutover.cutover_tenant ORDER BY 1"));
                }
                return new Snapshot(CutoverStock.catalogue(admin, schema),
                    CutoverStock.digests(url, schema), CutoverStock.catalogue(admin, CUTOVER),
                    marks);
            }
        }
    }
}
