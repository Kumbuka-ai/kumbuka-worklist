/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The comparison of the store line of the worklist with the store line of the
 * dispatch service, table pair by table pair, on what the catalogue shows
 * ({@link StoreCatalog}).
 *
 * <p>Only the pairs of {@link #PAIRS} are compared; a table of either line
 * without a counterpart there is not compared and fails nothing. Before the
 * comparison every subject and value of the worklist side is translated into
 * the names of the dispatch side by {@link #NAME_TRANSLATION}, and by nothing
 * else: what the translation does not turn into the dispatch side's text stays
 * a difference, and a difference passes only when {@link #ALLOWED} names its
 * table and subject.
 */
public final class StoreParity {

    /** The schema and the runtime role of the worklist line. */
    public static final String WORKLIST_SCHEMA = "worklist";
    public static final String WORKLIST_ROLE = "kumbuka_worklist";
    /** The schema and the runtime role of the dispatch line. */
    public static final String DISPATCH_SCHEMA = "dispatch";
    public static final String DISPATCH_ROLE = "kumbuka_dispatch";

    /**
     * The compared pairs, worklist table to dispatch table, and no others. The
     * draft workspace of the fields (V5) stands against the one table of the
     * dispatch draft that holds the values of a draft's fields; `draft` itself
     * and its other children hold the title, criteria and texts of a draft and
     * have no counterpart. The acts on the schema of an item type (V6) stand
     * against the acts on a definition version.
     */
    public static final Map<String, String> PAIRS = pairs(
        "item_type", "selector",
        "type_schema_version", "definition_version",
        "item_type_act", "definition_act",
        "item_act", "act",
        "control_field", "control_field",
        "enumeration", "enumeration",
        "enumeration_value", "enumeration_value",
        "field_value", "field_value",
        "item_field_list", "field_list",
        "item_field_list_element", "field_list_element",
        "item_field_value", "instance_field_value",
        "item_field_member", "instance_field_member",
        "item_draft_fields", "draft_free_fields");

    /**
     * The pure renames: the schema, the tables, and the names of constraints,
     * indexes and policies formed from a table name. An entry replaces a whole
     * name, or a run of its parts between underscores, by the dispatch side's
     * word, the longest entry where two start at the same part; it applies to
     * the name of a constraint, an index or a policy and to every relation a
     * definition names. A column is never renamed: a column of another name is
     * a difference of the list. The runtime role needs no entry, since each
     * side's grants are read for its own role.
     */
    public static final Map<String, String> NAME_TRANSLATION = pairs(
        "worklist", "dispatch",
        "item_type", "selector",
        "type_schema_version", "definition_version",
        "item_type_act", "definition_act",
        "item_act", "act",
        "item_field_list_element", "field_list_element",
        "item_field_list", "field_list",
        "item_field_value", "instance_field_value",
        "item_field_member", "instance_field_member",
        "item_draft_fields", "draft_free_fields");

    /** One difference the comparison finds, in the names of the dispatch side. */
    public record Difference(String worklistTable, String dispatchTable, String subject,
                             String worklistValue, String dispatchValue) {
        @Override
        public String toString() {
            return worklistTable + " | " + dispatchTable + " | " + subject
                + "\n    worklist: " + (worklistValue == null ? "(absent)" : worklistValue)
                + "\n    dispatch: " + (dispatchValue == null ? "(absent)" : dispatchValue);
        }
    }

    /**
     * One admitted difference: the worklist table of its pair, the subject in
     * the dispatch side's names, its source and a sentence of reason.
     */
    public record Allowed(String worklistTable, String subject, String source, String reason) {
        boolean admits(Difference d) {
            return worklistTable.equals(d.worklistTable()) && subject.equals(d.subject());
        }
    }

    /** What a comparison leaves: the differences no entry admits, and the entries nothing matched. */
    public record Outcome(List<Difference> unadmitted, List<Allowed> unmatched) {
        public boolean clean() {
            return unadmitted.isEmpty() && unmatched.isEmpty();
        }
    }

    private StoreParity() {
    }

    /** Every difference between the compared pairs, admitted or not. */
    public static List<Difference> differences(StoreCatalog worklist, StoreCatalog dispatch) {
        return differences(worklist, dispatch, PAIRS);
    }

    /** Every difference between the given pairs, worklist table to dispatch table. */
    static List<Difference> differences(StoreCatalog worklist, StoreCatalog dispatch,
                                        Map<String, String> pairs) {
        List<Difference> found = new ArrayList<>();
        for (Map.Entry<String, String> pair : pairs.entrySet()) {
            Map<String, String> left = translate(worklist.tables().get(pair.getKey()));
            Map<String, String> right = dispatch.tables().get(pair.getValue());
            if (left == null || right == null) {
                throw new IllegalStateException("a compared table is missing from its line: "
                    + pair.getKey() + " | " + pair.getValue());
            }
            TreeSet<String> subjects = new TreeSet<>(left.keySet());
            subjects.addAll(right.keySet());
            for (String subject : subjects) {
                String l = left.get(subject);
                String r = right.get(subject);
                if (l == null || !l.equals(r)) {
                    found.add(new Difference(pair.getKey(), pair.getValue(), subject, l, r));
                }
            }
        }
        return found;
    }

    /** The comparison against a list of admitted differences. */
    public static Outcome compare(StoreCatalog worklist, StoreCatalog dispatch, List<Allowed> allowed) {
        return compare(worklist, dispatch, allowed, PAIRS);
    }

    /** The comparison of the given pairs against a list of admitted differences. */
    static Outcome compare(StoreCatalog worklist, StoreCatalog dispatch, List<Allowed> allowed,
                           Map<String, String> pairs) {
        List<Difference> found = differences(worklist, dispatch, pairs);
        List<Difference> unadmitted = found.stream()
            .filter(d -> allowed.stream().noneMatch(a -> a.admits(d)))
            .toList();
        List<Allowed> unmatched = allowed.stream()
            .filter(a -> found.stream().noneMatch(a::admits))
            .toList();
        return new Outcome(unadmitted, unmatched);
    }

    private static final Pattern QUALIFIED = Pattern.compile("\\b" + WORKLIST_SCHEMA + "\\.([a-z_]+)");
    private static final Pattern FORMED_NAME = Pattern.compile("^(constraint|index|policy) (.+)$");

    /**
     * Translates a subject: the name of a constraint, an index or a policy is
     * formed from its table and is translated; a column keeps its name.
     */
    static String translateSubject(String subject) {
        Matcher m = FORMED_NAME.matcher(subject);
        return m.matches() ? m.group(1) + " " + translateWord(m.group(2)) : subject;
    }

    /**
     * Translates a value: every relation it names, schema-qualified as the
     * catalogue prints it, and nothing else of it.
     */
    static String translateValue(String value) {
        Matcher m = QUALIFIED.matcher(value);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(
                NAME_TRANSLATION.get(WORKLIST_SCHEMA) + "." + translateWord(m.group(1))));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** A word of letters and underscores, with every translated part between its underscores replaced. */
    private static String translateWord(String word) {
        String[] parts = word.split("_", -1);
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < parts.length) {
            int taken = 0;
            String replacement = null;
            StringBuilder candidate = new StringBuilder();
            for (int j = i; j < parts.length; j++) {
                if (j > i) {
                    candidate.append('_');
                }
                candidate.append(parts[j]);
                String hit = NAME_TRANSLATION.get(candidate.toString());
                if (hit != null) {
                    taken = j - i + 1;
                    replacement = hit;
                }
            }
            if (out.length() > 0 || i > 0) {
                out.append('_');
            }
            if (replacement != null) {
                out.append(replacement);
                i += taken;
            } else {
                out.append(parts[i]);
                i++;
            }
        }
        return out.toString();
    }

    private static Map<String, String> translate(Map<String, String> table) {
        if (table == null) {
            return null;
        }
        Map<String, String> out = new TreeMap<>();
        table.forEach((subject, value) -> out.put(translateSubject(subject), translateValue(value)));
        return out;
    }

    private static Map<String, String> pairs(String... entries) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            map.put(entries[i], entries[i + 1]);
        }
        return Collections.unmodifiableMap(map);
    }
}
