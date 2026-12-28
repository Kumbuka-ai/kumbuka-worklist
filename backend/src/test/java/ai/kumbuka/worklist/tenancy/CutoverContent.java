/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The content of the store line of one tenant, table by table, in a form two
 * runs of the copy can be compared in: every row as JSON without its
 * surrogate keys, each key replaced by what identifies the row it points at
 * (a status by its name, an act by the number of its item, a field by its
 * type and name, a choice by its value, the parent of an element of a list
 * by the places from the top of its list down to it, in the list of the
 * element itself), and without the times the copy
 * stamps with its own run (the time an item type is declared, its version
 * defined and put in force, and an act taken).
 *
 * <p>Every table of the schema {@code worklist} but Flyway's history is
 * read, from the catalogue; a table this class names no key for is compared
 * whole, so a table a later migration adds is compared too, and its own keys
 * make two runs differ until they are named here.
 */
final class CutoverContent {

    /**
     * Per table: the columns left out (surrogate keys and the stamps of the
     * run), and the columns added in their place, as expressions over the row
     * {@code t}.
     */
    private record Shape(Set<String> dropped, Map<String, String> added) {
    }

    private static final String TYPE_OF_VERSION =
        "(SELECT it.name FROM worklist.type_schema_version v "
            + "JOIN worklist.item_type it ON it.id = v.item_type_id WHERE v.id = %s)";
    private static final String FIELD =
        "(SELECT it.name || '.' || f.name FROM worklist.control_field f "
            + "JOIN worklist.type_schema_version v ON v.id = f.definition_version_id "
            + "JOIN worklist.item_type it ON it.id = v.item_type_id WHERE f.id = %s)";
    private static final String ITEM_OF_ACT =
        "(SELECT i.number FROM worklist.item_act a JOIN worklist.item i ON i.id = a.item_id "
            + "WHERE a.id = %s)";
    private static final String ITEM = "(SELECT i.number FROM worklist.item i WHERE i.id = %s)";
    private static final String CHOICE =
        "(SELECT ev.value FROM worklist.enumeration_value ev WHERE ev.id = %s)";
    private static final String ENUMERATION =
        "(SELECT " + TYPE_OF_VERSION.formatted("e.definition_version_id") + " || '.' || e.name "
            + "FROM worklist.enumeration e WHERE e.id = %s)";
    private static final String TYPE = "(SELECT it.name FROM worklist.item_type it WHERE it.id = %s)";
    /**
     * The parent of an element: a parent lies in the list of its child, so
     * the item and the field of the child name its list, and the places from
     * the top of the list down to the parent name it within the list (a place
     * is unique among the children of one parent).
     */
    private static final String PARENT =
        "(WITH RECURSIVE up (id, parent_id, places) AS ("
            + "SELECT p.id, p.parent_element_id, p.ordinal::text "
            + "FROM worklist.item_field_list_element p WHERE p.id = %s "
            + "UNION ALL SELECT q.id, q.parent_element_id, q.ordinal || '.' || up.places "
            + "FROM worklist.item_field_list_element q JOIN up ON q.id = up.parent_id) "
            + "SELECT up.places FROM up WHERE up.parent_id IS NULL)";

    private static final Map<String, Shape> SHAPES = Map.ofEntries(
        Map.entry("selector", new Shape(Set.of("pk"), Map.of())),
        Map.entry("number_space", new Shape(Set.of("pk", "selector_pk"), Map.of("selector",
            "(SELECT s.token FROM worklist.selector s WHERE s.pk = t.selector_pk)"))),
        Map.entry("item_status", new Shape(Set.of("pk"), Map.of())),
        Map.entry("relation_type", new Shape(Set.of("pk", "target_status_pk"), Map.of(
            "target_status",
            "(SELECT s.name FROM worklist.item_status s WHERE s.pk = t.target_status_pk)"))),
        Map.entry("workstream", new Shape(Set.of("id"), Map.of())),
        Map.entry("milestone", new Shape(Set.of("id"), Map.of())),
        Map.entry("iteration", new Shape(Set.of("id"), Map.of())),
        Map.entry("idempotency_key", new Shape(Set.of("id"), Map.of())),
        Map.entry("item_type", new Shape(Set.of("id", "created_at"), Map.of())),
        Map.entry("type_schema_version", new Shape(
            Set.of("id", "item_type_id", "activated_at", "created_at"),
            Map.of("type", TYPE.formatted("t.item_type_id"),
                "in_force", "(t.activated_at IS NOT NULL)"))),
        Map.entry("enumeration", new Shape(Set.of("id", "definition_version_id"),
            Map.of("type", TYPE_OF_VERSION.formatted("t.definition_version_id")))),
        Map.entry("enumeration_value", new Shape(Set.of("id", "enumeration_id"),
            Map.of("enumeration", ENUMERATION.formatted("t.enumeration_id")))),
        Map.entry("control_field", new Shape(
            Set.of("id", "definition_version_id", "enumeration_id", "parent_field_id"),
            Map.of("type", TYPE_OF_VERSION.formatted("t.definition_version_id"),
                "enumeration", ENUMERATION.formatted("t.enumeration_id"),
                "parent", FIELD.formatted("t.parent_field_id")))),
        Map.entry("item", new Shape(Set.of("id", "status_pk", "item_type_id",
            "type_schema_version_id"),
            Map.of("status", "(SELECT s.name FROM worklist.item_status s WHERE s.pk = t.status_pk)",
                "type", TYPE.formatted("t.item_type_id"),
                "version", "(SELECT v.version FROM worklist.type_schema_version v "
                    + "WHERE v.id = t.type_schema_version_id)"))),
        Map.entry("item_reference", new Shape(Set.of("pk"), Map.of())),
        Map.entry("item_relation", new Shape(Set.of("relation_type_pk"), Map.of("relation_type",
            "(SELECT r.name FROM worklist.relation_type r WHERE r.pk = t.relation_type_pk)"))),
        Map.entry("item_criterion", new Shape(Set.of("pk"), Map.of())),
        Map.entry("item_fulfilment", new Shape(Set.of("pk"), Map.of())),
        Map.entry("item_addendum", new Shape(Set.of("pk"), Map.of())),
        Map.entry("item_act", new Shape(Set.of("id", "item_id", "at"),
            Map.of("item", ITEM.formatted("t.item_id")))),
        Map.entry("field_value", new Shape(
            Set.of("id", "act_id", "control_field_id", "enumeration_id", "choice_value_id"),
            Map.of("item", ITEM_OF_ACT.formatted("t.act_id"),
                "field", FIELD.formatted("t.control_field_id"),
                "enumeration", ENUMERATION.formatted("t.enumeration_id"),
                "choice", CHOICE.formatted("t.choice_value_id")))),
        Map.entry("item_field_list", new Shape(Set.of("id", "act_id", "control_field_id"),
            Map.of("item", ITEM_OF_ACT.formatted("t.act_id"),
                "field", FIELD.formatted("t.control_field_id")))),
        Map.entry("item_field_list_element", new Shape(
            Set.of("id", "field_list_id", "control_field_id", "enumeration_id",
                "choice_value_id", "parent_element_id", "member_field_id", "typed_field_id"),
            Map.of("item", "(SELECT " + ITEM_OF_ACT.formatted("l.act_id")
                    + " FROM worklist.item_field_list l WHERE l.id = t.field_list_id)",
                "field", FIELD.formatted("t.control_field_id"),
                "enumeration", ENUMERATION.formatted("t.enumeration_id"),
                "choice", CHOICE.formatted("t.choice_value_id"),
                "parent", PARENT.formatted("t.parent_element_id"),
                "member", FIELD.formatted("t.member_field_id"),
                "typed", FIELD.formatted("t.typed_field_id")))),
        Map.entry("item_field_value", new Shape(
            Set.of("id", "item_id", "control_field_id", "field_value_id", "act_id",
                "choice_value_id", "item_type_id"),
            Map.of("item", ITEM.formatted("t.item_id"),
                "field", FIELD.formatted("t.control_field_id"),
                "act_item", ITEM_OF_ACT.formatted("t.act_id"),
                "value_item", "(SELECT " + ITEM_OF_ACT.formatted("fv.act_id")
                    + " FROM worklist.field_value fv WHERE fv.id = t.field_value_id)",
                "choice", CHOICE.formatted("t.choice_value_id"),
                "type", TYPE.formatted("t.item_type_id")))),
        Map.entry("item_field_member", new Shape(
            Set.of("id", "item_id", "control_field_id", "field_list_id", "choice_value_id",
                "item_type_id"),
            Map.of("item", ITEM.formatted("t.item_id"),
                "field", FIELD.formatted("t.control_field_id"),
                "list_item", "(SELECT " + ITEM_OF_ACT.formatted("l.act_id")
                    + " FROM worklist.item_field_list l WHERE l.id = t.field_list_id)",
                "choice", CHOICE.formatted("t.choice_value_id"),
                "type", TYPE.formatted("t.item_type_id")))),
        Map.entry("item_draft_fields", new Shape(Set.of("id", "item_id"),
            Map.of("item", ITEM.formatted("t.item_id")))),
        Map.entry("item_type_act", new Shape(
            Set.of("id", "item_type_id", "definition_version_id", "at"),
            Map.of("type", TYPE.formatted("t.item_type_id"),
                "version", "(SELECT v.version FROM worklist.type_schema_version v "
                    + "WHERE v.id = t.definition_version_id)"))));

    private CutoverContent() {
    }

    /**
     * The content of every table of the store line for one tenant, read as
     * the migrator with the tenant bound, keyed {@code <table>@<tenant>}.
     */
    static Map<String, List<String>> of(String url, UUID tenant) throws SQLException {
        Map<String, List<String>> content = new TreeMap<>();
        try (Connection c = CutoverStock.asMigrator(url)) {
            CutoverStock.bind(c, tenant);
            for (String table : CutoverStock.stockTables(c, "worklist")) {
                if (table.equals("flyway_schema_history")) {
                    continue;
                }
                Shape shape = SHAPES.getOrDefault(table, new Shape(Set.of(), Map.of()));
                StringBuilder row = new StringBuilder("(to_jsonb(t)");
                for (String dropped : shape.dropped()) {
                    row.append(" - '").append(dropped).append("'");
                }
                if (!shape.added().isEmpty()) {
                    row.append(" || jsonb_build_object(");
                    String separator = "";
                    for (Map.Entry<String, String> added : new TreeMap<>(shape.added()).entrySet()) {
                        row.append(separator).append("'").append(added.getKey()).append("', ")
                            .append(added.getValue());
                        separator = ", ";
                    }
                    row.append(")");
                }
                row.append(")::text");
                content.put(table + "@" + tenant, CutoverStock.column(c,
                    "SELECT " + row + " FROM worklist." + table + " t ORDER BY 1"));
            }
        }
        return content;
    }
}
