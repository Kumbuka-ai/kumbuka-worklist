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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static ai.kumbuka.worklist.tenancy.CutoverStock.NOT_REFUSED;
import static ai.kumbuka.worklist.tenancy.CutoverStock.RENAME;
import static ai.kumbuka.worklist.tenancy.CutoverStock.SCOPE_A1;
import static ai.kumbuka.worklist.tenancy.CutoverStock.SCOPE_A2;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_A;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The refusals of the copy of the cut-over ({@code migration/cutover-copy.sql})
 * and a run that fails in its second tenant, each on a database of its own
 * with the stock of {@link CutoverStock}, renamed, and the store line built
 * beside it; the copy run with psql as the migrator, with the file of the
 * scope names of the stock but where a case names another.
 *
 * <ul>
 *   <li>R12, first half (D15): the copy refuses a run without the variable
 *       scopes or with an empty one, with a file that is not there or no
 *       file, with a line that holds no tenant and scope identifier, with a
 *       name outside the grammar of a scope name, and with two lines of one
 *       scope_id: psql ends with an error that names the reason, and no row
 *       stands in the schema worklist. It refuses a tenant one of whose
 *       scopes has no line of that tenant in the file, before it writes
 *       anything of it: the first tenant so leaves no row at all, the second
 *       leaves the first copied and itself without a row.</li>
 *   <li>R13 (D3): the copy refuses a run under a superuser and under a role
 *       that carries BYPASSRLS: psql ends with the error that names the
 *       reason, and no row stands in the schema worklist. The role with
 *       BYPASSRLS is a member of the migrator and so holds every privilege
 *       the copy needs; what stops it is the refusal, not a missing
 *       privilege. That the refusal comes before every other read is the
 *       order of the script, which the probe does not observe.</li>
 *   <li>R6: the copy refuses a run without an actor, with an empty and with a
 *       blank one, a store whose opening is set, a previous line at V34 and at
 *       V36, a store line at V7 and at a planted V9, and an empty
 *       cutover_tenant: psql ends with an error that names the reason, and no
 *       row stands in the schema worklist. So does it refuse a mark that is
 *       not one row, a failed migration in either history, a database the
 *       rename has not run on and one where the store line is not built.</li>
 *   <li>R7, second half: a run that fails in the second tenant, by a planted
 *       check that refuses its items, leaves the first tenant copied and the
 *       second as it was: empty before any run, and with the rows of the run
 *       before once one ran.</li>
 * </ul>
 *
 * <p>The rename admits the previous line at V35 alone, so the line at V34 and
 * at V36 is the history of worklist_legacy changed after the rename, by the
 * superuser: the history is what the copy reads. Every reason is the literal
 * wording migration/README.md gives it; nothing is read from the script.
 */
class CutoverCopyRefusalIT {

    private static final String ACTOR = "actor=cutover-operator";
    private static final String STOP = "ON_ERROR_STOP=1";

    /** A role beside the migrator that carries BYPASSRLS (R13). */
    private static final String BYPASS_ROLE = "kumbuka_cutover_bypass";
    private static final String BYPASS_PASSWORD = "test-only-cutover-bypass";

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
    // R12, first half
    // ------------------------------------------------------------------

    @Test
    void a_run_without_a_readable_file_of_scope_names_is_refused_and_writes_nothing()
            throws SQLException {
        String url = renamedStock("refuse_scopes");
        CutoverStock.newLine(url);
        String noScopes = "cutover copy refused: no scopes; run psql with -v scopes=<file of the "
            + "scope names, one line per scope: tenant_id, scope_id and name, separated by a tab>";
        String unreadable = "cutover copy refused: the file of the scope names given by -v scopes "
            + "is not a readable file";

        assertRefused(CutoverStock.copy(harness, "refuse_scopes", STOP, ACTOR), noScopes,
            "without the variable scopes");
        assertNothingWritten(url);
        assertRefused(CutoverStock.copy(harness, "refuse_scopes", STOP, ACTOR, "scopes="),
            noScopes, "with an empty scopes");
        assertNothingWritten(url);
        assertRefused(CutoverStock.copy(harness, "refuse_scopes", STOP, ACTOR, "scopes=  "),
            noScopes, "with a blank scopes");
        assertNothingWritten(url);
        assertRefused(CutoverStock.copy(harness, "refuse_scopes", STOP, ACTOR,
                "scopes=/tmp/no-such-file-of-scope-names.tsv"), unreadable,
            "with a file that is not there");
        assertNothingWritten(url);
        assertRefused(CutoverStock.copy(harness, "refuse_scopes", STOP, ACTOR, "scopes=/tmp"),
            unreadable, "with a directory");
        assertNothingWritten(url);
    }

    @Test
    void a_run_with_a_name_outside_the_grammar_or_a_scope_named_twice_is_refused_and_writes_nothing()
            throws SQLException {
        String url = renamedStock("refuse_scope_names");
        CutoverStock.newLine(url);
        String outside = "cutover copy refused: line 2 of the file of the scope names gives a name "
            + "outside the grammar of a scope name (1 to 63 characters of a-z, 0-9 and -, neither "
            + "beginning nor ending with -)";
        for (String name : List.of("Scope-a2", "scope_a2", "scope.a2", "-scope-a2", "scope-a2-",
                "a".repeat(64), "")) {
            List<CutoverStock.StockScope> scopes = new ArrayList<>(CutoverStock.SCOPES);
            scopes.set(1, new CutoverStock.StockScope(TENANT_A, SCOPE_A2, name));
            assertRefused(CutoverStock.copy(harness, "refuse_scope_names", STOP, ACTOR,
                    file(scopes)), outside, "with the name '" + name + "'");
            assertNothingWritten(url);
        }

        List<CutoverStock.StockScope> twice = new ArrayList<>(CutoverStock.SCOPES);
        twice.add(new CutoverStock.StockScope(TENANT_A, SCOPE_A1, "scope-a1-again"));
        assertRefused(CutoverStock.copy(harness, "refuse_scope_names", STOP, ACTOR, file(twice)),
            "cutover copy refused: line 9 of the file of the scope names names a scope_id an "
                + "earlier line names", "with the scope a1 in a second line");
        assertNothingWritten(url);

        String noIdentifier = "scopes=" + harness.file(CutoverStock.scopesFile(CutoverStock.SCOPES)
            + "not-a-tenant\t" + SCOPE_A1 + "\tscope-a1\n");
        assertRefused(CutoverStock.copy(harness, "refuse_scope_names", STOP, ACTOR, noIdentifier),
            "cutover copy refused: line 9 of the file of the scope names holds no tenant and "
                + "scope identifier", "with a line that names no tenant");
        assertNothingWritten(url);
    }

    @Test
    void a_tenant_with_a_scope_the_file_does_not_name_is_refused_before_it_is_written()
            throws SQLException {
        String url = renamedStock("refuse_unnamed");
        CutoverStock.newLine(url);
        String unnamedOfA = "cutover copy refused: the file of the scope names has no line of the "
            + "tenant " + TENANT_A + " for 1 of its scopes in worklist_legacy";

        List<CutoverStock.StockScope> withoutA2 = new ArrayList<>(CutoverStock.SCOPES);
        withoutA2.remove(1);
        assertRefusedInTenant(CutoverStock.copy(harness, "refuse_unnamed", STOP, ACTOR,
            file(withoutA2)), unnamedOfA, "without the line of a2");
        assertNothingWritten(url);

        List<CutoverStock.StockScope> a2UnderB = new ArrayList<>(CutoverStock.SCOPES);
        a2UnderB.set(1, new CutoverStock.StockScope(TENANT_B, SCOPE_A2, "scope-a2"));
        assertRefusedInTenant(CutoverStock.copy(harness, "refuse_unnamed", STOP, ACTOR,
            file(a2UnderB)), unnamedOfA, "with the line of a2 under tenant B, which counts for B "
            + "alone");
        assertNothingWritten(url);

        List<CutoverStock.StockScope> withoutB2 = new ArrayList<>(CutoverStock.SCOPES);
        withoutB2.remove(5);
        MigrationHarness.Psql second = CutoverStock.copy(harness, "refuse_unnamed", STOP, ACTOR,
            file(withoutB2));
        assertThat(second.exitCode()).as("without the line of b2 the run fails").isNotZero();
        assertThat(CutoverStock.error(second.stderr())).as("in tenant B")
            .isEqualTo("cutover copy refused: the file of the scope names has no line of the "
                + "tenant " + TENANT_B + " for 1 of its scopes in worklist_legacy");
        assertThat(count(url, TENANT_A, "worklist.item")).as("the tenant before is copied")
            .isEqualTo("32");
        assertThat(CutoverStock.digests(url, "worklist").entrySet().stream()
                .filter(e -> e.getKey().endsWith("@" + TENANT_B))
                .filter(e -> !e.getValue().equals("0:")).map(Map.Entry::getKey).toList())
            .as("and tenant B holds no row").isEmpty();
    }

    // ------------------------------------------------------------------
    // R13
    // ------------------------------------------------------------------

    @Test
    void a_run_as_a_superuser_or_a_role_with_bypassrls_is_refused_and_writes_nothing()
            throws SQLException, IOException, InterruptedException {
        String url = renamedStock("refuse_role");
        CutoverStock.newLine(url);
        String refused = "cutover copy refused: the role running it is a superuser or carries "
            + "BYPASSRLS, so row level security would not bind the copy; run it as the migrator";

        assertRefused(harness.psql("refuse_role", harness.username(), harness.password(),
                CutoverStock.script(CutoverStock.COPY), STOP, ACTOR, scopes()), refused,
            "as the superuser of the container");
        assertNothingWritten(url);

        CutoverStock.asAdmin(harness, url, "CREATE ROLE " + BYPASS_ROLE + " LOGIN NOSUPERUSER "
            + "BYPASSRLS PASSWORD '" + BYPASS_PASSWORD + "' IN ROLE " + CutoverStock.MIGRATOR);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.column(admin, "SELECT r.rolsuper || ' ' || r.rolbypassrls || ' '"
                    + " || pg_has_role(r.oid, '" + CutoverStock.MIGRATOR + "', 'USAGE') "
                    + "FROM pg_roles r WHERE r.rolname = '" + BYPASS_ROLE + "'"))
                .as("a role that is no superuser, carries BYPASSRLS and holds what the migrator "
                    + "holds").containsExactly("false true true");
        }
        assertRefused(harness.psql("refuse_role", BYPASS_ROLE, BYPASS_PASSWORD,
                CutoverStock.script(CutoverStock.COPY), STOP, ACTOR, scopes()), refused,
            "as a role with BYPASSRLS");
        assertNothingWritten(url);
    }

    @Test
    void a_run_without_an_actor_or_against_an_opened_store_is_refused_and_writes_nothing()
            throws SQLException {
        String url = renamedStock("refuse_run");
        CutoverStock.newLine(url);
        String noActor = "cutover copy refused: no actor; run psql with -v actor=<identity of the "
            + "person running the cut-over>";

        assertRefused(CutoverStock.copy(harness, "refuse_run", STOP, scopes()), noActor,
            "without the variable actor");
        assertNothingWritten(url);
        assertRefused(CutoverStock.copy(harness, "refuse_run", STOP, "actor=", scopes()), noActor,
            "with an empty actor");
        assertNothingWritten(url);
        assertRefused(CutoverStock.copy(harness, "refuse_run", STOP, "actor=   ", scopes()),
            noActor, "with a blank actor");
        assertNothingWritten(url);

        try (Connection migrator = CutoverStock.asMigrator(url)) {
            CutoverStock.exec(migrator, "UPDATE worklist_cutover.cutover SET opened_at = now()");
        }
        assertRefused(CutoverStock.copy(harness, "refuse_run", STOP, ACTOR, scopes()),
            "cutover copy refused: the store is opened (worklist_cutover.cutover.opened_at is set)",
            "against an opened store");
        assertNothingWritten(url);
    }

    @Test
    void a_run_against_the_previous_line_at_v34_or_v36_is_refused_and_writes_nothing()
            throws SQLException {
        String at34 = renamedStock("refuse_legacy_34");
        CutoverStock.newLine(at34);
        try (Connection admin = CutoverStock.asAdmin(harness, at34)) {
            CutoverStock.exec(admin,
                "DELETE FROM worklist_legacy.flyway_schema_history WHERE version = '35'");
        }
        assertRefused(CutoverStock.copy(harness, "refuse_legacy_34", STOP, ACTOR, scopes()),
            "cutover copy refused: the schema worklist_legacy stands at version 34, expected 35",
            "against the previous line at V34");
        assertNothingWritten(at34);

        String at36 = renamedStock("refuse_legacy_36");
        CutoverStock.newLine(at36);
        try (Connection admin = CutoverStock.asAdmin(harness, at36)) {
            CutoverStock.exec(admin, "INSERT INTO worklist_legacy.flyway_schema_history "
                + "(installed_rank, version, description, type, script, checksum, installed_by, "
                + "execution_time, success) SELECT max(installed_rank) + 1, '36', 'planted', "
                + "'SQL', 'V36__planted.sql', 0, 'probe', 0, true "
                + "FROM worklist_legacy.flyway_schema_history");
        }
        assertRefused(CutoverStock.copy(harness, "refuse_legacy_36", STOP, ACTOR, scopes()),
            "cutover copy refused: the schema worklist_legacy stands at version 36, expected 35",
            "against the previous line at V36");
        assertNothingWritten(at36);
    }

    @Test
    void a_run_against_the_store_line_at_v7_or_a_planted_v9_is_refused_and_writes_nothing()
            throws SQLException, IOException {
        String at7 = renamedStock("refuse_new_7");
        CutoverStock.newLine(at7, "7");
        assertRefused(CutoverStock.copy(harness, "refuse_new_7", STOP, ACTOR, scopes()),
            "cutover copy refused: the schema worklist stands at version 7, expected 8",
            "against the store line at V7");
        assertNothingWritten(at7);

        Path planted = Files.createTempDirectory("store-line-v9");
        Files.writeString(planted.resolve("V9__planted.sql"),
            "COMMENT ON SCHEMA worklist IS 'a version after the line';\n");
        String at9 = renamedStock("refuse_new_9");
        CutoverStock.newLine(at9, null, "filesystem:" + planted.toAbsolutePath());
        assertRefused(CutoverStock.copy(harness, "refuse_new_9", STOP, ACTOR, scopes()),
            "cutover copy refused: the schema worklist stands at version 9, expected 8",
            "against the store line at a planted V9");
        assertNothingWritten(at9);
    }

    @Test
    void a_run_with_an_empty_cutover_tenant_is_refused_and_writes_nothing() throws SQLException {
        String url = CutoverStock.legacyLine(harness, "refuse_no_tenant", null);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename of a line without "
                + "stock ran").isEqualTo(NOT_REFUSED);
        }
        CutoverStock.newLine(url);
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            assertThat(CutoverStock.scalar(migrator,
                    "SELECT count(*) FROM worklist_cutover.cutover_tenant"))
                .as("the rename recorded no tenant").isEqualTo("0");
        }
        assertRefused(CutoverStock.copy(harness, "refuse_no_tenant", STOP, ACTOR, scopes()),
            "cutover copy refused: worklist_cutover.cutover_tenant holds no tenant",
            "with an empty cutover_tenant");
        assertNothingWritten(url);
    }

    @Test
    void a_run_against_a_mark_or_a_history_not_as_the_cutover_leaves_them_is_refused()
            throws SQLException {
        String noMark = renamedStock("refuse_no_mark");
        CutoverStock.newLine(noMark);
        try (Connection admin = CutoverStock.asAdmin(harness, noMark)) {
            CutoverStock.exec(admin, "DELETE FROM worklist_cutover.cutover");
        }
        assertRefused(CutoverStock.copy(harness, "refuse_no_mark", STOP, ACTOR, scopes()),
            "cutover copy refused: worklist_cutover.cutover holds 0 rows, expected 1",
            "against a mark without its row");
        assertNothingWritten(noMark);

        String failedOld = renamedStock("refuse_failed_legacy");
        CutoverStock.newLine(failedOld);
        try (Connection admin = CutoverStock.asAdmin(harness, failedOld)) {
            CutoverStock.exec(admin, "UPDATE worklist_legacy.flyway_schema_history "
                + "SET success = false WHERE version = '35'");
        }
        assertRefused(CutoverStock.copy(harness, "refuse_failed_legacy", STOP, ACTOR, scopes()),
            "cutover copy refused: worklist_legacy.flyway_schema_history records a failed "
                + "migration", "against a failed migration of the previous line");
        assertNothingWritten(failedOld);

        String failedNew = renamedStock("refuse_failed_new");
        CutoverStock.newLine(failedNew);
        try (Connection admin = CutoverStock.asAdmin(harness, failedNew)) {
            CutoverStock.exec(admin, "UPDATE worklist.flyway_schema_history "
                + "SET success = false WHERE version = '8'");
        }
        assertRefused(CutoverStock.copy(harness, "refuse_failed_new", STOP, ACTOR, scopes()),
            "cutover copy refused: worklist.flyway_schema_history records a failed migration",
            "against a failed migration of the store line");
        assertNothingWritten(failedNew);

        String unrenamed = CutoverStock.legacyLine(harness, "refuse_unrenamed", null);
        CutoverStock.stageAll(unrenamed);
        Map<String, String> stock = CutoverStock.digests(unrenamed, "worklist");
        assertRefused(CutoverStock.copy(harness, "refuse_unrenamed", STOP, ACTOR, scopes()),
            "cutover copy refused: there is no schema worklist_cutover with the tables cutover "
                + "and cutover_tenant; run cutover-rename.sql first",
            "on a database the rename has not run on");
        assertThat(CutoverStock.digests(unrenamed, "worklist"))
            .as("and leaves the schema worklist of the previous line as it was").isEqualTo(stock);

        String unbuilt = renamedStock("refuse_unbuilt");
        assertRefused(CutoverStock.copy(harness, "refuse_unbuilt", STOP, ACTOR, scopes()),
            "cutover copy refused: there is no schema worklist with its flyway_schema_history; "
                + "start the image of the store line first",
            "where the store line is not built");
    }

    @Test
    void a_run_that_fails_in_the_second_tenant_leaves_the_first_copied_and_the_second_untouched()
            throws SQLException {
        String url = renamedStock("abort_second");
        CutoverStock.newLine(url);
        String plant = "ALTER TABLE worklist.item ADD CONSTRAINT planted_refuses_b "
            + "CHECK (tenant_id <> '" + TENANT_B + "') NOT VALID";
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            CutoverStock.exec(admin, plant);
        }

        MigrationHarness.Psql failed = CutoverStock.copy(harness, "abort_second", STOP, ACTOR,
            scopes());
        assertThat(failed.exitCode()).as("the run fails").isNotZero();
        assertThat(CutoverStock.error(failed.stderr())).as("in the second tenant, at the planted "
            + "check").contains("planted_refuses_b");
        assertThat(count(url, TENANT_A, "worklist.item")).as("the first tenant is copied")
            .isEqualTo("32");
        assertThat(CutoverStock.digests(url, "worklist").entrySet().stream()
                .filter(e -> e.getKey().endsWith("@" + TENANT_B))
                .filter(e -> !e.getValue().equals("0:")).map(Map.Entry::getKey).toList())
            .as("and the second holds no row").isEmpty();
        assertThat(CutoverStock.report(failed.stdout()).stream()
                .filter(line -> !line.get(2).equals("head")).map(line -> line.get(1))
                .distinct().toList())
            .as("the report names, beside its head, the tenant it finished, and no run")
            .containsExactly(TENANT_A.toString());

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            CutoverStock.exec(admin, "ALTER TABLE worklist.item DROP CONSTRAINT planted_refuses_b");
        }
        MigrationHarness.Psql whole = CutoverStock.copy(harness, "abort_second", STOP, ACTOR,
            scopes());
        assertThat(whole.exitCode()).as("without the check the run copies both: "
            + whole.stderr()).isZero();
        Map<String, String> secondBefore = digestsOf(url, TENANT_B);
        Map<String, List<String>> firstBefore = CutoverContent.of(url, TENANT_A);
        assertThat(secondBefore.get("item@" + TENANT_B)).as("the second tenant holds its items")
            .startsWith("32:");

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            CutoverStock.exec(admin, plant);
        }
        MigrationHarness.Psql again = CutoverStock.copy(harness, "abort_second", STOP, ACTOR,
            scopes());
        assertThat(again.exitCode()).as("a further run fails in the second tenant").isNotZero();
        assertThat(digestsOf(url, TENANT_B)).as("and leaves every row of the second tenant as "
            + "the run before wrote it, its keys included").isEqualTo(secondBefore);
        assertThat(CutoverContent.of(url, TENANT_A)).as("while the first is copied again, with "
            + "the same rows").isEqualTo(firstBefore);
    }

    // ------------------------------------------------------------------
    // Mechanics
    // ------------------------------------------------------------------

    /** A database with the stock planted and renamed; the store line is the case's. */
    private static String renamedStock(String database) throws SQLException {
        String url = CutoverStock.legacyLine(harness, database, null);
        CutoverStock.stageAll(url);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename ran")
                .isEqualTo(NOT_REFUSED);
        }
        return url;
    }

    private static void assertRefused(MigrationHarness.Psql run, String reason, String when) {
        assertThat(run.exitCode()).as("the copy " + when + " ends with an error").isNotZero();
        assertThat(CutoverStock.error(run.stderr())).as("naming the reason, " + when)
            .isEqualTo(reason);
        assertThat(CutoverStock.report(run.stdout())).as("and reports no tenant").isEmpty();
    }

    /** A refusal inside the first tenant: the report holds its head, and no tenant. */
    private static void assertRefusedInTenant(MigrationHarness.Psql run, String reason,
                                              String when) {
        assertThat(run.exitCode()).as("the copy " + when + " ends with an error").isNotZero();
        assertThat(CutoverStock.error(run.stderr())).as("naming the reason, " + when)
            .isEqualTo(reason);
        assertThat(CutoverStock.report(run.stdout()).stream()
                .map(line -> line.get(1) + " " + line.get(2)).distinct().toList())
            .as("and reports its head, and no tenant").containsExactly("run head");
    }

    /** The psql variable of the file of the scope names of the stock. */
    private static String scopes() {
        return CutoverStock.scopes(harness);
    }

    /** The psql variable of a file of the scope names with the scopes given. */
    private static String file(List<CutoverStock.StockScope> scopes) {
        return "scopes=" + harness.file(CutoverStock.scopesFile(scopes));
    }

    /** No table of the schema worklist holds a row of either tenant. */
    private static void assertNothingWritten(String url) throws SQLException {
        Map<String, String> digests = CutoverStock.digests(url, "worklist");
        assertThat(digests.keySet()).as("the store line stands, with its tables")
            .contains("item@" + TENANT_A, "item@" + TENANT_B);
        assertThat(digests.entrySet().stream()
                .filter(e -> e.getKey().contains("@"))
                .filter(e -> !e.getValue().equals("0:"))
                .map(Map.Entry::getKey).toList())
            .as("and no row in worklist").isEmpty();
    }

    private static Map<String, String> digestsOf(String url, UUID tenant) throws SQLException {
        Map<String, String> digests = new java.util.TreeMap<>(CutoverStock.digests(url, "worklist"));
        digests.keySet().removeIf(key -> !key.endsWith("@" + tenant));
        return digests;
    }

    private static String count(String url, UUID tenant, String table) throws SQLException {
        try (Connection c = CutoverStock.asMigrator(url)) {
            CutoverStock.bind(c, tenant);
            return CutoverStock.scalar(c, "SELECT count(*) FROM " + table);
        }
    }
}
