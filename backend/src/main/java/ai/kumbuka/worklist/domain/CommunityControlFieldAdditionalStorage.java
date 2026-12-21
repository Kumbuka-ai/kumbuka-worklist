/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

/**
 * The additional store of the community build: it keeps nothing beyond the
 * rows the service writes.
 */
@ApplicationScoped
public class CommunityControlFieldAdditionalStorage implements ControlFieldAdditionalStorage {

    @Override
    public void store(ItemAct act, List<CheckedField> values) {
        // The community build keeps no value beyond the rows the service writes.
    }

    @Override
    public void storeDefinition(DeclaredVersion version, SchemaDraft sent) {
        // The community build keeps nothing of a version beyond the rows the service writes.
    }
}
