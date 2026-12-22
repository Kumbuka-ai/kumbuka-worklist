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
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read filter of the community build answers every question as the
 * community build always has (REA-0019 D15, D16; ADR-0018/C12): every value as
 * it stands, every draft value no field declares as it stands, and every field
 * may be listed by, whatever facts of the call it is told -- no subject, no
 * right and a right no catalogue of the core holds alike.
 */
class CommunityReadFilterTest {

    private final ControlFieldReadFilter community = new CommunityControlFieldReadFilter();

    private static final List<CallerFacts> TOLD = List.of(
        new CallerFacts("", Set.of()),
        new CallerFacts("a-subject", Set.of("worklist.view.read")),
        new CallerFacts("a-subject", Set.of("elsewhere.field.inspect")));

    @Test
    void every_field_may_be_listed_by_whatever_the_facts() {
        ControlField number = field("size", "number");
        ControlField text = field("size", "text");
        for (CallerFacts caller : TOLD) {
            assertThat(community.listable(List.of(number), caller)).as("%s", caller).isTrue();
            assertThat(community.listable(List.of(number, text), caller))
                .as("two declarations of one name, %s", caller).isTrue();
        }
    }

    @Test
    void every_value_is_answered_as_it_stands_whatever_the_facts() {
        for (CallerFacts caller : TOLD) {
            assertThat(community.answered(field("size", "number"), caller, new BigDecimal("3")))
                .isEqualTo(new BigDecimal("3"));
            assertThat(community.answered(field("tags", "text"), caller, List.of("a", "b")))
                .isEqualTo(List.of("a", "b"));
            assertThat(community.answeredUndeclared(caller, "stray", "s"))
                .isEqualTo(Optional.of("s"));
        }
    }

    private static ControlField field(String name, String type) {
        ControlField field = new ControlField();
        field.name = name;
        field.type = type;
        return field;
    }
}
