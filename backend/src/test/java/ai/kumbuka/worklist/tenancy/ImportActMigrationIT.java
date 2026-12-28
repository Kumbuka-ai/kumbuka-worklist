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

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import static ai.kumbuka.worklist.tenancy.CutoverStock.LEGACY;
import static ai.kumbuka.worklist.tenancy.CutoverStock.NOT_REFUSED;
import static ai.kumbuka.worklist.tenancy.CutoverStock.OLD_SCHEMA;
import static ai.kumbuka.worklist.tenancy.CutoverStock.RENAME;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_A;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * R5: after the rename of the cut-over, the store line V1 to V9 builds an
 * empty schema {@code worklist} beside {@code worklist_legacy}; from then on
 * {@code item_act} takes a row of the kind {@code import} on the path {@code
 * import} with no permission, {@code item_type_act} one of the kind {@code
 * import} on the path {@code import} naming a version, a kind and a path
 * outside the lists stay refused, and {@code worklist_legacy} stays as it was.
 *
 * <p>The rows are written as the migrator with a tenant bound, as the copy of
 * the cut-over will write them. Every expectation is a literal: the versions
 * of the line, the kinds and paths, the names of the checks.
 *
 * <p>Before V8 the case is red twice over: the rename script it runs first is
 * not there, and without V8 the line ends at V7 and the check of the kind
 * refuses {@code import}.
 */
class ImportActMigrationIT {

    private static final String SCOPE = "0000000a-0000-4000-8000-0000000000c1";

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

    @Test
    void after_the_rename_the_new_line_takes_import_acts_and_leaves_the_legacy_stock_alone()
            throws SQLException {
        String url = CutoverStock.legacyLine(harness, "import_act", null);
        CutoverStock.stageAll(url);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename ran")
                .isEqualTo(NOT_REFUSED);
        }
        List<String> legacyCatalogue;
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            legacyCatalogue = CutoverStock.catalogue(admin, LEGACY);
        }
        Map<String, String> legacyRows = CutoverStock.digests(url, LEGACY);

        CutoverStock.newLine(url);

        try (Connection migrator = CutoverStock.asMigrator(url)) {
            assertThat(CutoverStock.column(migrator, "SELECT version FROM "
                    + "worklist.flyway_schema_history WHERE success AND version IS NOT NULL "
                    + "ORDER BY installed_rank"))
                .as("the new line ran V1 to V9 into the schema worklist")
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9");
        }
        assertThat(CutoverStock.digests(url, OLD_SCHEMA).entrySet().stream()
                .filter(e -> e.getKey().contains("@"))
                .filter(e -> !e.getValue().equals("0:"))
                .map(Map.Entry::getKey).toList())
            .as("and the schema is empty for both tenants")
            .isEmpty();

        try (Connection migrator = CutoverStock.asMigrator(url)) {
            CutoverStock.bind(migrator, TENANT_A);
            String item = plantItem(migrator);
            long version = Long.parseLong(CutoverStock.scalar(migrator,
                "SELECT id FROM worklist.type_schema_version WHERE scope_id = '" + SCOPE + "'"));
            long type = Long.parseLong(CutoverStock.scalar(migrator,
                "SELECT id FROM worklist.item_type WHERE scope_id = '" + SCOPE + "'"));

            assertThat(CutoverStock.attempt(migrator, itemAct(item, "import", "import")))
                .as("item_act takes an act import on the path import, without permission")
                .isEqualTo(NOT_REFUSED);
            assertThat(CutoverStock.column(migrator, "SELECT kind || ' ' || path || ' ' "
                    + "|| coalesce(permission, '-') || ' ' || coalesce(authentication_level, '-') "
                    + "FROM worklist.item_act WHERE scope_id = '" + SCOPE + "'"))
                .as("and holds it with permission and level empty")
                .containsExactly("import import - -");
            assertThat(CutoverStock.attempt(migrator,
                    typeAct(type, String.valueOf(version), 1, "import", "import")))
                .as("item_type_act takes an act import on the path import, naming version 1")
                .isEqualTo(NOT_REFUSED);
            assertThat(CutoverStock.column(migrator, "SELECT a.kind || ' ' || a.path || ' v' "
                    + "|| v.version || ' ' || coalesce(a.permission, '-') || ' ' "
                    + "|| coalesce(a.authentication_level, '-') FROM worklist.item_type_act a "
                    + "JOIN worklist.type_schema_version v ON v.id = a.definition_version_id "
                    + "WHERE a.scope_id = '" + SCOPE + "'"))
                .as("and holds it").containsExactly("import import v1 - -");

            assertThat(CutoverStock.attempt(migrator, itemAct(item, "export", "interface")))
                .as("a kind outside the list stays refused on item_act")
                .contains("ck_item_act_kind");
            assertThat(CutoverStock.attempt(migrator, itemAct(item, "update", "batch")))
                .as("and a path outside the list")
                .contains("ck_item_act_path");
            assertThat(CutoverStock.attempt(migrator,
                    typeAct(type, String.valueOf(version), 2, "export", "interface")))
                .as("a kind outside the list stays refused on item_type_act")
                .contains("ck_item_type_act_kind");
            assertThat(CutoverStock.attempt(migrator,
                    typeAct(type, String.valueOf(version), 2, "define", "batch")))
                .as("and a path outside the list")
                .contains("ck_item_type_act_path");
            assertThat(CutoverStock.attempt(migrator,
                    typeAct(type, "NULL", 2, "import", "import")))
                .as("an act import on an item type names its version, as define does")
                .contains("ck_item_type_act_version");
        }

        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.catalogue(admin, LEGACY))
                .as("worklist_legacy keeps its catalogue").isEqualTo(legacyCatalogue);
        }
        assertThat(CutoverStock.digests(url, LEGACY)).as("and every row of its stock")
            .isEqualTo(legacyRows);
        assertThat(legacyRows).as("which is the planted stock of both tenants")
            .containsKeys("item@" + TENANT_A, "item@" + TENANT_B)
            .doesNotContainValue("0:");
    }

    /**
     * A scope of the new line with the four selectors, a default workstream, a
     * status, an item type with version 1 in force and one open item of it;
     * answers the id of the item.
     */
    private static String plantItem(Connection c) throws SQLException {
        for (String view : List.of("item", "iteration", "milestone", "workstream")) {
            CutoverStock.exec(c, "INSERT INTO worklist.selector (tenant_id, scope_id, token) "
                + "VALUES ('" + TENANT_A + "', '" + SCOPE + "', '" + view + "')");
        }
        CutoverStock.exec(c, "INSERT INTO worklist.workstream (tenant_id, scope_id, number, "
            + "token, description, is_default, updated_at) VALUES ('" + TENANT_A + "', '" + SCOPE
            + "', 1, 'default', 'planted', true, now())");
        String status = CutoverStock.scalar(c, "INSERT INTO worklist.item_status (tenant_id, "
            + "scope_id, name, rank, actionable, in_progress, closed, successful) VALUES ('"
            + TENANT_A + "', '" + SCOPE + "', 'open', 1, true, false, false, false) RETURNING pk");
        String type = CutoverStock.scalar(c, "INSERT INTO worklist.item_type (tenant_id, "
            + "scope_id, name, created_at) VALUES ('" + TENANT_A + "', '" + SCOPE
            + "', 'imported', now()) RETURNING id");
        String version = CutoverStock.scalar(c, "INSERT INTO worklist.type_schema_version "
            + "(tenant_id, scope_id, item_type_id, version, state, activated_at, created_at) "
            + "VALUES ('" + TENANT_A + "', '" + SCOPE + "', " + type
            + ", 1, 'active', now(), now()) RETURNING id");
        return CutoverStock.scalar(c, "INSERT INTO worklist.item (tenant_id, scope_id, title, "
            + "number, status_pk, workstream_number, changed_at, phase, item_type_id, "
            + "type_schema_version_id) VALUES ('" + TENANT_A + "', '" + SCOPE
            + "', 'an imported item', 1, " + status + ", 1, now(), 'open', " + type + ", "
            + version + ") RETURNING id");
    }

    private static String itemAct(String item, String kind, String path) {
        return "INSERT INTO worklist.item_act (tenant_id, scope_id, item_id, kind, actor_subject, "
            + "path, at) VALUES ('" + TENANT_A + "', '" + SCOPE + "', '" + item + "', '" + kind
            + "', 'cutover-operator', '" + path + "', now())";
    }

    private static String typeAct(long type, String version, int sequence, String kind,
                                  String path) {
        return "INSERT INTO worklist.item_type_act (tenant_id, scope_id, item_type_id, "
            + "definition_version_id, sequence, kind, actor_subject, path, at) VALUES ('"
            + TENANT_A + "', '" + SCOPE + "', " + type + ", " + version + ", " + sequence + ", '"
            + kind + "', 'cutover-operator', '" + path + "', now())";
    }
}
