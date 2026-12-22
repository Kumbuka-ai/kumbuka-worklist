/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.security.contract.AuthenticationContext;
import ai.kumbuka.security.contract.CallFacts;
import ai.kumbuka.security.contract.ScopeGrant;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The facts the read filter is told, filled from the facts the service
 * established for the call (REA-0019 D15): their subject and their rights in
 * the scope addressed, a right no catalogue of the core holds as well, and,
 * without facts, the subject given and no right -- never rights from
 * anywhere else.
 */
class CallerFactsTest {

    private static final UUID ADDRESSED = UUID.fromString("0c0a11e5-0000-4000-8000-0000000000a1");
    private static final UUID ELSEWHERE = UUID.fromString("0c0a11e5-0000-4000-8000-0000000000a2");
    private static final UUID TENANT = UUID.fromString("0c0a11e5-0000-4000-8000-0000000000a3");

    private static CallFacts established(UUID scope, Set<String> permissions) {
        return new CallFacts("the-subject", Optional.empty(), Set.of("owner"), permissions,
            Set.of(new ScopeGrant(scope, "a-scope")), TENANT, "a-client",
            new AuthenticationContext("pwd", "", Instant.EPOCH));
    }

    @Test
    void the_facts_of_the_call_give_the_subject_and_every_right_a_foreign_one_among_them() {
        CallerFacts told = CallerFacts.of(Optional.of(established(ADDRESSED,
                Set.of("worklist.view.read", "elsewhere.field.inspect"))),
            "unused-subject", ADDRESSED);
        assertThat(told).isEqualTo(new CallerFacts("the-subject",
            Set.of("worklist.view.read", "elsewhere.field.inspect")));
    }

    @Test
    void facts_that_name_another_scope_give_the_subject_and_no_right() {
        CallerFacts told = CallerFacts.of(Optional.of(established(ELSEWHERE,
            Set.of("worklist.view.read"))), "unused-subject", ADDRESSED);
        assertThat(told).isEqualTo(new CallerFacts("the-subject", Set.of()));
    }

    @Test
    void a_call_without_facts_gives_the_subject_given_and_no_right() {
        assertThat(CallerFacts.of(Optional.empty(), "a-subject", ADDRESSED))
            .isEqualTo(new CallerFacts("a-subject", Set.of()));
        assertThat(CallerFacts.of(Optional.empty(), "", ADDRESSED))
            .as("an anonymous identity").isEqualTo(new CallerFacts("", Set.of()));
    }

    @Test
    void the_rights_cannot_change_after_the_facts_are_made() {
        Set<String> rights = new java.util.HashSet<>(Set.of("worklist.view.read"));
        CallerFacts told = new CallerFacts("s", rights);
        rights.add("worklist.item.update");
        assertThat(told.rights()).containsExactly("worklist.view.read");
    }
}
