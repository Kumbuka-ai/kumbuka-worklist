/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The attribute tables of the previous migration line, {@code attribute_definition}
 * and {@code attribute_option}, as its V4 and V14 declare them: their columns,
 * and the values the check {@code ck_attribute_definition_type} admits after
 * both migrations have run.
 *
 * <p>Read from the text of the two migrations, which lie byte for byte as test
 * resources under {@link #RESOURCES} ({@link TemplateLinePinTest} holds them to
 * their blobs). The reading follows their statements in order: the columns of
 * {@code CREATE TABLE}, then {@code ADD COLUMN} and {@code DROP COLUMN} of an
 * {@code ALTER TABLE}; the type check of the last statement that adds it.
 */
public record OldAttributeLine(Map<String, Set<String>> columns, Set<String> types) {

    /** The tables of the previous line this reading takes. */
    public static final List<String> TABLES = List.of("attribute_definition", "attribute_option");

    /** Where the two migrations lie on the test class path. */
    public static final String RESOURCES = "data-model/wave-b-attributes/";

    /** The two migrations, in the order they run. */
    public static final List<String> FILES =
        List.of("V4__item_domain.sql", "V14__attribute_type_text_list.sql");

    private static final Pattern CREATE = Pattern.compile(
        "CREATE TABLE worklist\\.([a-z_]+) \\((.*?)\\n\\);", Pattern.DOTALL);
    private static final Pattern COLUMN_LINE =
        Pattern.compile("^\\s*([a-z_]+)\\s+[A-Z]");
    private static final Pattern ALTER = Pattern.compile(
        "ALTER TABLE worklist\\.([a-z_]+)\\s+(.*?);", Pattern.DOTALL);
    private static final Pattern ADD_COLUMN = Pattern.compile("ADD COLUMN ([a-z_]+)");
    private static final Pattern DROP_COLUMN = Pattern.compile("DROP COLUMN ([a-z_]+)");
    private static final Pattern TYPE_CHECK = Pattern.compile(
        "CONSTRAINT ck_attribute_definition_type\\s+CHECK \\(type IN \\((.*?)\\)\\)",
        Pattern.DOTALL);
    private static final Pattern QUOTED = Pattern.compile("'([a-z_]+)'");
    private static final Pattern STATEMENT_START = Pattern.compile("CREATE TABLE|ALTER TABLE");

    /** Reads the two migrations from the test class path. */
    public static OldAttributeLine read() throws IOException {
        List<String> texts = new ArrayList<>();
        for (String file : FILES) {
            try (InputStream in = OldAttributeLine.class.getClassLoader()
                    .getResourceAsStream(RESOURCES + file)) {
                if (in == null) {
                    throw new IOException("missing test resource " + RESOURCES + file);
                }
                texts.add(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parse(texts);
    }

    /** Reads migrations given as text, in the order they run. */
    public static OldAttributeLine parse(List<String> migrations) {
        Map<String, Set<String>> columns = new LinkedHashMap<>();
        Set<String> types = new LinkedHashSet<>();
        for (String migration : migrations) {
            String sql = withoutComments(migration);
            Matcher statement = STATEMENT_START.matcher(sql);
            int from = 0;
            while (statement.find(from)) {
                int start = statement.start();
                Matcher create = CREATE.matcher(sql).region(start, sql.length());
                Matcher alter = ALTER.matcher(sql).region(start, sql.length());
                if (create.lookingAt()) {
                    String table = create.group(1);
                    if (TABLES.contains(table)) {
                        Set<String> declared = new LinkedHashSet<>();
                        for (String line : create.group(2).split("\n")) {
                            Matcher column = COLUMN_LINE.matcher(line);
                            if (column.find() && !"CONSTRAINT".equalsIgnoreCase(column.group(1))) {
                                declared.add(column.group(1));
                            }
                        }
                        columns.put(table, declared);
                        typeCheck(create.group(2), types);
                    }
                    from = create.end();
                } else if (alter.lookingAt()) {
                    String table = alter.group(1);
                    if (TABLES.contains(table)) {
                        Set<String> declared = columns.computeIfAbsent(table,
                            t -> new LinkedHashSet<>());
                        Matcher add = ADD_COLUMN.matcher(alter.group(2));
                        while (add.find()) {
                            declared.add(add.group(1));
                        }
                        Matcher drop = DROP_COLUMN.matcher(alter.group(2));
                        while (drop.find()) {
                            declared.remove(drop.group(1));
                        }
                        typeCheck(alter.group(2), types);
                    }
                    from = alter.end();
                } else {
                    from = statement.end();
                }
            }
        }
        return new OldAttributeLine(columns, types);
    }

    /** The last check of the type a statement adds replaces the set before it. */
    private static void typeCheck(String statement, Set<String> types) {
        Matcher check = TYPE_CHECK.matcher(statement);
        while (check.find()) {
            types.clear();
            Matcher value = QUOTED.matcher(check.group(1));
            while (value.find()) {
                types.add(value.group(1));
            }
        }
    }

    private static String withoutComments(String sql) {
        return sql.replaceAll("--[^\\n]*", "");
    }
}
