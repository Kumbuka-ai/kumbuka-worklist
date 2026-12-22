/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.tenancy.Db;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A scope is opened by {@code scope_setting.create}, and that call seeds the
 * four views. An item, an iteration and a milestone created afterwards each
 * carry the number {@code 1} — three different addresses that name three
 * different objects.
 *
 * <h2>What is being defended</h2>
 *
 * <p><strong>Openness through one act.</strong> Before the seeding rule a
 * scope had to have its views declared separately by a caller who
 * knew — a fixture, because nothing else reached the declaration path. The
 * settings row IS the scope-opening act now, and it seeds the four views.
 * A caller opening a scope has no verb to declare a view with and no reason
 * to know one exists; forcing four declarations would be a call the surface
 * cannot support.
 *
 * <p><strong>One counter per view, and there is no other.</strong> Each
 * view — item, iteration, milestone, workstream — has a {@link NumberSpace} row of its
 * own, and that row is the one position. The address form carries the view,
 * so {@code .../item/1}, {@code .../iteration/1} and {@code .../milestone/1}
 * are three different addresses already, and a bare number that had to
 * disambiguate itself across them was solving a problem the address form
 * does not have.
 *
 * <h2>The red state, and how it was observed</h2>
 *
 * <p>The seeding half was observed against {@link ScopeSettingService#create}:
 * removing the {@code selectors.open} loop makes
 * {@link #a_freshly_opened_scope_carries_every_view_seeded} fail, and
 * {@link ItemService#create} refuses with {@code SELECTOR_UNDECLARED} before
 * reaching the allocation. Measured 2026-09-07 against the current build.
 *
 * <p>The separated-counters half was observed against
 * {@link SelectorRegistry#allocate}: routing every allocation to the item
 * selector's counter — collapsing the views to one number line —
 * makes {@link #item_iteration_and_milestone_each_number_from_one_in_a_fresh_scope} fail.
 * Under the collapsed allocator the item is {@code 1}, the iteration is
 * {@code 2} and the milestone is {@code 3}; the case above stays green
 * because the seeding path is unchanged, so the whole probe reads red on
 * the counter half alone, which is the assertion the change would have
 * removed. Measured 2026-09-07.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ScopeOpeningProbeIT {

    @Inject ItemService items;
    @Inject IterationService iterations;
    @Inject MilestoneService milestones;
    @Inject ScopeSettingService settings;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;

    private UUID scope;
    private Long openStatus;

    @BeforeEach
    void aFreshScope() {
        // A fresh scope every case. Under the seeding rule the setting IS
        // the whole opening, so nothing here declares a view — that is what
        // the case below defends.
        scope = UUID.randomUUID();
        openStatus = vocabulary.declareStatus(scope, "open", 1,
            true, false, false, false).pk;
    }

    // ==================================================================
    // Probe 1 — the four views are seeded, on one call
    // ==================================================================

    @Test
    void a_freshly_opened_scope_carries_every_view_seeded() {
        settings.create(scope, Map.of());

        assertThat(selectors.inScope(scope))
            .as("the scope-opening call is one act, and it seeds the four views the "
                + "platform's object model names — item, iteration, milestone and "
                + "workstream. A "
                + "caller opening a scope has no verb to declare a view with, so the "
                + "seeding is what makes any subsequent write reachable at all")
            .containsExactlyInAnyOrderElementsOf(Selector.VIEWS);
    }

    // ==================================================================
    // Probe 2 — the trace of an absent seeding: writes go through
    // ==================================================================

    @Test
    void an_item_and_an_iteration_can_be_created_immediately_after_opening() {
        settings.create(scope, Map.of());

        // Both calls go through without a further declaration. Without the
        // seeding, each would refuse with SELECTOR_UNDECLARED — the trace of
        // an absent view is a refusal on the first write that reaches it,
        // and the writes here are the same two the surface offers on a
        // freshly opened scope.
        Map<String, Object> item = items.create(scope, Acting.creating("probe-subject"), Map.of(
            Field.TITLE.canonicalName(), "the first item",
            Field.STATUS.canonicalName(), vocabulary.requireStatus(scope, openStatus).name)).answer();
        Map<String, Object> iteration = iterations.create(scope, Map.of(
            Field.TITLE.canonicalName(), "the first iteration",
            Field.MOTTO.canonicalName(), "the first iteration",
            Field.DESCRIPTION.canonicalName(), "what it holds")).answer();

        assertThat(item.get(Field.NUMBER.canonicalName())).isNotNull();
        assertThat(iteration.get(Field.NUMBER.canonicalName())).isNotNull();
    }

    // ==================================================================
    // Probe 3 — one counter per view, no other
    // ==================================================================

    @Test
    void item_iteration_and_milestone_each_number_from_one_in_a_fresh_scope() {
        settings.create(scope, Map.of());

        Map<String, Object> item = items.create(scope, Acting.creating("probe-subject"), Map.of(
            Field.TITLE.canonicalName(), "an item",
            Field.STATUS.canonicalName(), vocabulary.requireStatus(scope, openStatus).name)).answer();
        Map<String, Object> iteration = iterations.create(scope, Map.of(
            Field.TITLE.canonicalName(), "a title",
            Field.MOTTO.canonicalName(), "a motto",
            Field.DESCRIPTION.canonicalName(), "a description")).answer();
        Map<String, Object> milestone = milestones.create(scope, Map.of(
            Field.TITLE.canonicalName(), "a goal")).answer();

        // Three of the views, three counters. Each starts at 1, and the address
        // carries the view — so item/1, iteration/1 and milestone/1 are
        // three different addresses that name three different objects, and
        // there is no scope-wide row that would collapse them to one number
        // line.
        assertThat(item.get(Field.NUMBER.canonicalName()))
            .as("the item's number is 1 — the item selector's own counter, first "
                + "allocation")
            .isEqualTo(1L);
        assertThat(iteration.get(Field.NUMBER.canonicalName()))
            .as("the iteration's is 1 — same starting number, different address space, "
                + "because item and iteration name different kinds of thing")
            .isEqualTo(1L);
        assertThat(milestone.get(Field.NUMBER.canonicalName()))
            .as("and the milestone's is 1 — a counter per view, one act to open them all")
            .isEqualTo(1L);

        // A second item and a second iteration keep to their own counters.
        Map<String, Object> secondItem = items.create(scope,
                Acting.creating("probe-subject"), Map.of(
            Field.TITLE.canonicalName(), "a second item",
            Field.STATUS.canonicalName(), vocabulary.requireStatus(scope, openStatus).name)).answer();
        Map<String, Object> secondIteration = iterations.create(scope, Map.of(
            Field.TITLE.canonicalName(), "second",
            Field.MOTTO.canonicalName(), "later",
            Field.DESCRIPTION.canonicalName(), "held after")).answer();

        assertThat(secondItem.get(Field.NUMBER.canonicalName())).isEqualTo(2L);
        assertThat(secondIteration.get(Field.NUMBER.canonicalName())).isEqualTo(2L);
    }

    // ==================================================================
    // Probe 4 — the settings exist from the moment the scope is opened
    // ==================================================================

    /**
     * A scope opened without a number reads back its settings: the pointer
     * empty and the default column set empty, and none of the four
     * cardinality numbers of the running service (TAR-0002 B11).
     *
     * <p>The row in the store carries the defaults {@code V2__vocabulary_and_planning.sql} gives
     * the four
     * columns, which are the constants of REA-0011 D9 — the values the
     * previous image, which still reads the columns, finds at a row this
     * release writes. The four numbers below are written here from D9.
     */
    @Test
    void a_scope_opened_without_a_number_reads_back_its_settings() throws SQLException {
        settings.create(scope, Map.of());

        Map<String, Object> read = settings.read(scope);
        assertThat(read.get("current_iteration")).as("the pointer is empty").isNull();
        assertThat(read.get("default_columns"))
            .as("the default column set is the empty one")
            .isEqualTo(List.of());
        assertThat(read.get("conflict_token")).as("and the row carries a token").isNotNull();
        assertThat(read.keySet())
            .as("the answer carries none of the four retired numbers")
            .doesNotContainAnyElementsOf(List.of("max_planned_iterations",
                "warn_planned_iterations", "max_memberships_per_iteration",
                "warn_memberships_per_iteration"));

        try (Connection c = Db.asService()) {
            Db.bindTenant(c, PlanningFixture.boundTenant());
            try (PreparedStatement st = c.prepareStatement(
                    "SELECT max_planned_iterations, warn_planned_iterations, "
                        + "max_memberships_per_iteration, warn_memberships_per_iteration "
                        + "FROM worklist.scope_setting WHERE scope_id = ?")) {
                st.setObject(1, scope);
                try (ResultSet row = st.executeQuery()) {
                    assertThat(row.next()).as("the opening wrote the row").isTrue();
                    assertThat(List.of(row.getInt(1), row.getInt(2), row.getInt(3),
                            row.getInt(4)))
                        .as("the previous image reads the bounds of D9 at a row this "
                            + "release writes")
                        .containsExactly(100, 100, 1000, 1000);
                }
            }
        }
    }
}
