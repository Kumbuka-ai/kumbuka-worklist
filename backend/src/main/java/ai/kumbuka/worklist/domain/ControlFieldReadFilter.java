/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.util.Optional;

/**
 * The read filter of control field values, one of the three replaceable parts
 * (REA-0026 D5, D26): a public interface with one community default,
 * {@link CommunityControlFieldReadFilter}, which an enterprise build replaces
 * by a CDI alternative with a priority.
 *
 * <p>Asked two questions. {@link #answered} is called for every control field
 * value the service answers under the declaration of its field, a single value
 * and a whole list. {@link #answeredUndeclared} is called for every value of a
 * draft whose name the version in force of the item's type does not declare
 * at the top of its schema, and for every value of a draft whose item has no
 * type or whose type has no version in force (REA-0019 D16): a value a
 * replaced filter hid under an earlier declaration must not come out
 * unasked after a change of the type or of the version in force. Neither is
 * called at a {@code define}, nor where the service reads a draft's workspace
 * for itself, at a submit and at a write of the workspace.
 */
public interface ControlFieldReadFilter {

    /**
     * The value to answer in place of the value given.
     *
     * @param field  the control field of the value: its name, its type, and whether
     *               it is marked many
     * @param caller the calling subject, as the service derived it from the token
     * @param value  the value as it would be answered: of a field marked many the
     *               whole list, in the order of its places
     * @return the value to answer; never {@code null}
     */
    Object answered(ControlField field, String caller, Object value);

    /**
     * Whether the caller sees a value of a draft that no field of the version
     * in force declares, and as what.
     *
     * @param caller the calling subject, in the form {@link #answered} receives it
     * @param name   the name the value stands under in the workspace of the draft
     * @param value  the whole value, as written into the workspace
     * @return the value to answer, or empty to withhold it: the name is then left
     *         out of {@code fields.values}; never {@code null}
     */
    Optional<Object> answeredUndeclared(String caller, String name, Object value);
}
