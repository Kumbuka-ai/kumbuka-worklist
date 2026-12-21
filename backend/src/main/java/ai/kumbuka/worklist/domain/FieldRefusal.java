/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

/**
 * One refusal of the check of a write of control fields: its code, and the
 * field it concerns by its declared name, never a value (DEC-0060/C5,
 * DEC-0056/C21).
 *
 * @param code  the contract refusal code
 * @param field the name of the field, as the version declares it
 */
public record FieldRefusal(Code code, String field) {

    /** Where the values of an item travel: {@code fields.values.<field>} (REA-0019 D7). */
    public static final String VALUES = "fields.values.";

    /** The four contract refusal codes a type check answers with (REA-0026 D26). */
    public enum Code {
        /** The write carries a field the version does not declare. */
        CONTRACT_FIELD_UNDECLARED,
        /** The version requires the field, and the item carries no value of it. */
        CONTRACT_FIELD_MISSING,
        /** The value is not of its field's type, or of its field's form: one or many. */
        CONTRACT_FIELD_MISTYPED,
        /** The value is no value of its field's enumeration. */
        CONTRACT_VALUE_UNENUMERATED;

        /** The reason the service refuses with for this code. */
        WorklistException.Reason reason() {
            return switch (this) {
                case CONTRACT_FIELD_UNDECLARED -> WorklistException.Reason.CONTRACT_FIELD_UNDECLARED;
                case CONTRACT_FIELD_MISSING -> WorklistException.Reason.CONTRACT_FIELD_MISSING;
                case CONTRACT_FIELD_MISTYPED -> WorklistException.Reason.CONTRACT_FIELD_MISTYPED;
                case CONTRACT_VALUE_UNENUMERATED ->
                    WorklistException.Reason.CONTRACT_VALUE_UNENUMERATED;
            };
        }
    }

    /** Where the value of the field travels. */
    public String path() {
        return VALUES + field;
    }
}
