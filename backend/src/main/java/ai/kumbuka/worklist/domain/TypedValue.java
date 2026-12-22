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
import java.util.Optional;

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

    /** The most digits before the decimal point the store's NUMERIC holds. */
    public static final int NUMERIC_INTEGER_DIGITS = 131_072;

    /** The most digits after the decimal point the store's NUMERIC holds. */
    public static final int NUMERIC_FRACTION_DIGITS = 16_383;

    /**
     * A decimal as the store's NUMERIC holds it, if it can: a zero written
     * with a negative scale at scale 0, every other decimal as given; empty for
     * one with more digits before or after the point than NUMERIC holds. Decided
     * from its precision and scale alone, never by writing it out in its
     * digits: {@code 1E+100000000} is a few bytes and a hundred million digits.
     */
    static Optional<BigDecimal> numeric(BigDecimal decimal) {
        BigDecimal held = decimal.signum() == 0 && decimal.scale() < 0
            ? decimal.setScale(0) : decimal;
        return held.precision() - (long) held.scale() <= NUMERIC_INTEGER_DIGITS
                && held.scale() <= NUMERIC_FRACTION_DIGITS
            ? Optional.of(held) : Optional.empty();
    }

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
