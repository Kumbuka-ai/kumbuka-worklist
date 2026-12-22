/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The data model document {@code docs/data-model/store-line.md}, read in the
 * fixed form its section "How to read Part 1" states.
 *
 * <p>Part 1: per table, under a heading {@code #### `table`}, a table of
 * columns ({@code | `name` | `type` | yes/no | meaning |}) and a table of the
 * grants of the runtime role ({@code | table | `PRIVILEGES` |},
 * {@code | column `name` | `PRIVILEGES` |}). Part 2: the rows of its two
 * tables, "Source columns" and "Source types", as source, destination and rule.
 */
public record DataModelDocument(Map<String, Map<String, Column>> columns,
                                Map<String, Map<String, String>> grants,
                                List<Mapping> sourceColumns,
                                List<Mapping> sourceTypes) {

    /** The path of the document from the repository root. */
    public static final String PATH = "docs/data-model/store-line.md";

    /** A column as the document states it. */
    public record Column(String type, boolean required) {
    }

    /** A row of Part 2: a source, its destination and its rule, as written. */
    public record Mapping(String source, String destination, String rule) {
    }

    private static final Pattern TABLE_HEADING = Pattern.compile("^#### `([a-z_]+)`\\s*$");
    private static final Pattern COLUMN_ROW =
        Pattern.compile("^\\| `([a-z_]+)` \\| `([^`]+)` \\| (yes|no) \\| (.+) \\|\\s*$");
    private static final Pattern GRANT_ROW =
        Pattern.compile("^\\| (table|column `([a-z_]+)`) \\| (?:`([A-Z, ]+)`|none) \\|\\s*$");
    private static final Pattern MAPPING_ROW =
        Pattern.compile("^\\| `([^`]+)` \\| ([^|]*) \\| ([^|]*) \\|\\s*$");

    /** Reads the document from the repository, from either the root or {@code backend}. */
    public static DataModelDocument read() throws IOException {
        Path path = Path.of(PATH);
        if (!Files.isRegularFile(path)) {
            path = Path.of("..").resolve(PATH);
        }
        return parse(Files.readString(path));
    }

    /** Parses the text of a document. */
    public static DataModelDocument parse(String text) {
        Map<String, Map<String, Column>> columns = new LinkedHashMap<>();
        Map<String, Map<String, String>> grants = new LinkedHashMap<>();
        List<Mapping> sourceColumns = new ArrayList<>();
        List<Mapping> sourceTypes = new ArrayList<>();
        String part = "";
        String section = "";
        String table = null;
        for (String line : text.split("\n", -1)) {
            if (line.startsWith("## ")) {
                part = line.startsWith("## Part 1") ? "1" : line.startsWith("## Part 2") ? "2" : "";
                table = null;
                section = "";
                continue;
            }
            if ("1".equals(part)) {
                Matcher heading = TABLE_HEADING.matcher(line);
                if (heading.matches()) {
                    table = heading.group(1);
                    if (columns.containsKey(table)) {
                        throw new IllegalArgumentException("the table " + table
                            + " is described twice");
                    }
                    columns.put(table, new LinkedHashMap<>());
                    grants.put(table, new LinkedHashMap<>());
                    continue;
                }
                if (line.startsWith("#")) {
                    table = null;
                    continue;
                }
                if (table == null) {
                    continue;
                }
                Matcher column = COLUMN_ROW.matcher(line);
                if (column.matches()) {
                    Column previous = columns.get(table).put(column.group(1),
                        new Column(column.group(2), "yes".equals(column.group(3))));
                    if (previous != null) {
                        throw new IllegalArgumentException("the column " + table + "."
                            + column.group(1) + " is described twice");
                    }
                    continue;
                }
                Matcher grant = GRANT_ROW.matcher(line);
                if (grant.matches()) {
                    String subject = grant.group(2) == null ? "table" : "column " + grant.group(2);
                    grants.get(table).put(subject, normalise(grant.group(3)));
                }
            } else if ("2".equals(part)) {
                if (line.startsWith("### ")) {
                    section = line.substring(4).trim();
                    continue;
                }
                Matcher row = MAPPING_ROW.matcher(line);
                if (row.matches()) {
                    Mapping mapping = new Mapping(row.group(1), row.group(2).trim(),
                        row.group(3).trim());
                    if ("Source columns".equals(section)) {
                        sourceColumns.add(mapping);
                    } else if ("Source types".equals(section)) {
                        sourceTypes.add(mapping);
                    }
                }
            }
        }
        return new DataModelDocument(columns, grants, sourceColumns, sourceTypes);
    }

    /** Privileges as the catalogue lists them: sorted, comma-separated, no blanks. */
    static String normalise(String privileges) {
        if (privileges == null || privileges.isBlank()) {
            return "";
        }
        return Arrays.stream(privileges.split(","))
            .map(String::trim).filter(s -> !s.isEmpty()).sorted()
            .collect(Collectors.joining(","));
    }
}
