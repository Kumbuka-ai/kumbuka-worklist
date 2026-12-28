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
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

import static ai.kumbuka.worklist.tenancy.CutoverStock.NOT_REFUSED;
import static ai.kumbuka.worklist.tenancy.CutoverStock.RENAME;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_A;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * R10, the two catalogue tests of the copy (D11, S1), against the rules of
 * {@code migration/cutover-rules.md}, which the tests read as a reader reads
 * them: every line of a table there that begins with a table name in
 * backticks, its first three cells.
 *
 * <ul>
 *   <li>(a) Every column of every table of the previous line at V35, read
 *       from the catalogue of the applied line, has a rule there, one of
 *       {@code same}, {@code mapped}, {@code not carried} or a decision D5 to
 *       D14; and every rule names a column the catalogue holds. Shown red by
 *       a column planted on {@code item}.</li>
 *   <li>(b) Every table of the store line at V8, read from the catalogue, is
 *       {@code copied}, {@code starts empty} or Flyway's history ({@code
 *       D11}), and every column of a copied table is {@code written}, a
 *       {@code new key}, left to its {@code default} or {@code generated};
 *       every entry names a table or column the catalogue holds. A run of the
 *       copy over the stock shows it: every copied table is counted in the
 *       report and holds rows of the tenant, every table that starts empty is
 *       counted with none. Shown red by a planted table and a planted
 *       column.</li>
 *   <li>(b), the emptying: before that run, every table of the store
 *       line holds rows of both tenants of the stock, planted by a first run
 *       of the copy and, in the one table the copy leaves empty
 *       ({@code idempotency_key}), by an insert; after the run no planted row
 *       is left in any table. A row is told by the transaction that wrote it
 *       ({@code xmin}): the copy deletes and writes again, so a row it wrote
 *       in an earlier run is gone and its successor carries the new
 *       transaction, whatever its content. Shown red by a planted table that
 *       holds a row of a tenant and that the copy does not empty.</li>
 * </ul>
 *
 * <p>Both tests read the catalogue and the file, never the script.
 */
class CutoverRulesIT {

    private static final Path RULES = Path.of("..", "migration", "cutover-rules.md");
    private static final String PREVIOUS = "## The previous line at V35";
    private static final String STORE = "## The store line at V8";

    private static final Set<String> RULE_WORDS = Set.of("same", "mapped", "not carried",
        "D5", "D6", "D7", "D8", "D9", "D10", "D11", "D12", "D13", "D14");
    private static final Set<String> TABLE_TREATMENTS = Set.of("copied", "starts empty", "D11");
    private static final Set<String> COLUMN_TREATMENTS =
        Set.of("written", "new key", "default", "generated");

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
    // (a)
    // ------------------------------------------------------------------

    @Test
    void every_column_of_the_previous_line_has_a_rule_and_a_planted_one_has_none()
            throws SQLException, IOException {
        String url = CutoverStock.legacyLine(harness, "rules_previous", null);
        List<List<String>> rules = entries(PREVIOUS);
        assertThat(rules).as("the rules name every column of the previous line").hasSize(227);
        assertThat(rules.stream().filter(rule -> !RULE_WORDS.contains(rule.get(2)))
                .map(rule -> rule.get(0) + "." + rule.get(1) + ": " + rule.get(2)).toList())
            .as("each rule is same, mapped, not carried or a decision D5 to D14").isEmpty();
        Set<String> ruled = new TreeSet<>();
        for (List<String> rule : rules) {
            assertThat(ruled.add(rule.get(0) + "." + rule.get(1)))
                .as("one rule per column: " + rule).isTrue();
        }

        Set<String> columns = columns(url, "worklist");
        assertThat(missing(columns, ruled)).as("every column of the previous line at V35 has a "
            + "rule").isEmpty();
        assertThat(missing(ruled, columns)).as("and every rule names a column of the line")
            .isEmpty();

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            CutoverStock.exec(admin, "ALTER TABLE worklist.item ADD COLUMN planted_without_rule "
                + "text");
        }
        assertThat(missing(columns(url, "worklist"), ruled))
            .as("the red state: a column planted without a rule is the one the test names")
            .containsExactly("item.planted_without_rule");
    }

    // ------------------------------------------------------------------
    // (b)
    // ------------------------------------------------------------------

    @Test
    void every_table_and_column_of_the_store_line_is_written_or_starts_empty_and_planted_ones_are_not()
            throws SQLException, IOException {
        String url = CutoverStock.legacyLine(harness, "rules_store", null);
        CutoverStock.stageAll(url);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename ran")
                .isEqualTo(NOT_REFUSED);
        }
        CutoverStock.newLine(url);

        Map<String, String> tables = new LinkedHashMap<>();
        Set<String> declared = new TreeSet<>();
        for (List<String> entry : entries(STORE)) {
            if (entry.get(1).isEmpty()) {
                assertThat(tables.put(entry.get(0), entry.get(2)))
                    .as("one treatment per table: " + entry).isNull();
                assertThat(TABLE_TREATMENTS).as("the treatment of " + entry.get(0))
                    .contains(entry.get(2));
            } else {
                assertThat(declared.add(entry.get(0) + "." + entry.get(1)))
                    .as("one treatment per column: " + entry).isTrue();
                assertThat(COLUMN_TREATMENTS).as("the treatment of " + entry.get(0) + "."
                    + entry.get(1)).contains(entry.get(2));
                assertThat(tables.get(entry.get(0))).as("a column is declared under its copied "
                    + "table: " + entry).isEqualTo("copied");
            }
        }
        assertThat(tables).as("the store line at V8 has 33 tables").hasSize(33);

        assertThat(missing(tablesOf(url), tables.keySet())).as("every table of the store line "
            + "is copied, starts empty or is Flyway's history").isEmpty();
        assertThat(missing(tables.keySet(), tablesOf(url))).as("and every declared table is one "
            + "of the line").isEmpty();
        Set<String> copiedColumns = copiedColumns(url, tables);
        assertThat(missing(copiedColumns, declared)).as("every column of a copied table is "
            + "written, a new key, left to its default or generated").isEmpty();
        assertThat(missing(declared, copiedColumns)).as("and every declared column is one of the "
            + "line").isEmpty();

        MigrationHarness.Psql planting = CutoverStock.copy(harness, "rules_store",
            "ON_ERROR_STOP=1", "actor=cutover-operator", CutoverStock.scopes(harness));
        assertThat(planting.exitCode()).as("a first run plants rows: " + planting.stderr())
            .isZero();
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
                CutoverStock.bind(migrator, tenant);
                CutoverStock.exec(migrator, "INSERT INTO worklist.idempotency_key (tenant_id, "
                    + "scope_id, idempotency_key, call_name, argument_digest, produced_view, "
                    + "produced_number, first_seen_at) VALUES ('" + tenant + "', '" + tenant
                    + "', 'planted', 'create', 'planted', 'item', 1, now())");
            }
        }
        Map<String, Map<String, Set<String>>> planted = plantedRows(url);
        assertThat(planted.keySet()).as("rows are planted in every table of the store line but "
            + "Flyway's history").hasSize(32);
        assertThat(planted.entrySet().stream()
                .filter(table -> !table.getValue().keySet().equals(
                    Set.of(TENANT_A.toString(), TENANT_B.toString())))
                .map(Map.Entry::getKey).toList())
            .as("each of them holds rows of both tenants of the stock").isEmpty();

        MigrationHarness.Psql run = CutoverStock.copy(harness, "rules_store", "ON_ERROR_STOP=1",
            "actor=cutover-operator", CutoverStock.scopes(harness));
        assertThat(run.exitCode()).as("the copy ran: " + run.stderr()).isZero();
        assertThat(remaining(url, planted)).as("and after the run no planted row is left in any "
            + "table: the copy empties each for every tenant before it writes").isEmpty();
        Map<String, Long> counted = new LinkedHashMap<>();
        for (List<String> line : CutoverStock.report(run.stdout())) {
            if (line.get(1).equals(TENANT_A.toString()) && line.get(2).equals("table new")) {
                counted.put(line.get(3), Long.parseLong(line.get(4)));
            }
        }
        for (Map.Entry<String, String> table : tables.entrySet()) {
            switch (table.getValue()) {
                case "copied" -> {
                    assertThat(counted.get(table.getKey())).as("the copy counts " + table.getKey()
                        + " and writes rows of the tenant into it").isNotNull().isPositive();
                    assertThat(rowsOf(url, table.getKey())).as("which stand in the table")
                        .isEqualTo(counted.get(table.getKey()));
                }
                case "starts empty" -> {
                    assertThat(counted.get(table.getKey())).as("the copy counts " + table.getKey()
                        + ", and it is empty").isZero();
                    assertThat(rowsOf(url, table.getKey())).isZero();
                }
                default -> assertThat(counted).as("Flyway's history is no table of a tenant")
                    .doesNotContainKey(table.getKey());
            }
        }

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            CutoverStock.exec(admin, "CREATE TABLE worklist.planted_table (tenant_id uuid, "
                + "scope_id uuid)");
            CutoverStock.exec(admin, "ALTER TABLE worklist.item ADD COLUMN planted_column text");
        }
        assertThat(missing(tablesOf(url), tables.keySet()))
            .as("the red state: a planted table is the one the test names")
            .containsExactly("planted_table");
        assertThat(missing(copiedColumns(url, tables), declared))
            .as("and a column planted on a copied table").containsExactly("item.planted_column");

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            CutoverStock.exec(admin, "INSERT INTO worklist.planted_table (tenant_id, scope_id) "
                + "VALUES ('" + TENANT_A + "', '" + TENANT_A + "')");
        }
        Map<String, Map<String, Set<String>>> plantedAgain = plantedRows(url);
        MigrationHarness.Psql again = CutoverStock.copy(harness, "rules_store", "ON_ERROR_STOP=1",
            "actor=cutover-operator", CutoverStock.scopes(harness));
        assertThat(again.exitCode()).as("the copy ran beside the planted table: "
            + again.stderr()).isZero();
        assertThat(remaining(url, plantedAgain))
            .as("the red state: the planted table, which the copy does not empty, is the one "
                + "whose planted row is left").containsExactly("planted_table");
    }

    // ------------------------------------------------------------------
    // Mechanics
    // ------------------------------------------------------------------

    /**
     * The entries of one section of the rules: the lines of its tables that
     * begin with a table name in backticks, as their first three cells,
     * without the backticks.
     */
    private static List<List<String>> entries(String section) throws IOException {
        assertThat(RULES).as("the rules lie beside the script").isRegularFile();
        List<List<String>> entries = new ArrayList<>();
        boolean inside = false;
        for (String line : Files.readAllLines(RULES)) {
            if (line.startsWith("## ")) {
                inside = line.equals(section);
                continue;
            }
            if (inside && line.startsWith("| `")) {
                String[] cells = line.split("\\|", -1);
                entries.add(List.of(cell(cells[1]), cell(cells[2]), cells[3].strip()));
            }
        }
        return entries;
    }

    private static String cell(String raw) {
        return raw.strip().replace("`", "");
    }

    /** What {@code all} holds that {@code known} does not, sorted. */
    private static List<String> missing(Set<String> all, Set<String> known) {
        return all.stream().filter(name -> !known.contains(name)).sorted().toList();
    }

    /** Every column of every base table of a schema, as {@code <table>.<column>}. */
    private static Set<String> columns(String url, String schema) throws SQLException {
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            return new TreeSet<>(CutoverStock.column(admin, "SELECT cl.relname || '.' || a.attname "
                + "FROM pg_attribute a JOIN pg_class cl ON cl.oid = a.attrelid "
                + "JOIN pg_namespace n ON n.oid = cl.relnamespace "
                + "WHERE n.nspname = '" + schema + "' AND cl.relkind IN ('r', 'p') "
                + "AND a.attnum > 0 AND NOT a.attisdropped"));
        }
    }

    private static Set<String> tablesOf(String url) throws SQLException {
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            return CutoverStock.stockTables(admin, "worklist");
        }
    }

    /** The columns of the store line whose table the rules declare copied. */
    private static Set<String> copiedColumns(String url, Map<String, String> tables)
            throws SQLException {
        Set<String> columns = new TreeSet<>();
        for (String column : columns(url, "worklist")) {
            if ("copied".equals(tables.get(column.substring(0, column.indexOf('.'))))) {
                columns.add(column);
            }
        }
        return columns;
    }

    /**
     * Per table of the schema worklist but Flyway's history, per tenant of
     * the stock, the transactions that wrote its rows, read as the
     * administrative role from the catalogue and the tables.
     */
    private static Map<String, Map<String, Set<String>>> plantedRows(String url)
            throws SQLException {
        Map<String, Map<String, Set<String>>> planted = new TreeMap<>();
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            for (String table : CutoverStock.stockTables(admin, "worklist")) {
                if (table.equals("flyway_schema_history")) {
                    continue;
                }
                Map<String, Set<String>> perTenant = new TreeMap<>();
                for (String row : CutoverStock.column(admin, "SELECT DISTINCT tenant_id || ' ' "
                        + "|| xmin FROM worklist." + table + " WHERE tenant_id IN ('" + TENANT_A
                        + "', '" + TENANT_B + "')")) {
                    String[] fields = row.split(" ");
                    perTenant.computeIfAbsent(fields[0], tenant -> new TreeSet<>()).add(fields[1]);
                }
                planted.put(table, perTenant);
            }
        }
        return planted;
    }

    /** The tables that still hold a row one of the planted transactions wrote. */
    private static List<String> remaining(String url, Map<String, Map<String, Set<String>>> planted)
            throws SQLException {
        List<String> tables = new ArrayList<>();
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            for (Map.Entry<String, Map<String, Set<String>>> table : planted.entrySet()) {
                Set<String> transactions = new TreeSet<>();
                table.getValue().values().forEach(transactions::addAll);
                if (transactions.isEmpty()) {
                    continue;
                }
                long left = Long.parseLong(CutoverStock.scalar(admin, "SELECT count(*) FROM "
                    + "worklist." + table.getKey() + " WHERE tenant_id IN ('" + TENANT_A + "', '"
                    + TENANT_B + "') AND xmin::text IN ('" + String.join("', '", transactions)
                    + "')"));
                if (left > 0) {
                    tables.add(table.getKey());
                }
            }
        }
        return tables;
    }

    private static long rowsOf(String url, String table) throws SQLException {
        try (Connection c = CutoverStock.asMigrator(url)) {
            CutoverStock.bind(c, TENANT_A);
            return Long.parseLong(CutoverStock.scalar(c, "SELECT count(*) FROM worklist." + table));
        }
    }
}
