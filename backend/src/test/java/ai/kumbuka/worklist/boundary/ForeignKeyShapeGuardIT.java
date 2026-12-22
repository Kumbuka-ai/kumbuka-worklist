/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.boundary;

import ai.kumbuka.worklist.tenancy.Db;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ADR-0042, read off the catalogue: the shape of every key and of every uuid
 * column in this schema.
 *
 * <ol>
 *   <li>Every foreign key carries {@code tenant_id} on both sides, at the
 *       same position: a key is checked with row-level security bypassed.</li>
 *   <li>A key onto a primary object — item, iteration, milestone,
 *       workstream — targets exactly {@code (tenant_id, scope_id, number)},
 *       and the referencing row's own {@code scope_id} sits opposite the
 *       target's, so the two rows share a scope.</li>
 *   <li>Every other key between the tables of wave B targets exactly
 *       {@code (tenant_id, pk)}.</li>
 *   <li>A key from or onto a table of the control fields ({@link #CONTROL})
 *       has the shape of the store line of the dispatch service those tables
 *       follow (REA-0026 D14, annex A2): it targets the tenant, the scope and
 *       the {@code id} of its target, among the columns of a unique tuple, and
 *       the referencing row's own {@code tenant_id} and {@code scope_id} sit
 *       opposite the target's -- an item among the targets, by its
 *       {@code id}.</li>
 *   <li>A uuid column exists only as {@code id} of the four primary tables
 *       and as {@code tenant_id} and {@code scope_id} -- as {@code item_id} of
 *       a table of the control fields, the item's identity the template's key
 *       onto its instance stands for -- and as the identities of the
 *       platform's objects named in {@link #PLATFORM_IDENTITIES}, which live in
 *       another schema, carry no key across the boundary, and are the
 *       platform's identity in the way {@code scope_id} is.</li>
 * </ol>
 *
 * <p>The expectations — which tables are primary, which are the control
 * fields', which uuid columns are admitted — are written here from ADR-0042
 * and REA-0026 annex A2, not read from the schema they judge. Read as the administrator, so nothing the service role cannot see
 * escapes the check.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ForeignKeyShapeGuardIT {

    private static final Set<String> PRIMARY = Set.of("item", "iteration", "milestone", "workstream");

    /**
     * A platform object's identity held by a row of this schema, as
     * {@code table.column}: the tag of {@code platform.tag}, by which
     * {@code V4__items.sql}
     * records an assignment (sprint/210). Named column by column, so a uuid
     * reference between two rows of this schema is still a defect.
     */
    private static final Set<String> PLATFORM_IDENTITIES = Set.of("item_tag.tag_id");

    /**
     * The tables of the control fields, which carry the keys of the store
     * line of the dispatch service (REA-0026 D10, D14, annex A2), and the
     * acts on the schemas of item types, after its {@code definition_act}
     * (REA-0019 D12).
     */
    private static final Set<String> CONTROL = Set.of("item_type", "type_schema_version",
        "control_field", "enumeration", "enumeration_value", "item_act", "field_value",
        "item_field_list", "item_field_list_element", "item_field_value", "item_field_member",
        "item_draft_fields", "item_type_act");

    /** Every key, as: table, constraint, its columns, target table, target columns. */
    private static final String KEYS = """
        SELECT c.conrelid::regclass::text, c.conname,
               (SELECT array_to_string(array_agg(a.attname ORDER BY k.ord), ',')
                  FROM unnest(c.conkey) WITH ORDINALITY k(attnum, ord)
                  JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.attnum),
               t.relname,
               (SELECT array_to_string(array_agg(a.attname ORDER BY k.ord), ',')
                  FROM unnest(c.confkey) WITH ORDINALITY k(attnum, ord)
                  JOIN pg_attribute a ON a.attrelid = c.confrelid AND a.attnum = k.attnum)
        FROM pg_constraint c
        JOIN pg_namespace n ON n.oid = c.connamespace
        JOIN pg_class t ON t.oid = c.confrelid
        WHERE n.nspname = 'worklist' AND c.contype = 'f'
        """;

    private static final String UUID_COLUMNS = """
        SELECT c.table_name, c.column_name
        FROM information_schema.columns c
        JOIN information_schema.tables t USING (table_schema, table_name)
        WHERE c.table_schema = 'worklist' AND c.data_type = 'uuid'
          AND t.table_type = 'BASE TABLE'
        """;

    @Test
    void every_key_has_the_shape_adr_0042_gives_it() throws SQLException {
        try (Connection c = Db.asAdmin()) {
            List<String> keys = keys(c);
            assertThat(keys)
                .as("the schema declares keys; finding none would mean the check reads the "
                    + "wrong schema and passes because of it")
                .hasSizeGreaterThanOrEqualTo(13);
            assertThat(misshapenKeys(c))
                .as("every key carries the tenant, a key onto item, iteration, milestone or "
                    + "workstream targets (tenant_id, scope_id, number) from the row's own "
                    + "scope, and every other key targets (tenant_id, pk)")
                .isEmpty();
        }
    }

    @Test
    void a_uuid_column_is_an_outward_identity_or_a_platform_one() throws SQLException {
        try (Connection c = Db.asAdmin()) {
            assertThat(inadmissibleUuidColumns(c))
                .as("a uuid survives only as the id of a primary object and as tenant_id and "
                    + "scope_id; every reference between rows runs on a number or a surrogate")
                .isEmpty();
        }
    }

    @Test
    void the_checks_report_a_planted_uuid_reference() throws SQLException {
        try (Connection m = Db.asMigrator()) {
            try (Statement s = m.createStatement()) {
                s.execute("""
                    CREATE TABLE worklist.planted_reference (
                        tenant_id uuid NOT NULL, scope_id uuid NOT NULL, item_id uuid NOT NULL,
                        FOREIGN KEY (tenant_id, item_id) REFERENCES worklist.item (tenant_id, id))
                    """);
            }
            List<String> keys = misshapenKeys(m);
            List<String> columns = inadmissibleUuidColumns(m);
            m.rollback();
            assertThat(keys)
                .as("RED STATE, observed: a key onto item.id planted in the schema must be "
                    + "reported, or the key check passes whatever the schema holds")
                .anyMatch(key -> key.startsWith("worklist.planted_reference."));
            assertThat(columns)
                .as("RED STATE, observed: the uuid column carrying it must be reported too")
                .contains("planted_reference.item_id");
        }
    }

    private static List<String> misshapenKeys(Connection c) throws SQLException {
        List<String> offenders = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(KEYS)) {
            while (rs.next()) {
                String name = rs.getString(1) + "." + rs.getString(2);
                String table = rs.getString(1).substring(rs.getString(1).indexOf('.') + 1);
                List<String> own = List.of(rs.getString(3).split(","));
                String target = rs.getString(4);
                List<String> targets = List.of(rs.getString(5).split(","));
                boolean holds = CONTROL.contains(table) || CONTROL.contains(target)
                    ? templateShapeHolds(own, targets)
                    : shapeHolds(own, target, targets);
                if (!holds) {
                    offenders.add(name + " (" + own + " -> " + target + targets + ")");
                }
            }
        }
        return offenders;
    }

    private static boolean shapeHolds(List<String> own, String target, List<String> targets) {
        int tenant = targets.indexOf("tenant_id");
        if (tenant < 0 || !"tenant_id".equals(own.get(tenant))) {
            return false;
        }
        if (PRIMARY.contains(target)) {
            int scope = targets.indexOf("scope_id");
            return targets.size() == 3 && targets.contains("number")
                && scope >= 0 && "scope_id".equals(own.get(scope));
        }
        return targets.size() == 2 && targets.contains("pk");
    }

    /**
     * The key of the template: the tenant and the scope of the referencing
     * row opposite the target's, and the target's {@code id} among the
     * columns it targets.
     */
    private static boolean templateShapeHolds(List<String> own, List<String> targets) {
        int tenant = targets.indexOf("tenant_id");
        int scope = targets.indexOf("scope_id");
        return tenant >= 0 && "tenant_id".equals(own.get(tenant))
            && scope >= 0 && "scope_id".equals(own.get(scope))
            && targets.contains("id");
    }

    private static List<String> inadmissibleUuidColumns(Connection c) throws SQLException {
        List<String> offenders = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(UUID_COLUMNS)) {
            while (rs.next()) {
                String table = rs.getString(1);
                String column = rs.getString(2);
                boolean admitted = "tenant_id".equals(column) || "scope_id".equals(column)
                    || ("id".equals(column) && PRIMARY.contains(table))
                    || ("item_id".equals(column) && CONTROL.contains(table))
                    || PLATFORM_IDENTITIES.contains(table + "." + column);
                if (!admitted) {
                    offenders.add(table + "." + column);
                }
            }
        }
        return offenders;
    }

    private static List<String> keys(Connection c) throws SQLException {
        List<String> all = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(KEYS)) {
            while (rs.next()) {
                all.add(rs.getString(1) + "." + rs.getString(2));
            }
        }
        return all;
    }
}
