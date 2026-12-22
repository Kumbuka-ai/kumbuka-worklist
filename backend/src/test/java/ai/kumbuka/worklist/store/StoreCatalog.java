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
 *   <li>{@code column <name>}: type, NOT NULL, default, identity, generated
 *       expression and collation;</li>
 *   <li>{@code constraint <name>}: kind and definition, as
 *       {@code pg_get_constraintdef} prints it, so a key carries its columns in
 *       their order and its target; the actions and match type of a foreign
 *       key; whether it is deferrable, deferred and validated; and for a
 *       primary key, unique or exclusion constraint whether its index is valid
 *       and ready;</li>
 *   <li>{@code index <name>}: every index that backs no constraint, with its
 *       columns, expression and predicate, and whether it is valid and
 *       ready;</li>
 *   <li>{@code trigger <name>}: every trigger the user declared (no internal
 *       one), as {@code pg_get_triggerdef} prints it, and whether it is
 *       enabled;</li>
 *   <li>{@code row level security}: enabled and forced;</li>
 *   <li>{@code policy <name>}: command, mode, roles, USING and WITH CHECK;</li>
 *   <li>{@code grant table}, {@code grant column <name>}: the privileges the
 *       runtime role of the line holds on the table and on each column, each
 *       with whether it carries the grant option;</li>
 *   <li>{@code grant table to <grantee>}, {@code grant column <name> to <grantee>}:
 *       the same for every other grantee, {@code public} included.</li>
 * </ul>
 *
 * <p>The runtime role of each line exists on its side only, so its grants
 * stand under the subjects without a grantee, and the two lines compare them
 * role against role. Three things of the catalogue are not read: the owner
 * of a table and the privileges it holds as owner, since the owner is the
 * migrator that ran the line and not a property of the line; the grantor of a
 * privilege, which is that owner too; and comments, which are prose and no
 * property a copy or a service relies on.
 *
 * <p>The reading session searches {@code pg_catalog} alone while it reads, so
 * every relation the definitions name is printed with its schema; the search
 * path it had before is restored afterwards.
 */
public record StoreCatalog(String schema, String role, Map<String, Map<String, String>> tables) {

    /**
     * Reads every ordinary table of {@code schema}, with the grants of
     * {@code role} and of every other grantee but the owner.
     */
    public static StoreCatalog read(Connection c, String schema, String role) throws SQLException {
        String searchPath = rows(c, "SELECT current_setting('search_path')").get(0)[0];
        rows(c, "SELECT set_config('search_path', 'pg_catalog', false)");
        try {
            return new StoreCatalog(schema, role, tables(c, schema, role));
        } finally {
            rows(c, "SELECT set_config('search_path', ?, false)", searchPath);
        }
    }

    private static Map<String, Map<String, String>> tables(Connection c, String schema, String role)
            throws SQLException {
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
            // Columns: type, NOT NULL, default, identity, generated expression, collation.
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
                   || ' collation=' || coalesce((SELECT co.collname FROM pg_collation co
                                                  WHERE co.oid = a.attcollation), '')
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
                   || ' validated=' || con.convalidated
                   || CASE WHEN con.contype IN ('p', 'u', 'x')
                           THEN (SELECT ' valid=' || ix.indisvalid || ' ready=' || ix.indisready
                                   FROM pg_index ix WHERE ix.indexrelid = con.conindid)
                           ELSE '' END
              FROM pg_constraint con
              JOIN pg_class cl ON cl.oid = con.conrelid
              JOIN pg_namespace n ON n.oid = cl.relnamespace
             WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
            """,
            // Indexes that back no constraint: columns, expression, predicate, validity.
            """
            SELECT cl.relname, 'index ' || ic.relname,
                   regexp_replace(pg_get_indexdef(i.indexrelid),
                                  '^(CREATE (UNIQUE )?INDEX) \\S+ ON ', '\\1 ON ')
                   || ' valid=' || i.indisvalid || ' ready=' || i.indisready
              FROM pg_index i
              JOIN pg_class ic ON ic.oid = i.indexrelid
              JOIN pg_class cl ON cl.oid = i.indrelid
              JOIN pg_namespace n ON n.oid = cl.relnamespace
             WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
               AND NOT EXISTS (SELECT 1 FROM pg_constraint con WHERE con.conindid = i.indexrelid
                                                                 AND con.conrelid = i.indrelid)
            """,
            // Triggers the user declared, without their name, and whether enabled.
            """
            SELECT cl.relname, 'trigger ' || t.tgname,
                   regexp_replace(pg_get_triggerdef(t.oid),
                                  '^CREATE (CONSTRAINT )?TRIGGER \\S+ ', 'CREATE \\1TRIGGER ')
                   || ' enabled=' || t.tgenabled::text
              FROM pg_trigger t
              JOIN pg_class cl ON cl.oid = t.tgrelid
              JOIN pg_namespace n ON n.oid = cl.relnamespace
             WHERE n.nspname = ? AND cl.relkind IN ('r', 'p') AND NOT t.tgisinternal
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
                put(tables, row);
            }
        }
        // The grants of the line's runtime role, on every table even where it holds none.
        for (String[] row : rows(c, """
                SELECT cl.relname, 'grant table',
                       coalesce((SELECT string_agg(x.privilege_type
                                                   || CASE WHEN x.is_grantable
                                                           THEN ' with grant option' ELSE '' END,
                                                   ',' ORDER BY x.privilege_type)
                                   FROM aclexplode(cl.relacl) x
                                  WHERE x.grantee = (SELECT oid FROM pg_roles WHERE rolname = ?)),
                                '')
                  FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace
                 WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
                """, role, schema)) {
            put(tables, row);
        }
        // Every other grantee but the owner, PUBLIC included, on tables and columns.
        String grantee = """
                CASE WHEN x.grantee = (SELECT oid FROM pg_roles WHERE rolname = ?) THEN ''
                     WHEN x.grantee = 0 THEN ' to public'
                     ELSE ' to ' || pg_get_userbyid(x.grantee) END
                """;
        String privileges = """
                string_agg(x.privilege_type
                           || CASE WHEN x.is_grantable THEN ' with grant option' ELSE '' END,
                           ',' ORDER BY x.privilege_type)
                """;
        for (String[] row : rows(c, "SELECT cl.relname, 'grant table' || " + grantee + ", "
                + privileges + """
                  FROM pg_class cl
                  JOIN pg_namespace n ON n.oid = cl.relnamespace
                  CROSS JOIN LATERAL aclexplode(cl.relacl) x
                 WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
                   AND x.grantee <> cl.relowner
                   AND x.grantee <> (SELECT oid FROM pg_roles WHERE rolname = ?)
                 GROUP BY cl.relname, x.grantee
                """, role, schema, role)) {
            put(tables, row);
        }
        for (String[] row : rows(c, "SELECT cl.relname, 'grant column ' || a.attname || "
                + grantee + ", " + privileges + """
                  FROM pg_attribute a
                  JOIN pg_class cl ON cl.oid = a.attrelid
                  JOIN pg_namespace n ON n.oid = cl.relnamespace
                  CROSS JOIN LATERAL aclexplode(a.attacl) x
                 WHERE n.nspname = ? AND cl.relkind IN ('r', 'p')
                   AND a.attnum > 0 AND NOT a.attisdropped
                   AND x.grantee <> cl.relowner
                 GROUP BY cl.relname, a.attname, x.grantee
                """, role, schema)) {
            put(tables, row);
        }
        return tables;
    }

    private static void put(Map<String, Map<String, String>> tables, String[] row) {
        Map<String, String> table = tables.get(row[0]);
        if (table != null) {
            table.put(row[1], row[2]);
        }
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
