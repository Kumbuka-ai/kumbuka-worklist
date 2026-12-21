/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One value of a control field in the type of its field, as the store holds
 * it: exactly one of the five typed columns is set. A ref and a secret
 * reference are held as text, a choice as the identity of its enumeration
 * value.
 *
 * @param booleanValue the value of a boolean field; absent for every other type
 * @param numberValue  the value of a number field, an exact decimal; absent for every other type
 * @param dateValue    the value of a date field; absent for every other type
 * @param textValue    the value of a text, ref or secret_ref field; absent for every other type
 * @param choiceId     the enumeration value of a choice field; absent for every other type
 */
public record TypedValue(@Nullable Boolean booleanValue, @Nullable BigDecimal numberValue,
                         @Nullable LocalDate dateValue, @Nullable String textValue,
                         @Nullable Long choiceId) {

    /** The longest text a text field takes, counted in code points as the store counts it. */
    public static final int TEXT_BOUND = 4096;

    static TypedValue ofBoolean(boolean value) {
        return new TypedValue(value, null, null, null, null);
    }

    static TypedValue ofNumber(BigDecimal value) {
        return new TypedValue(null, value, null, null, null);
    }

    static TypedValue ofDate(LocalDate value) {
        return new TypedValue(null, null, value, null, null);
    }

    static TypedValue ofText(String value) {
        return new TypedValue(null, null, null, value, null);
    }

    static TypedValue ofChoice(long enumerationValueId) {
        return new TypedValue(null, null, null, null, enumerationValueId);
    }
}
