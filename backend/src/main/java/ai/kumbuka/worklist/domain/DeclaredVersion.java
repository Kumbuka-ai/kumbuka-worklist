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
 * the store holds it: its fields in their order, the members of a record
 * among them, its enumerations and their values.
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

    /**
     * The members declared under a field or member, in the order of their
     * declaration; none for a field without members. The structure of the
     * declaration alone, never the name of a type, says whether a field has
     * members (REA-0027 D22).
     */
    public List<ControlField> membersOf(ControlField field) {
        return fields.stream()
            .filter(member -> field.id.equals(member.parentFieldId))
            .toList();
    }

    /** Whether members are declared under the field or member. */
    public boolean hasMembers(ControlField field) {
        return fields.stream().anyMatch(member -> field.id.equals(member.parentFieldId));
    }

    /**
     * Whether a value of the field is held as a list: the field is marked
     * many, or members are declared under it (REA-0027 D2).
     */
    public boolean heldAsList(ControlField field) {
        return field.many || hasMembers(field);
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
