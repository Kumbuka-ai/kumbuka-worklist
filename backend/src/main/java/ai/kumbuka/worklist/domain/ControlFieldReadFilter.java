/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

/**
 * The read filter of control field values, one of the three replaceable parts
 * (REA-0026 D5, D26): a public interface with one community default,
 * {@link CommunityControlFieldReadFilter}, which an enterprise build replaces
 * by a CDI alternative with a priority.
 *
 * <p>Called for every control field value the service answers, a single value
 * and a whole list, and at no {@code define}.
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
}
