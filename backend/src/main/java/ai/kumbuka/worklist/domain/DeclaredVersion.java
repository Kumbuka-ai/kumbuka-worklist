/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.util.List;
import java.util.Optional;

/**
 * A version of the schema of an item type with everything it declares, as
 * the store holds it: its fields in their order, its enumerations and their
 * values.
 *
 * @param type         the item type the version belongs to
 * @param version      the version
 * @param fields       its control fields, in the order {@code define} wrote them
 * @param enumerations its enumerations
 * @param values       the values of its enumerations, by enumeration and place
 */
public record DeclaredVersion(ItemType type, TypeSchemaVersion version, List<ControlField> fields,
                              List<Enumeration> enumerations, List<EnumerationValue> values) {

    public DeclaredVersion {
        fields = List.copyOf(fields);
        enumerations = List.copyOf(enumerations);
        values = List.copyOf(values);
    }

    /** The field of that name at the top of the schema, if the version declares one. */
    public Optional<ControlField> field(String name) {
        return fields.stream()
            .filter(field -> field.parentFieldId == null && field.name.equals(name))
            .findFirst();
    }

    /** The fields at the top of the schema, in their order. */
    public List<ControlField> topFields() {
        return fields.stream().filter(field -> field.parentFieldId == null).toList();
    }

    /** The value of an enumeration of that text, if the enumeration declares one. */
    public Optional<EnumerationValue> value(long enumerationId, String text) {
        return values.stream()
            .filter(value -> value.enumerationId == enumerationId && value.value.equals(text))
            .findFirst();
    }

    /** The value of that identity, if one of the version's enumerations declares it. */
    public Optional<EnumerationValue> value(long id) {
        return values.stream().filter(value -> value.id == id).findFirst();
    }

    /** The enumeration of that identity, if the version declares it. */
    public Optional<Enumeration> enumeration(long id) {
        return enumerations.stream().filter(enumeration -> enumeration.id == id).findFirst();
    }
}
