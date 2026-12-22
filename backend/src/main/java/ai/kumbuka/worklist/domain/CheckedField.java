/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.util.List;
import java.util.Objects;

/**
 * The value of one field of an admitted act: the field it is written for, and
 * the tree the type check admitted for it (REA-0027 D7) -- a value for a field
 * not marked many, a list of values for one marked many, members for a field
 * that has members declared under it, and a list of such members for one of
 * those marked many.
 *
 * <p>Whether the tree fits the declaration is not decided here: the core
 * places it against the version when it writes it, and stops the act where it
 * does not fit (REA-0027 D24).
 *
 * @param field the field of the version
 * @param tree  the value as the type check admitted it
 */
public record CheckedField(ControlField field, CheckedNode tree) {

    public CheckedField {
        Objects.requireNonNull(field, "a checked value names its field");
        Objects.requireNonNull(tree, "a checked value holds a tree");
    }

    /**
     * The flat value of a field without members: its one value for a field
     * not marked many, the list of its values in the order given, none for an
     * empty list, for one marked many.
     *
     * @throws IllegalArgumentException where a field not marked many is given
     *                                  other than one value
     */
    public CheckedField(ControlField field, List<TypedValue> values) {
        this(field, flat(field, values));
    }

    /** The one value of a field not marked many, where the tree is a value. */
    public TypedValue value() {
        if (field.many || !(tree instanceof CheckedNode.Value one)) {
            throw new IllegalStateException("a field not marked many has one value");
        }
        return one.value();
    }

    /**
     * The typed values of a field without members: its one value, or every
     * element of its list in the order given, none for an empty list.
     */
    public List<TypedValue> values() {
        return switch (tree) {
            case CheckedNode.Value one -> List.of(one.value());
            case CheckedNode.Items items -> items.items().stream().map(CheckedField::flat).toList();
            case CheckedNode.Members ignored ->
                throw new IllegalStateException("a field with members has no flat values");
        };
    }

    private static CheckedNode flat(ControlField field, List<TypedValue> values) {
        if (!field.many) {
            if (values.size() != 1) {
                throw new IllegalArgumentException("a field not marked many has one value");
            }
            return new CheckedNode.Value(values.get(0));
        }
        return new CheckedNode.Items(values.stream()
            .<CheckedNode>map(CheckedNode.Value::new)
            .toList());
    }

    private static TypedValue flat(CheckedNode item) {
        if (item instanceof CheckedNode.Value one) {
            return one.value();
        }
        throw new IllegalStateException("a list of values holds values");
    }
}
