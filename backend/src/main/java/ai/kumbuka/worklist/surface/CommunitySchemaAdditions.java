/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

/**
 * What the community build adds to the declaration of {@code define}:
 * nothing. An entry of {@code fields.schema} takes the six members of the
 * core and a field the types of the community catalogue; a member beyond
 * them is refused by the core as {@code CONTRACT_FIELD_UNDECLARED} at its
 * entry, and a field of another type by the community type check (REA-0019
 * D18; REA-0026 D26).
 */
@ApplicationScoped
public class CommunitySchemaAdditions implements SchemaAdditions {

    @Override
    public List<Member> members() {
        return List.of();
    }

    @Override
    public List<FieldType> types() {
        return List.of();
    }
}
