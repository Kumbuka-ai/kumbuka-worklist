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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A read filter that withholds values from a caller without a right, for the
 * build test of a write over a withheld value ({@link WithheldWriteIT};
 * REA-0019 D21): from a caller whose facts do not name {@link #RIGHT} it
 * withholds the field {@code secret} whole and the member {@code b} of the
 * field {@code rec}, answering each in the form {@code {"held-back": "yes"}},
 * and it leaves out the value of a draft no field in force declares under the
 * name {@code gone}. A caller whose facts name the right is answered every
 * value as it stands.
 *
 * <p>The right is one the owner holds and an item author does not, so that
 * the two callers of the test differ by their roles alone; which right it is
 * decides nothing else.
 *
 * <p>Test code only, and enabled by a test profile alone: an {@link
 * Alternative} without a priority (REA-0026 D26).
 */
@Alternative
@ApplicationScoped
public class WithheldReadFilter implements ControlFieldReadFilter {

    /** The right that lets a caller see every value. */
    static final String RIGHT = "worklist.schema.manage";

    @Override
    public Object answered(ControlField field, CallerFacts caller, Object value) {
        if (caller.rights().contains(RIGHT)) {
            return value;
        }
        if ("secret".equals(field.name)) {
            return Map.of("held-back", "yes");
        }
        if ("rec".equals(field.name) && value instanceof Map<?, ?> members
                && members.containsKey("b")) {
            Map<Object, Object> shown = new LinkedHashMap<>(members);
            shown.put("b", Map.of("held-back", "yes"));
            return shown;
        }
        return value;
    }

    @Override
    public Optional<Object> answeredUndeclared(CallerFacts caller, String name, Object value) {
        return !caller.rights().contains(RIGHT) && "gone".equals(name) ? Optional.empty()
            : Optional.of(value);
    }

    /** Every field may be listed by: this double is about the values answered. */
    @Override
    public boolean listable(List<ControlField> declarations, CallerFacts caller) {
        return true;
    }
}
