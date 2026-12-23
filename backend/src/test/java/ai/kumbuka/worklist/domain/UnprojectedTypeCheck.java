/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.List;
import java.util.Map;

/**
 * A type check that admits a field of a type the store carries in the
 * elements of a list and not in the projection of the lists in force, for the
 * build test of the projected types in the core (REA-0027 D5, D24, D25): it
 * admits every version at {@code define}, checks a field of any other type as
 * the community default does, and hands over each value of a field of the
 * type {@link #UNPROJECTED} as a text, unchecked.
 *
 * <p>Test code only, and enabled by a test profile alone: an {@link
 * Alternative} without a priority (REA-0026 D26). It checks nothing a build's
 * check would; a value that is no string fails the test loudly.
 */
@Alternative
@ApplicationScoped
public class UnprojectedTypeCheck implements ControlFieldTypeCheck {

    /**
     * The type, as the store names it: taken by {@code
     * ck_item_field_list_element_value_type}, not by {@code
     * ck_item_field_member_value_type}. Test code only.
     */
    static final String UNPROJECTED = "versioned_ref";

    private final ControlFieldTypeCheck community = new CommunityControlFieldTypeCheck();

    @Override
    public List<FieldRefusal> refusals(DeclaredVersion version, List<FieldContract> contract,
                                       Map<String, Object> values) {
        return community.refusals(version, contract.stream()
            .filter(row -> !UNPROJECTED.equals(row.field().type))
            .toList(), values);
    }

    @Override
    public CheckedField checked(DeclaredVersion version, ControlField field, Object value) {
        if (!UNPROJECTED.equals(field.type)) {
            return community.checked(version, field, value);
        }
        List<?> given = field.many ? (List<?>) value : List.of(value);
        return new CheckedField(field, given.stream()
            .map(element -> TypedValue.ofText((String) element))
            .toList());
    }

    @Override
    public List<DefinitionRefusal> definitionRefusals(SchemaDraft version) {
        return List.of();
    }
}
