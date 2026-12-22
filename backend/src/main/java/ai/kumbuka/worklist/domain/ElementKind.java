/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

/**
 * The kind of an element of a list, the structure of REA-0027 D2 and no type
 * of the catalogue: an element holding one value, one holding the members of
 * a record as its children, and one holding the values or records of a member
 * marked many as its children (D25). Held in {@code node_kind} by {@link
 * ElementKindConverter}, as the name of the constant in lower case, the three
 * values the store's check {@code ck_item_field_list_element_node_kind} takes.
 *
 * <p>The core decides the kind from the structure of the declaration alone
 * ({@link FieldTree}): a field or member with members declared under it takes
 * the kind {@link #RECORD}, a member marked many the kind {@link #LIST}, every
 * other member and every element of a list the kind {@link #VALUE}.
 */
public enum ElementKind {

    /** One value, in the typed column of its declaration. */
    VALUE,

    /** The members of one record, as its children; no value. */
    RECORD,

    /** The values or records of a member marked many, as its children; no value. */
    LIST
}
