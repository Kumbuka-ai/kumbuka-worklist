/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.util.List;

/**
 * The value of one field of an admitted act, typed: one value for a field not
 * marked many, the list of its values in the order given for one marked many,
 * none for an empty list.
 *
 * @param field  the field of the version
 * @param values its typed values, one for a field not marked many
 */
public record CheckedField(ControlField field, List<TypedValue> values) {

    public CheckedField {
        values = List.copyOf(values);
        if (!field.many && values.size() != 1) {
            throw new IllegalArgumentException("a field not marked many has one value");
        }
    }

    /** The one value of a field not marked many. */
    public TypedValue value() {
        return values.get(0);
    }
}
