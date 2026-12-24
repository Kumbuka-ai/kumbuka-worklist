/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * The item type {@code define} writes a version of, with its scope, as the
 * type check of the definition is told it beside the version (REA-0019 D19).
 * The type is named as the call names it; whether the scope declares it is
 * not decided here, and the check is told it for a name the scope does not
 * declare as well.
 *
 * @param scopeId the technical identity of the scope, as the directory resolved it
 * @param type    the name of the item type, as the call names it
 */
public record DefinedType(UUID scopeId, String type) {

    public DefinedType {
        Objects.requireNonNull(scopeId, "scopeId");
        Objects.requireNonNull(type, "type");
    }
}
