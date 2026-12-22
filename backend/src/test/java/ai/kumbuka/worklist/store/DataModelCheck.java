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
     * names none the line does not have, and the privileges of the runtime role
     * on each table and column are the ones the document states.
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

    /**
     * Part 2 against the attribute tables of the previous line: every column
     * of them and every value of their type check has a row, and every row
     * gives a destination: a column of Part 1, or {@code dropped},
     * {@code not carried} or {@code open}; an open row names its reason.
     */
    public static List<String> againstOldLine(OldAttributeLine old, DataModelDocument document) {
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
