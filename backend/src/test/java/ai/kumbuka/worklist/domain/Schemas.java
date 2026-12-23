/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Item types with a version of their schema in force, as the probes stage
 * them through the service: declared with {@code type_declare}, written with
 * {@code define} and put in force with {@code activate}, by a person, each
 * carried out. Nothing here writes a row around the service.
 */
public final class Schemas {

    private Schemas() {
    }

    /**
     * Declares the type, defines a version of its schema and puts that version
     * in force: the first version where the type was not declared before.
     *
     * @return the number of the version put in force
     */
    public static int inForce(ItemTypeService types, UUID scope, String type,
                              Map<String, Object> version) {
        types.declare(scope, type, Acting.managingSchemas());
        int number = ((Number) types.define(scope, type, version,
                Set.of(), Acting.managingSchemas()).answer().get("version"))
            .intValue();
        types.activate(scope, type, number, true, Acting.managingSchemas());
        return number;
    }

    /** A version as {@code define} takes it: its fields and its enumerations. */
    public static Map<String, Object> version(List<Map<String, Object>> schema,
                                              List<Map<String, Object>> enumerations) {
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("schema", schema);
        version.put("enumerations", enumerations);
        return version;
    }

    /** A version of the fields given and no enumeration. */
    @SafeVarargs
    public static Map<String, Object> version(Map<String, Object>... schema) {
        return version(Arrays.asList(schema), List.of());
    }

    /** One field of a schema as {@code define} takes it. */
    public static Map<String, Object> field(String name, String type, boolean many,
                                            boolean required, @Nullable String enumeration) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("name", name);
        field.put("type", type);
        if (enumeration != null) {
            field.put("enumeration", enumeration);
        }
        field.put("many", many);
        field.put("required", required);
        return field;
    }

    /** An optional field holding one value of its type. */
    public static Map<String, Object> optional(String name, String type) {
        return field(name, type, false, false, null);
    }

    /** An enumeration and its values, in their order. */
    public static Map<String, Object> enumeration(String name, String... values) {
        Map<String, Object> enumeration = new LinkedHashMap<>();
        enumeration.put("name", name);
        enumeration.put("values", List.of(values));
        return enumeration;
    }
}
