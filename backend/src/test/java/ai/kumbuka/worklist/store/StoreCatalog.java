/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What the catalogue of PostgreSQL shows of the tables of one schema after a
 * migration line has run, read from {@code pg_catalog} and never from the
 * text of the migrations.
 *
 * <p>Each table is a sorted map from a subject to its value, both plain text:
 * <ul>
 *   <li>{@code column <name>}: type, NOT NULL, default, identity and generated
 *       expression;</li>
 *   <li>{@code constraint <name>}: kind and definition, as
 *       {@code pg_get_constraintdef} prints it, so a key carries its columns in
 *       their order and its target;</li>
 *   <li>{@code index <name>}: every index that backs no constraint, with its
 *       columns, expression and predicate;</li>
 *   <li>{@code row level security}: enabled and forced;</li>
 *   <li>{@code policy <name>}: command, mode, roles, USING and WITH CHECK;</li>
 *   <li>{@code grant table}, {@code grant column <name>}: the privileges the
 *       runtime role holds on the table and on each column.</li>
 * </ul>
 *
 * <p>The search path of the reading session is {@code pg_catalog} alone, so
 * every relation the definitions name is printed with its schema.
 */
public record StoreCatalog(String schema, String role, Map<String, Map<String, String>> tables) {

    /** Reads every ordinary table of {@code schema}, with the grants of {@code role}. */
    public static StoreCatalog read(Connection c, String schema, String role) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("SET search_path = pg_catalog");
        }
        Map<String, Map<String, String>> tables = new TreeMap<>();
        for (String[] row : rows(c, """
                SELECT cl.relname,
                       'row level security',
                       'enabled=' || cl.relrowsecurity || ' forced=' || cl.relforcerowsecurity
                  FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace
                 WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
                   AND cl.relname <> 'flyway_schema_history'
                """, schema)) {
            tables.computeIfAbsent(row[0], k -> new TreeMap<>()).put(row[1], row[2]);
        }
        String[] queries = {
            // Columns, in every property the catalogue holds for them.
            """
            SELECT cl.relname, 'column ' || a.attname,
                   'type=' || format_type(a.atttypid, a.atttypmod)
                   || ' not_null=' || a.attnotnull
                   || ' default=' || CASE WHEN a.attgenerated = ''
                                          THEN coalesce(pg_get_expr(d.adbin, d.adrelid), '') ELSE '' END
                   || ' identity=' || CASE a.attidentity WHEN 'a' THEN 'always'
                                                         WHEN 'd' THEN 'by default' ELSE '' END
                   || ' generated=' || CASE WHEN a.attgenerated = 's'
                                            THEN pg_get_expr(d.adbin, d.adrelid) ELSE '' END
              FROM pg_attribute a
              JOIN pg_class cl ON cl.oid = a.attrelid
              JOIN pg_namespace n ON n.oid = cl.relnamespace
              LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
             WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
               AND a.attnum > 0 AND NOT a.attisdropped
            """,
            // Primary, unique, foreign keys and checks, with their columns in order and target.
            """
            SELECT cl.relname, 'constraint ' || con.conname,
                   CASE con.contype WHEN 'p' THEN 'primary key' WHEN 'u' THEN 'unique'
                                    WHEN 'f' THEN 'foreign key' WHEN 'c' THEN 'check'
                                    WHEN 'x' THEN 'exclusion' ELSE con.contype::text END
                   || ': ' || pg_get_constraintdef(con.oid)
                   || CASE WHEN con.contype = 'f'
                           THEN ' on_update=' || con.confupdtype::text || ' on_delete=' || con.confdeltype::text
                                || ' match=' || con.confmatchtype::text
                           ELSE '' END
                   || ' deferrable=' || con.condeferrable || ' deferred=' || con.condeferred
              FROM pg_constraint con
              JOIN pg_class cl ON cl.oid = con.conrelid
              JOIN pg_namespace n ON n.oid = cl.relnamespace
             WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
            """,
            // Indexes that back no constraint, with columns, expression and predicate.
            """
            SELECT cl.relname, 'index ' || ic.relname,
                   regexp_replace(pg_get_indexdef(i.indexrelid),
                                  '^(CREATE (UNIQUE )?INDEX) \\S+ ON ', '\\1 ON ')
              FROM pg_index i
              JOIN pg_class ic ON ic.oid = i.indexrelid
              JOIN pg_class cl ON cl.oid = i.indrelid
              JOIN pg_namespace n ON n.oid = cl.relnamespace
             WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
               AND NOT EXISTS (SELECT 1 FROM pg_constraint con WHERE con.conindid = i.indexrelid
                                                                 AND con.conrelid = i.indrelid)
            """,
            // Policies.
            """
            SELECT cl.relname, 'policy ' || p.polname,
                   'command=' || p.polcmd::text || ' permissive=' || p.polpermissive
                   || ' roles=' || coalesce((SELECT string_agg(CASE WHEN r = 0 THEN 'public'
                                                                    ELSE pg_get_userbyid(r) END,
                                                               ',' ORDER BY 1)
                                               FROM unnest(p.polroles) AS r), '')
                   || ' using=' || coalesce(pg_get_expr(p.polqual, p.polrelid), '')
                   || ' check=' || coalesce(pg_get_expr(p.polwithcheck, p.polrelid), '')
              FROM pg_policy p
              JOIN pg_class cl ON cl.oid = p.polrelid
              JOIN pg_namespace n ON n.oid = cl.relnamespace
             WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
            """
        };
        for (String sql : queries) {
            for (String[] row : rows(c, sql, schema)) {
                Map<String, String> table = tables.get(row[0]);
                if (table != null) {
                    table.put(row[1], row[2]);
                }
            }
        }
        for (String[] row : rows(c, """
                SELECT cl.relname, 'grant table',
                       coalesce((SELECT string_agg(x.privilege_type, ',' ORDER BY x.privilege_type)
                                   FROM aclexplode(cl.relacl) x
                                  WHERE x.grantee = (SELECT oid FROM pg_roles WHERE rolname = ?)),
                                '')
                  FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace
                 WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
                """, role, schema)) {
            Map<String, String> table = tables.get(row[0]);
            if (table != null) {
                table.put(row[1], row[2]);
            }
        }
        for (String[] row : rows(c, """
                SELECT cl.relname, 'grant column ' || a.attname,
                       string_agg(x.privilege_type, ',' ORDER BY x.privilege_type)
                  FROM pg_attribute a
                  JOIN pg_class cl ON cl.oid = a.attrelid
                  JOIN pg_namespace n ON n.oid = cl.relnamespace
                  CROSS JOIN LATERAL aclexplode(a.attacl) x
                 WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
                   AND a.attnum > 0 AND NOT a.attisdropped
                   AND x.grantee = (SELECT oid FROM pg_roles WHERE rolname = ?)
                 GROUP BY cl.relname, a.attname
                """, schema, role)) {
            Map<String, String> table = tables.get(row[0]);
            if (table != null) {
                table.put(row[1], row[2]);
            }
        }
        return new StoreCatalog(schema, role, tables);
    }

    private static List<String[]> rows(Connection c, String sql, String... params)
            throws SQLException {
        List<String[]> rows = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                st.setString(i + 1, params[i]);
            }
            try (ResultSet rs = st.executeQuery()) {
                int n = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    String[] row = new String[n];
                    for (int i = 0; i < n; i++) {
                        row[i] = rs.getString(i + 1);
                    }
                    rows.add(row);
                }
            }
        }
        return rows;
    }
}
