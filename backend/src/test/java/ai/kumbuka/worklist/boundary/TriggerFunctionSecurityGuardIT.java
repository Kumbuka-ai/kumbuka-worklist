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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No function in this schema runs with its owner's rights, and every function
 * that resolves or guards a reference pins its search path.
 *
 * <p>A trigger function runs on behalf of the writer of a row. As SECURITY
 * INVOKER it sees what the writer sees: the writer's tenant, under the
 * writer's row-level-security binding. As SECURITY DEFINER it would see what
 * its owner sees, and the isolation would then rest on who owns it. A pinned {@code search_path} keeps a
 * caller from substituting a table of the same name ahead of {@code worklist}.
 *
 * <p>Read from the catalogue as the administrator, so a function the service
 * role cannot see still counts.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class TriggerFunctionSecurityGuardIT {

    /**
     * The functions ADR-0042 leaves in the schema, named here rather than read
     * from it ({@code V1__schema_and_roles.sql}). The sync functions of the
     * earlier line were scaffolding and are gone; the immutability guard of a
     * primary object's address stays, beside the trigger that fills a counter's
     * view or selector from the other, until the contraction release drops the
     * selector.
     */
    private static final List<String> REFERENCE_FUNCTIONS = List.of(
        "primary_address_is_immutable", "number_space_fills_view_and_selector");

    private static final String PINNED_PATH = "search_path=worklist, pg_temp";

    @Test
    void no_function_in_the_schema_runs_with_its_owners_rights() throws SQLException {
        try (Connection c = Db.asAdmin()) {
            assertThat(definerFunctions(c))
                .as("a SECURITY DEFINER function resolves rows with its owner's rights instead "
                    + "of the writer's; the tenant boundary would then rest on who owns it")
                .isEmpty();
        }
    }

    @Test
    void every_reference_function_is_present_and_pins_its_search_path() throws SQLException {
        try (Connection c = Db.asAdmin()) {
            for (String name : REFERENCE_FUNCTIONS) {
                assertThat(configOf(c, name))
                    .as("worklist.%s must exist and carry SET %s", name, PINNED_PATH)
                    .contains(PINNED_PATH);
            }
        }
    }

    @Test
    void the_check_reports_a_planted_definer_function() throws SQLException {
        try (Connection m = Db.asMigrator()) {
            try (Statement s = m.createStatement()) {
                s.execute("CREATE FUNCTION worklist.planted_definer() RETURNS integer "
                    + "LANGUAGE sql SECURITY DEFINER AS 'SELECT 1'");
            }
            List<String> found = definerFunctions(m);
            m.rollback();
            assertThat(found)
                .as("RED STATE, observed: a SECURITY DEFINER function planted in the schema must be "
                    + "reported, or the check above would pass whatever the schema holds")
                .contains("planted_definer");
        }
    }

    private static List<String> definerFunctions(Connection c) throws SQLException {
        List<String> found = new ArrayList<>();
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("""
                 SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                 WHERE n.nspname = 'worklist' AND p.prosecdef
                 """)) {
            while (rs.next()) {
                found.add(rs.getString(1));
            }
        }
        return found;
    }

    private static String configOf(Connection c, String name) throws SQLException {
        try (var st = c.prepareStatement("""
                 SELECT coalesce(array_to_string(p.proconfig, ';'), '')
                 FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                 WHERE n.nspname = 'worklist' AND p.proname = ?
                 """)) {
            st.setString(1, name);
            try (ResultSet rs = st.executeQuery()) {
                return rs.next() ? rs.getString(1) : "";
            }
        }
    }
}
