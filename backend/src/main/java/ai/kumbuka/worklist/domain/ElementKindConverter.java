/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.jspecify.annotations.Nullable;

import java.util.Locale;

/**
 * Holds an {@link ElementKind} in {@code node_kind} as the name of its
 * constant in lower case, and reads it back from that name (REA-0027 D25).
 * Applied per attribute with {@code @Convert}.
 */
@Converter
public class ElementKindConverter implements AttributeConverter<ElementKind, String> {

    @Override
    public @Nullable String convertToDatabaseColumn(@Nullable ElementKind attribute) {
        return attribute == null ? null : attribute.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public @Nullable ElementKind convertToEntityAttribute(@Nullable String dbData) {
        return dbData == null ? null : ElementKind.valueOf(dbData.toUpperCase(Locale.ROOT));
    }
}
