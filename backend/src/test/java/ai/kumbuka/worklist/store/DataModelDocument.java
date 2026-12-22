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
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The data model document {@code docs/data-model/store-line.md}, read in the
 * fixed form its section "How to read Part 1" states.
 *
 * <p>Part 1: per table, under a heading {@code #### `table`}, a table of
 * columns ({@code | `name` | `type` | yes/no | meaning |}), its keys as a list
 * ({@code - primary key (`a`, `b`);}, {@code - unique (`a`, `b`);}, optionally
 * followed by {@code , nulls not distinct},
 * {@code - foreign key (`a`) to `table` (`b`)}, optionally followed by
 * {@code on delete <action>} and by a comma and prose,
 * {@code - unique index over (`expression`)}, optionally followed by
 * {@code where `predicate`}, each ending in {@code ;} or {@code .}) and a table
 * of the grants of the runtime role ({@code | table | `PRIVILEGES` |},
 * {@code | column `name` | `PRIVILEGES` |}). In Part 1 a table row, a heading
 * of level 4 or a list item that does not have one of these forms fails the
 * reading with its line number; nothing there is skipped. Part 2: the rows of
 * its two tables, "Source columns" and "Source types", as source, destination
 * and rule.
 */
public record DataModelDocument(Map<String, Map<String, Column>> columns,
                                Map<String, List<String>> keys,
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
    private static final List<String> HEADER_ROWS = List.of(
        "| Column | Type | Required | Meaning |",
        "|---|---|---|---|",
        "| Grant to `kumbuka_worklist` | Privileges |",
        "|---|---|");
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
        Map<String, List<String>> keys = new LinkedHashMap<>();
        Map<String, Map<String, String>> grants = new LinkedHashMap<>();
        List<Mapping> sourceColumns = new ArrayList<>();
        List<Mapping> sourceTypes = new ArrayList<>();
        String part = "";
        String section = "";
        String table = null;
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.startsWith("## ")) {
                part = line.startsWith("## Part 1") ? "1" : line.startsWith("## Part 2") ? "2" : "";
                table = null;
                section = "";
                continue;
            }
            if ("1".equals(part)) {
                table = partOne(line, i + 1, table, columns, keys, grants);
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
        return new DataModelDocument(columns, keys, grants, sourceColumns, sourceTypes);
    }

    /** Reads one line of Part 1 and returns the table it leaves open. */
    private static String partOne(String line, int number, String table,
                                  Map<String, Map<String, Column>> columns,
                                  Map<String, List<String>> keys,
                                  Map<String, Map<String, String>> grants) {
        if (line.startsWith("#### ")) {
            String name = tableHeading(line, number, columns.keySet());
            columns.put(name, new LinkedHashMap<>());
            keys.put(name, new ArrayList<>());
            grants.put(name, new LinkedHashMap<>());
            return name;
        }
        if (line.startsWith("#")) {
            return null;
        }
        boolean row = line.startsWith("|");
        if (!row && !line.startsWith("- ")) {
            return table;
        }
        if (table == null) {
            throw unreadable(number, line);
        }
        if (row) {
            tableRow(line, number, table, columns.get(table), grants.get(table));
        } else {
            keys.get(table).add(Optional.ofNullable(key(line))
                .orElseThrow(() -> unreadable(number, line)));
        }
        return table;
    }

    private static String tableHeading(String line, int number, Set<String> described) {
        Matcher heading = TABLE_HEADING.matcher(line);
        if (!heading.matches()) {
            throw unreadable(number, line);
        }
        if (described.contains(heading.group(1))) {
            throw new IllegalArgumentException("the table " + heading.group(1)
                + " is described twice");
        }
        return heading.group(1);
    }

    /** A row of the table of columns or of grants, or one of their header rows. */
    private static void tableRow(String line, int number, String table,
                                 Map<String, Column> columns, Map<String, String> grants) {
        if (HEADER_ROWS.contains(line.strip())) {
            return;
        }
        Matcher column = COLUMN_ROW.matcher(line);
        if (column.matches()) {
            Column previous = columns.put(column.group(1),
                new Column(column.group(2), "yes".equals(column.group(3))));
            if (previous != null) {
                throw new IllegalArgumentException("the column " + table + "."
                    + column.group(1) + " is described twice");
            }
            return;
        }
        Matcher grant = GRANT_ROW.matcher(line);
        if (!grant.matches()) {
            throw unreadable(number, line);
        }
        String subject = grant.group(2) == null ? "table" : "column " + grant.group(2);
        grants.put(subject, normalise(grant.group(3)));
    }

    private static IllegalArgumentException unreadable(int number, String line) {
        return new IllegalArgumentException("line " + number + " of Part 1 has none of the "
            + "forms of the document: " + line);
    }

    /**
     * A key of a list item of Part 1 in the form {@link DataModelCheck} compares
     * ({@code primary key (a, b)}, {@code unique (a, b)},
     * {@code unique nulls not distinct (a, b)},
     * {@code foreign key (a) to t (b)} with {@code on delete <action>} where the
     * document names one, {@code unique index (expression)} with
     * {@code where predicate} where it names one); null where the item has none
     * of the forms.
     */
    static String key(String line) {
        if (!line.startsWith("- ") || !(line.endsWith(";") || line.endsWith("."))) {
            return null;
        }
        String text = line.substring(2, line.length() - 1);
        if (text.startsWith("primary key (") || text.startsWith("unique (")) {
            return columnKey(text);
        }
        if (text.startsWith("unique index over (`")) {
            return uniqueIndex(text.substring("unique index over (`".length()));
        }
        if (text.startsWith("foreign key (")) {
            return foreignKey(text.substring("foreign key (".length()));
        }
        return null;
    }

    /** A primary key or a unique constraint, the latter possibly nulls not distinct. */
    private static String columnKey(String text) {
        String nullsNotDistinct = ", nulls not distinct";
        boolean notDistinct = text.startsWith("unique (") && text.endsWith(nullsNotDistinct);
        String body = notDistinct
            ? text.substring(0, text.length() - nullsNotDistinct.length()) : text;
        int open = body.indexOf('(');
        String columns = body.endsWith(")") ? names(body.substring(open + 1, body.length() - 1))
            : null;
        if (columns == null) {
            return null;
        }
        return body.substring(0, open - 1) + (notDistinct ? " nulls not distinct" : "")
            + " (" + columns + ")";
    }

    private static String uniqueIndex(String text) {
        int close = text.indexOf("`)");
        if (close < 0) {
            return null;
        }
        String key = "unique index (" + text.substring(0, close) + ")";
        String rest = text.substring(close + 2);
        if (rest.isEmpty()) {
            return key;
        }
        String where = " where `";
        if (rest.startsWith(where) && rest.endsWith("`")
                && rest.indexOf('`', where.length()) == rest.length() - 1) {
            return key + " where " + rest.substring(where.length(), rest.length() - 1);
        }
        return null;
    }

    private static String foreignKey(String text) {
        int to = text.indexOf(") to `");
        int target = text.indexOf("` (", to + ") to `".length());
        int close = text.indexOf(')', target + 1);
        if (to < 0 || target < 0 || close < 0) {
            return null;
        }
        String columns = names(text.substring(0, to));
        String table = text.substring(to + ") to `".length(), target);
        String targetColumns = names(text.substring(target + "` (".length(), close));
        if (columns == null || targetColumns == null || !isName(table)) {
            return null;
        }
        String onDelete = onDelete(text.substring(close + 1));
        return onDelete == null ? null
            : "foreign key (" + columns + ") to " + table + " (" + targetColumns + ")" + onDelete;
    }

    /**
     * What follows the target of a foreign key: nothing, {@code on delete <action>},
     * prose after a comma, or both; the action as the key ends in, empty for
     * none, null for any other text.
     */
    private static String onDelete(String rest) {
        int comma = rest.indexOf(", ");
        String clause = comma < 0 ? rest : rest.substring(0, comma);
        if (clause.isEmpty()) {
            return "";
        }
        String prefix = " on delete ";
        if (!clause.startsWith(prefix) || !ACTIONS.contains(clause.substring(prefix.length()))) {
            return null;
        }
        return clause;
    }

    /** The actions of a foreign key as {@link DataModelCheck} prints them. */
    static final List<String> ACTIONS = List.of("cascade", "restrict", "set null", "set default");

    /** {@code `a`, `b`} as {@code a, b}; null where it is not a list of names in backticks. */
    private static String names(String list) {
        String[] parts = list.split(", ", -1);
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.length() < 3 || !part.startsWith("`") || !part.endsWith("`")
                    || !isName(part.substring(1, part.length() - 1))) {
                return null;
            }
            if (out.length() > 0) {
                out.append(", ");
            }
            out.append(part, 1, part.length() - 1);
        }
        return out.toString();
    }

    private static boolean isName(String name) {
        return !name.isEmpty() && name.chars().allMatch(c -> c == '_' || (c >= 'a' && c <= 'z')
            || (c >= '0' && c <= '9'));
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
