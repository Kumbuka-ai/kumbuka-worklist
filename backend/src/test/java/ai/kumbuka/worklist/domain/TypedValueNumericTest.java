/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The one bound of a number, the digits the store's NUMERIC holds: 131,072
 * before the point and 16,383 after it, decided from precision and scale
 * without writing the number out. The type check and the listing filter both
 * read a number through it. Every expectation is a literal written here.
 */
class TypedValueNumericTest {

    @Test
    void a_decimal_at_the_bound_is_held_and_one_digit_beyond_it_is_not() {
        assertThat(TypedValue.numeric(new BigDecimal("1E+131071")))
            .as("131,072 digits before the point").isPresent();
        assertThat(TypedValue.numeric(new BigDecimal("1E+131072")))
            .as("131,073 digits before the point").isEmpty();
        assertThat(TypedValue.numeric(new BigDecimal("1E-16383")))
            .as("16,383 digits after the point").isPresent();
        assertThat(TypedValue.numeric(new BigDecimal("1E-16384")))
            .as("16,384 digits after the point").isEmpty();
    }

    @Test
    void a_decimal_far_beyond_the_bound_is_refused_at_once() {
        for (String literal : List.of("1E+100000000", "-1E+100000000", "1E-100000000",
                "1E+999999999")) {
            assertThat(assertTimeoutPreemptively(Duration.ofSeconds(1),
                    () -> TypedValue.numeric(new BigDecimal(literal))))
                .as(literal).isEmpty();
        }
    }

    @Test
    void a_held_decimal_keeps_its_scale_and_a_zero_with_a_negative_scale_takes_scale_0() {
        assertThat(TypedValue.numeric(new BigDecimal("1000.0"))).contains(new BigDecimal("1000.0"))
            .hasValueSatisfying(held -> assertThat(held.scale()).isEqualTo(1));
        assertThat(TypedValue.numeric(new BigDecimal("1E+3")))
            .hasValueSatisfying(held -> assertThat(held.scale()).isEqualTo(-3));
        assertThat(TypedValue.numeric(new BigDecimal("0E+100000000")))
            .hasValueSatisfying(held -> assertThat(held.scale()).isZero());
    }
}
