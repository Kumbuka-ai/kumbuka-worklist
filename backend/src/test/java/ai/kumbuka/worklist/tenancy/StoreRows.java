/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The rows of every table of the schema {@code worklist}, counted by the
 * container's superuser around every policy, so that a probe can hold a
 * refused or failed call to having written nothing: the counts before it and
 * after it are equal. The history of the migration tool is no table of the
 * service and is left out.
 */
public final class StoreRows {

    private StoreRows() {
    }

    /** The number of rows of each table of the schema, by table name. */
    public static Map<String, Long> counts() {
        try (Connection c = Db.asAdmin()) {
            List<String> tables = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT tablename FROM pg_catalog.pg_tables "
                     + "WHERE schemaname = 'worklist' AND tablename <> 'flyway_schema_history' "
                     + "ORDER BY tablename")) {
                while (rs.next()) {
                    tables.add(rs.getString(1));
                }
            }
            Map<String, Long> counts = new TreeMap<>();
            for (String table : tables) {
                try (Statement st = c.createStatement();
                     ResultSet rs = st.executeQuery("SELECT count(*) FROM worklist."
                         + quoted(table))) {
                    rs.next();
                    counts.put(table, rs.getLong(1));
                }
            }
            c.rollback();
            return counts;
        } catch (SQLException e) {
            throw new IllegalStateException("the rows of the schema could not be counted", e);
        }
    }

    private static String quoted(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
