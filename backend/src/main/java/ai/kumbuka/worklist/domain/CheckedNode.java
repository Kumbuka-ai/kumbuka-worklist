/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The value of one field as the type check admitted it: a tree the core
 * writes as the elements of a list (REA-0027 D2, D7, D25).
 *
 * <p>Three shapes, the structure of a value and no type of the catalogue: a
 * value, the members of one record by their declared names, and an ordered
 * list of nodes. The community type check hands over a value for a field not
 * marked many and a list of values for one marked many; a check that carries
 * fields with members hands over the members as well.
 *
 * <p>The core places each node against the declaration of the version and
 * stops the act where it does not fit (REA-0027 D24); the shape alone decides
 * nothing.
 */
public sealed interface CheckedNode {

    /** One value, typed in the type of its declaration. */
    record Value(TypedValue value) implements CheckedNode {

        public Value {
            Objects.requireNonNull(value, "a value node holds a value");
        }
    }

    /**
     * The members of one record by their declared names; a member not sent
     * is absent.
     *
     * @param members the node of each member sent, by its name, in the order given
     */
    record Members(Map<String, CheckedNode> members) implements CheckedNode {

        public Members {
            Map<String, CheckedNode> copy = new LinkedHashMap<>();
            members.forEach((name, node) -> copy.put(Objects.requireNonNull(name,
                "a member has a name"), Objects.requireNonNull(node, "a member has a node")));
            members = Collections.unmodifiableMap(copy);
        }
    }

    /**
     * The nodes of a list, in the order given; none for an empty list.
     *
     * @param items the nodes, in the order given
     */
    record Items(List<CheckedNode> items) implements CheckedNode {

        public Items {
            items = List.copyOf(items);
        }
    }
}
