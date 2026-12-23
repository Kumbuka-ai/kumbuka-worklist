/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.surface.SchemaAdditions;
import ai.kumbuka.worklist.surface.SurfaceDeclaration;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.List;

/**
 * A test double of what a build adds to the declaration of {@code define}:
 * the optional member {@code origin}, an object, and the type {@code tree},
 * neutral names no build carries.
 *
 * <p>An alternative without a priority, enabled by the profile of {@link
 * SchemaAdditionsIT}. A test whose profile does not enable it meets the
 * community default, which adds nothing, as {@link
 * CommunitySchemaAdditionsIT} holds.
 */
@Alternative
@ApplicationScoped
public class AddedSchemaMembers implements SchemaAdditions {

    @Override
    public List<Member> members() {
        return List.of(new Member("origin", SurfaceDeclaration.ArgumentType.OBJECT, false,
            "Where the field was taken from."));
    }

    @Override
    public List<FieldType> types() {
        return List.of(new FieldType("tree", "A field whose value is a tree of nodes."));
    }
}
