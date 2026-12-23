/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * What {@code define} hands in: a complete version of the schema of an item
 * type, its form checked, without what the service assigns -- the number and
 * the state (REA-0019 D5).
 *
 * @param schema       the control fields, in their order
 * @param enumerations the enumerations, each with its values in their order
 * @param added        for each entry of the schema, in its order, the members it
 *                     carried that the build adds to an entry beyond the ones the
 *                     core reads, by their declared names and unread; empty for an
 *                     entry that carries none, and for every entry in the community
 *                     build, which adds none. A member neither the core nor the
 *                     build declares is never among them: its entry is refused,
 *                     by the core or by the type check's own refusal of that
 *                     entry.
 */
public record SchemaDraft(List<Entry> schema, List<NamedValues> enumerations,
                          List<Map<String, Object>> added) {

    /**
     * The members the core reads from an entry of {@code fields.schema}, and
     * no build may add again: {@code name}, {@code type}, {@code enumeration},
     * {@code many}, {@code required} and {@code parent}.
     */
    public static final List<String> ENTRY_MEMBERS = List.of(SchemaForm.NAME, SchemaForm.TYPE,
        SchemaForm.ENUMERATION, SchemaForm.MANY, SchemaForm.REQUIRED, SchemaForm.PARENT);

    public SchemaDraft {
        schema = List.copyOf(schema);
        enumerations = List.copyOf(enumerations);
        added = added.stream().<Map<String, Object>>map(Collections::unmodifiableMap).toList();
        if (added.size() != schema.size()) {
            throw new IllegalArgumentException("the added members stand by entry, one map "
                + "for each entry of the schema");
        }
    }

    /**
     * One control field of the version.
     *
     * @param enumeration the enumeration of a choice field, by its name; absent for
     *                    every other type
     * @param parent      the position in the schema of the field it is a member of,
     *                    lower than its own; absent for a field at the top
     */
    public record Entry(String name, String type, @Nullable String enumeration, boolean many,
                        boolean required, @Nullable Integer parent) {

        /** A field at the top of the schema. */
        public Entry(String name, String type, @Nullable String enumeration, boolean many,
                     boolean required) {
            this(name, type, enumeration, many, required, null);
        }
    }

    /** An enumeration and its values, in their order. */
    public record NamedValues(String name, List<String> values) {

        public NamedValues {
            values = List.copyOf(values);
        }
    }
}
