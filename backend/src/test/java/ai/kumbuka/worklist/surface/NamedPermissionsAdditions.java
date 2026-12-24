/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.List;
import java.util.Map;

/**
 * A test double of what a build adds to the declaration: the permission
 * {@code elsewhere.value.reveal} it checks without a call of its own and the
 * form {@code {"withheld": true}} it may answer in place of a value, neutral
 * names no build carries; no member and no type.
 *
 * <p>An alternative without a priority, enabled by the profile of {@link
 * BuildPermissionsIT}.
 */
@Alternative
@ApplicationScoped
public class NamedPermissionsAdditions implements SchemaAdditions {

    @Override
    public List<Member> members() {
        return List.of();
    }

    @Override
    public List<FieldType> types() {
        return List.of();
    }

    @Override
    public List<String> permissions() {
        return List.of("elsewhere.value.reveal");
    }

    @Override
    public List<ValueForm> forms() {
        return List.of(new ValueForm(Map.of("withheld", true),
            "A value withheld from this caller."));
    }
}
