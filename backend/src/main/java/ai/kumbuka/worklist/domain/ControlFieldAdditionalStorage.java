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
 * The additional store of control field values, one of the three replaceable
 * parts (REA-0026 D5, D26): a public interface with one community default,
 * {@link CommunityControlFieldAdditionalStorage}, which an enterprise build
 * replaces by a CDI alternative with a priority.
 *
 * <p>Called once for every act that writes control field values and once for
 * every version {@code define} writes, in the transaction of that act or
 * version and after the core has written its rows; a failure of the store
 * rolls the act or the version back.
 */
public interface ControlFieldAdditionalStorage {

    /**
     * Stores what this part keeps of the values of an act.
     *
     * @param act    the act, written
     * @param values its checked values, in the order of the version; empty where it
     *               carries none
     */
    void store(ItemAct act, List<CheckedField> values);

    /**
     * Stores what this part keeps of a version {@code define} wrote.
     *
     * @param version the version, written, with everything the service wrote of it
     * @param sent    the version as the type check admitted it, with the members the
     *                build adds to its entries
     */
    void storeDefinition(DeclaredVersion version, SchemaDraft sent);
}
