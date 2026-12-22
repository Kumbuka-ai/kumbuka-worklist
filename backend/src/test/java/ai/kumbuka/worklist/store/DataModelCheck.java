/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import ai.kumbuka.worklist.store.DataModelDocument.Column;
import ai.kumbuka.worklist.store.DataModelDocument.Mapping;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The reconciliation of the data model document with what it describes. Each
 * check takes its expectation from the other side, never from the document:
 * Part 1 from the catalogue of a database the line has migrated
 * ({@link StoreCatalog}), Part 2 from the attribute tables of the previous
 * line ({@link OldAttributeLine}). Each returns its findings, one sentence
 * each; no finding is a reconciled document.
 */
public final class DataModelCheck {

    private static final Pattern COLUMN_VALUE =
        Pattern.compile("^type=(.*) not_null=(true|false) default=");
    private static final Pattern REFERENCE = Pattern.compile("`([a-z_]+)\\.([a-z_]+)`");

    private DataModelCheck() {
    }

    /**
     * Part 1 against the catalogue: every table and column of the line is in
     * the document with its type and whether it is required, the document
     * names none the line does not have, every primary, unique and foreign key
     * and every unique index of the line is among the keys the document states
     * for its table and the document states none the line does not have, and
     * the privileges of the runtime role on each table and column are the ones
     * the document states.
     */
    public static List<String> againstCatalog(StoreCatalog catalog, DataModelDocument document) {
        List<String> findings = new ArrayList<>();
        TreeSet<String> tables = new TreeSet<>(catalog.tables().keySet());
        tables.addAll(document.columns().keySet());
        for (String table : tables) {
            Map<String, String> actual = catalog.tables().get(table);
            Map<String, Column> stated = document.columns().get(table);
            if (actual == null) {
                findings.add("the document describes a table " + table + " the line does not have");
                continue;
            }
            if (stated == null) {
                findings.add("the table " + table + " is not in the document");
                continue;
            }
            TreeSet<String> columns = new TreeSet<>(stated.keySet());
            actual.keySet().stream().filter(s -> s.startsWith("column "))
                .map(s -> s.substring("column ".length())).forEach(columns::add);
            for (String column : columns) {
                String value = actual.get("column " + column);
                Column described = stated.get(column);
                if (value == null) {
                    findings.add("the document describes a column " + table + "." + column
                        + " the line does not have");
                } else if (described == null) {
                    findings.add("the column " + table + "." + column + " is not in the document");
                } else {
                    Matcher m = COLUMN_VALUE.matcher(value);
                    if (!m.find()) {
                        throw new IllegalStateException("unreadable column " + value);
                    }
                    if (!m.group(1).equals(described.type())) {
                        findings.add("the column " + table + "." + column + " is of the type "
                            + m.group(1) + ", the document says " + described.type());
                    }
                    boolean required = Boolean.parseBoolean(m.group(2));
                    if (required != described.required()) {
                        findings.add("the column " + table + "." + column + " is "
                            + (required ? "" : "not ") + "required, the document says "
                            + (described.required() ? "yes" : "no"));
                    }
                }
            }
            keys(table, actual, document.keys().get(table), findings);
            Map<String, String> statedGrants = document.grants().get(table);
            TreeSet<String> subjects = new TreeSet<>(statedGrants.keySet());
            actual.keySet().stream().filter(s -> s.startsWith("grant "))
                .map(s -> s.substring("grant ".length())).forEach(subjects::add);
            for (String subject : subjects) {
                String held = Optional.ofNullable(actual.get("grant " + subject))
                    .map(DataModelDocument::normalise).orElse("");
                String written = Optional.ofNullable(statedGrants.get(subject)).orElse("");
                if (!held.equals(written)) {
                    findings.add("the runtime role holds [" + held + "] on " + table + " "
                        + subject + ", the document says [" + written + "]");
                }
            }
        }
        return findings;
    }

    /** The keys of a table of the catalogue against those the document states, both ways. */
    private static void keys(String table, Map<String, String> actual, List<String> stated,
                             List<String> findings) {
        TreeSet<String> held = new TreeSet<>();
        actual.forEach((subject, value) -> {
            String key = catalogKey(subject, value);
            if (key != null) {
                held.add(key);
            }
        });
        TreeSet<String> written = new TreeSet<>(stated);
        for (String key : held) {
            if (!written.contains(key)) {
                findings.add("the table " + table + " has the key " + key
                    + ", which the document does not state");
            }
        }
        for (String key : written) {
            if (!held.contains(key)) {
                findings.add("the document states the key " + key + " of the table " + table
                    + ", which the line does not have");
            }
        }
    }

    /**
     * A primary, unique or foreign key or a unique index of the catalogue in
     * the form {@link DataModelDocument#key} gives the document's; null for
     * any other subject.
     */
    static String catalogKey(String subject, String value) {
        if (subject.startsWith("constraint ")) {
            if (value.startsWith("primary key: ") || value.startsWith("unique: ")) {
                String definition = value.substring(value.indexOf(": ") + 2,
                    value.indexOf(" deferrable="));
                return definition.toLowerCase(Locale.ROOT);
            }
            if (value.startsWith("foreign key: ")) {
                return foreignKey(value);
            }
            return null;
        }
        if (subject.startsWith("index ") && value.startsWith(UNIQUE_INDEX)) {
            return uniqueIndex(value.substring(UNIQUE_INDEX.length(),
                value.lastIndexOf(" valid=")));
        }
        return null;
    }

    private static final String UNIQUE_INDEX = "CREATE UNIQUE INDEX ON ";

    private static String foreignKey(String value) {
        String definition = value.substring("foreign key: FOREIGN KEY (".length(),
            value.indexOf(" on_update="));
        int references = definition.indexOf(") REFERENCES ");
        String columns = definition.substring(0, references);
        String target = definition.substring(references + ") REFERENCES ".length());
        int open = target.indexOf('(');
        String table = target.substring(0, open);
        String schema = StoreParity.WORKLIST_SCHEMA + ".";
        if (table.startsWith(schema)) {
            table = table.substring(schema.length());
        }
        String key = "foreign key (" + columns + ") to " + table + " ("
            + target.substring(open + 1, target.indexOf(')', open)) + ")";
        key += action(" on delete ", code(value, " on_delete="));
        key += action(" on update ", code(value, " on_update="));
        if (code(value, " match=") != 's') {
            key += " match " + code(value, " match=");
        }
        return key;
    }

    private static char code(String value, String name) {
        return value.charAt(value.indexOf(name) + name.length());
    }

    /** The action of a foreign key by its catalogue code; nothing for no action. */
    private static String action(String prefix, char code) {
        return switch (code) {
            case 'a' -> "";
            case 'c' -> prefix + "cascade";
            case 'r' -> prefix + "restrict";
            case 'n' -> prefix + "set null";
            case 'd' -> prefix + "set default";
            default -> prefix + code;
        };
    }

    /** {@code worklist.t USING btree (expression) WHERE predicate} as the document's form. */
    private static String uniqueIndex(String definition) {
        String btree = " USING btree (";
        int using = definition.indexOf(btree);
        if (using < 0) {
            return "unique index " + definition;
        }
        String rest = definition.substring(using + btree.length());
        int where = rest.indexOf(") WHERE ");
        if (where < 0) {
            return "unique index (" + rest;
        }
        return "unique index (" + rest.substring(0, where) + ") where "
            + rest.substring(where + ") WHERE ".length());
    }

    /**
     * Part 2 against the attribute tables of the previous line: every column
     * of them and every value of their type check has a row, and every row
     * gives a destination: a column of Part 1, or {@code dropped},
     * {@code not carried} or {@code open}; an open row names its reason.
     */
    public static List<String> againstOldLine(OldAttributeLine old, DataModelDocument document) {
        List<String> findings = new ArrayList<>(againstOldColumns(old, document));
        findings.addAll(againstOldTypes(old, document));
        return findings;
    }

    /** The columns half of {@link #againstOldLine}. */
    public static List<String> againstOldColumns(OldAttributeLine old, DataModelDocument document) {
        List<String> findings = new ArrayList<>();
        for (String table : OldAttributeLine.TABLES) {
            if (!old.columns().containsKey(table)) {
                findings.add("the previous line declares no table " + table);
                continue;
            }
            for (String column : old.columns().get(table)) {
                String source = table + "." + column;
                destination("the source column " + source,
                    document.sourceColumns().stream().filter(m -> m.source().equals(source))
                        .toList(), document, findings);
            }
        }
        return findings;
    }

    /** The types half of {@link #againstOldLine}. */
    public static List<String> againstOldTypes(OldAttributeLine old, DataModelDocument document) {
        List<String> findings = new ArrayList<>();
        if (old.types().isEmpty()) {
            findings.add("the previous line admits no type of attribute");
        }
        for (String type : old.types()) {
            destination("the source type " + type,
                document.sourceTypes().stream().filter(m -> m.source().equals(type)).toList(),
                document, findings);
        }
        return findings;
    }

    private static void destination(String what, List<Mapping> rows, DataModelDocument document,
                                    List<String> findings) {
        if (rows.isEmpty()) {
            findings.add(what + " has no row in Part 2");
            return;
        }
        if (rows.size() > 1) {
            findings.add(what + " has " + rows.size() + " rows in Part 2");
            return;
        }
        Mapping row = rows.get(0);
        String destination = row.destination();
        if (destination.equals("dropped") || destination.equals("not carried")) {
            return;
        }
        if (destination.equals("open")) {
            if (row.rule().isBlank()) {
                findings.add(what + " is open in Part 2 without a reason");
            }
            return;
        }
        Matcher reference = REFERENCE.matcher(destination);
        boolean any = false;
        while (reference.find()) {
            any = true;
            Map<String, Column> table = document.columns().get(reference.group(1));
            if (table == null || !table.containsKey(reference.group(2))) {
                findings.add(what + " names the destination " + reference.group(1) + "."
                    + reference.group(2) + ", which Part 1 does not describe");
            }
        }
        if (!any) {
            findings.add(what + " has no destination in Part 2: " + destination);
        }
    }
}
