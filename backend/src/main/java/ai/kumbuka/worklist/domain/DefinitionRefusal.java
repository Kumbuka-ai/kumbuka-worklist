/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

/**
 * One refusal of the check of a version {@code define} would write: its code
 * and the position of the entry of {@code fields.schema} it concerns, never a
 * name or a value the caller sent (DEC-0043 R18, R19).
 *
 * @param code  the contract refusal code
 * @param entry the position of the entry in {@code fields.schema}, from 0
 */
public record DefinitionRefusal(FieldRefusal.Code code, int entry) {

    /** Where the fields of a version travel in {@code define}. */
    public static final String SCHEMA = "fields.schema";

    /** Where the entry travels: {@code fields.schema[2]}. */
    public String path() {
        return SCHEMA + "[" + entry + "]";
    }
}
