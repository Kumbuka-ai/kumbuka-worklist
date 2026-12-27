/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The due date of an item and the listing by it, against the running database
 * under the service's own role.
 *
 * <ul>
 *   <li>D1 a day written with {@code create} and with {@code update} reads back
 *       as the same day, and an empty text removes it, as it removes a
 *       priority;</li>
 *   <li>D2 the day changes in the phases draft, open and in_progress, and a
 *       closed item refuses the change by state, keeping its day;</li>
 *   <li>D3 a value that is no day of the form {@code YYYY-MM-DD} is refused
 *       naming {@code fields.due_date}, and nothing is written;</li>
 *   <li>D4 {@code due_until}, {@code due_from} and both together answer exactly
 *       the items due within the bounds, the bound days included, closed items
 *       among them, and never an item without a due date;</li>
 *   <li>D5 {@code overdue} answers the items not closed that are due before the
 *       current day in UTC by the service's clock: an item due on the current
 *       day is not overdue until the day turns at midnight UTC;</li>
 *   <li>D6 a walk over pages of one and of two items under each filter carries
 *       every matching item exactly once.</li>
 * </ul>
 *
 * <p>Every day, title and expectation is a literal written here from the order;
 * none is read from the service. Each case works in a scope of its own, with
 * the statuses {@code planned} (open, actionable), {@code in_progress} and
 * {@code done} (closed).
 *
 * <h2>The red probe</h2>
 *
 * Claimed, not seen: this class needs Docker, which the environment it was
 * written in lacks, and runs in the checks of the pull request. With
 * {@code BY_DUE_UNTIL} compared by {@code <} in place of {@code <=}
 * ({@code ItemRepository.narrow}), D4 turns red at its first assertion, the
 * item due on the bound day missing; with {@code BY_OVERDUE_ON} compared by
 * {@code <=} in place of {@code <}, D5 turns red at its first assertion, the
 * item due on the current day listed; with {@code ItemService.refuseClosed}
 * taken out and {@code DUE_DATE} taken out of the planning case of
 * {@code FieldClass.of}, D2 turns red at its closed item, the change taken.
 */
@QuarkusTest
@TestProfile(SettableClock.Profile.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ItemDueDateIT {

    /** The service's clock in every case: a morning of the 4 March 2031, in UTC. */
    private static final Instant MORNING = Instant.parse("2031-03-04T05:06:07.123456Z");

    @Inject ItemService items;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject SettableClock clock;

    private UUID scope;

    @BeforeEach
    void aScopeOfItsOwn() {
        clock.set(MORNING);
        scope = UUID.randomUUID();
        selectors.open(scope, Selector.ITEM);
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(scope, "planned", 1, true, false, false, false);
        vocabulary.declareStatus(scope, "in_progress", 2, true, true, false, false);
        vocabulary.declareStatus(scope, "done", 3, false, false, true, true);
    }

    // ====================================================================
    // D1: written with create and update, read back, removed
    // ====================================================================

    @Test
    void d1_a_day_written_with_create_and_update_reads_back_and_an_empty_text_removes_it() {
        UUID item = ItemLifecycle.draft(items, scope, fields("carries a day", "2031-03-10"));
        assertThat(items.read(scope, item).get("due_date"))
            .as("the day create wrote").isEqualTo("2031-03-10");

        update(item, "2031-04-01");
        assertThat(items.read(scope, item).get("due_date"))
            .as("the day update wrote").isEqualTo("2031-04-01");

        update(item, "");
        assertThat(items.read(scope, item).get("due_date"))
            .as("an empty text removes the day").isNull();

        UUID without = ItemLifecycle.draft(items, scope, Map.of("title", "carries none"));
        assertThat(items.read(scope, without).get("due_date"))
            .as("an item whose create names none carries none").isNull();
    }

    @Test
    void d1_the_same_day_sent_again_changes_nothing() {
        UUID item = ItemLifecycle.open(items, scope, fields("echoed", "2031-03-10"));
        String token = ItemLifecycle.tokenOf(items, scope, item);

        Written<Map<String, Object>, Item> echoed = items.update(scope, item,
            Map.of("due_date", "2031-03-10", "conflict_token", token),
            Acting.updating(ItemLifecycle.CALLER));

        assertThat(echoed.answer().get("conflict_token"))
            .as("a day equal to the held one keeps the token").isEqualTo(token);
    }

    // ====================================================================
    // D2: changed in draft, open and in_progress; frozen when closed
    // ====================================================================

    @Test
    void d2_the_day_changes_in_draft_open_and_in_progress() {
        UUID draft = ItemLifecycle.draft(items, scope, fields("a draft", "2031-03-10"));
        update(draft, "2031-03-11");
        assertThat(items.read(scope, draft).get("due_date")).isEqualTo("2031-03-11");

        UUID open = ItemLifecycle.open(items, scope, fields("an open item", "2031-03-10"));
        update(open, "2031-03-12");
        assertThat(items.read(scope, open).get("due_date")).isEqualTo("2031-03-12");

        UUID started = ItemLifecycle.inProgress(items, scope, fields("in progress", "2031-03-10"),
            "in_progress");
        assertThat(items.read(scope, started).get("phase")).isEqualTo("in_progress");
        update(started, "2031-03-13");
        assertThat(items.read(scope, started).get("due_date")).isEqualTo("2031-03-13");
    }

    @Test
    void d2_a_closed_item_refuses_a_change_of_its_day_by_state_and_keeps_it() {
        UUID closed = ItemLifecycle.closed(items, scope, fields("closed", "2031-03-10"), "done");
        assertThat(items.read(scope, closed).get("phase")).isEqualTo("closed");

        for (String value : List.of("2031-03-20", "")) {
            WorklistException refusal = refusalFrom(() -> update(closed, value));
            assertThat(refusal.reason())
                .as("a closed item takes no change of its day ('%s')", value)
                .isEqualTo(WorklistException.Reason.TRANSITION_REFUSED);
        }
        assertThat(items.read(scope, closed).get("due_date"))
            .as("the day stays").isEqualTo("2031-03-10");
    }

    // ====================================================================
    // D3: a value of another form is refused naming the field
    // ====================================================================

    @Test
    void d3_a_value_that_is_no_day_is_refused_naming_the_field_and_nothing_is_written() {
        UUID item = ItemLifecycle.open(items, scope, fields("keeps its day", "2031-03-10"));
        String token = ItemLifecycle.tokenOf(items, scope, item);

        for (Object outside : List.of("2031-02-30", "10.03.2031", "2031-3-10", 20310310)) {
            WorklistException refusal = refusalFrom(() -> items.update(scope, item,
                Map.of("due_date", outside, "conflict_token", token),
                Acting.updating(ItemLifecycle.CALLER)));
            assertThat(refusal.reason()).as("'%s'", outside)
                .isEqualTo(WorklistException.Reason.INVALID_VALUE);
            assertThat(refusal.offenders()).containsExactly("fields.due_date");
        }
        WorklistException atCreate = refusalFrom(() -> ItemLifecycle.draft(items, scope,
            fields("refused at create", "tomorrow")));
        assertThat(atCreate.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(atCreate.offenders()).containsExactly("fields.due_date");

        assertThat(items.read(scope, item).get("due_date")).isEqualTo("2031-03-10");
        assertThat(ItemLifecycle.tokenOf(items, scope, item)).isEqualTo(token);
        assertThat(titles(Map.of())).as("the refused create stored nothing")
            .containsExactly("keeps its day");
    }

    // ====================================================================
    // D4: due_until, due_from and both, the bound days included
    // ====================================================================

    @Test
    void d4_the_bounds_answer_exactly_the_items_due_within_them_the_bound_days_included() {
        ItemLifecycle.open(items, scope, fields("due 1 March", "2031-03-01"));
        ItemLifecycle.closed(items, scope, fields("due 2 March, closed", "2031-03-02"), "done");
        ItemLifecycle.draft(items, scope, fields("due 3 March, a draft", "2031-03-03"));
        ItemLifecycle.open(items, scope, fields("due 4 March", "2031-03-04"));
        ItemLifecycle.open(items, scope, fields("due 5 March", "2031-03-05"));
        ItemLifecycle.open(items, scope, Map.of("title", "due on no day"));

        assertThat(titles(Map.of("due_until", "2031-03-03")))
            .as("due on 3 March or before, the bound day included")
            .containsExactly("due 1 March", "due 2 March, closed", "due 3 March, a draft");
        assertThat(titles(Map.of("due_from", "2031-03-03")))
            .as("due on 3 March or after, the bound day included")
            .containsExactly("due 3 March, a draft", "due 4 March", "due 5 March");
        assertThat(titles(Map.of("due_from", "2031-03-02", "due_until", "2031-03-04")))
            .as("both bounds together, both included")
            .containsExactly("due 2 March, closed", "due 3 March, a draft", "due 4 March");
        assertThat(titles(Map.of("due_from", "2031-03-04", "due_until", "2031-03-04")))
            .as("one day as both bounds").containsExactly("due 4 March");
        assertThat(titles(Map.of("due_from", "2031-03-05", "due_until", "2031-03-01")))
            .as("crossed bounds answer an empty page").isEmpty();
        assertThat(titles(Map.of("due_until", "2031-03-03", "phase", "open")))
            .as("combined with the phase").containsExactly("due 1 March");
    }

    // ====================================================================
    // D5: overdue, in UTC by the service's clock
    // ====================================================================

    @Test
    void d5_overdue_answers_the_items_not_closed_due_before_the_current_day() {
        ItemLifecycle.draft(items, scope, fields("draft due 1 March", "2031-03-01"));
        ItemLifecycle.inProgress(items, scope, fields("in progress due 2 March", "2031-03-02"),
            "in_progress");
        ItemLifecycle.open(items, scope, fields("open due 3 March", "2031-03-03"));
        ItemLifecycle.closed(items, scope, fields("closed due 3 March", "2031-03-03"), "done");
        ItemLifecycle.open(items, scope, fields("open due 4 March", "2031-03-04"));
        ItemLifecycle.open(items, scope, fields("open due 5 March", "2031-03-05"));
        ItemLifecycle.open(items, scope, Map.of("title", "open due on no day"));

        assertThat(titles(Map.of("overdue", true)))
            .as("on 4 March: due before it and not closed; the item due today is not overdue")
            .containsExactly("draft due 1 March", "in progress due 2 March", "open due 3 March");
        assertThat(titles(Map.of("overdue", true, "due_from", "2031-03-02")))
            .as("combined with a bound")
            .containsExactly("in progress due 2 March", "open due 3 March");

        clock.set(Instant.parse("2031-03-04T23:59:59.999999Z"));
        assertThat(titles(Map.of("overdue", true)))
            .as("the last microsecond of 4 March in UTC is still 4 March")
            .containsExactly("draft due 1 March", "in progress due 2 March", "open due 3 March");

        clock.set(Instant.parse("2031-03-05T00:00:00Z"));
        assertThat(titles(Map.of("overdue", true)))
            .as("at midnight UTC the item due on 4 March becomes overdue")
            .containsExactly("draft due 1 March", "in progress due 2 March", "open due 3 March",
                "open due 4 March");
    }

    // ====================================================================
    // D6: every matching item once over the pages
    // ====================================================================

    @Test
    void d6_a_walk_over_pages_carries_every_matching_item_exactly_once() {
        for (int day = 1; day <= 7; day++) {
            ItemLifecycle.open(items, scope, fields("due " + day + " March", "2031-03-0" + day));
            ItemLifecycle.open(items, scope, Map.of("title", "undated " + day));
        }
        Map<Map<String, Object>, List<String>> expected = new LinkedHashMap<>();
        expected.put(Map.of("due_until", "2031-03-05"), List.of("due 1 March", "due 2 March",
            "due 3 March", "due 4 March", "due 5 March"));
        expected.put(Map.of("due_from", "2031-03-03"), List.of("due 3 March", "due 4 March",
            "due 5 March", "due 6 March", "due 7 March"));
        expected.put(Map.of("due_from", "2031-03-02", "due_until", "2031-03-06"),
            List.of("due 2 March", "due 3 March", "due 4 March", "due 5 March", "due 6 March"));
        expected.put(Map.of("overdue", true), List.of("due 1 March", "due 2 March",
            "due 3 March"));

        for (Map.Entry<Map<String, Object>, List<String>> filter : expected.entrySet()) {
            for (int size : List.of(1, 2)) {
                assertThat(walk(filter.getKey(), size))
                    .as("%s over pages of %d", filter.getKey(), size)
                    .containsExactlyElementsOf(filter.getValue());
            }
        }
    }

    // ====================================================================
    // Fixtures
    // ====================================================================

    private static Map<String, Object> fields(String title, String dueDate) {
        return Map.of("title", title, "status", "planned", "due_date", dueDate);
    }

    private void update(UUID item, String dueDate) {
        Map<String, Object> fields = new HashMap<>();
        fields.put("due_date", dueDate);
        fields.put("conflict_token", ItemLifecycle.tokenOf(items, scope, item));
        items.update(scope, item, fields, Acting.updating(ItemLifecycle.CALLER));
    }

    private List<String> titles(Map<String, Object> filter) {
        PageRequest request = new QuerySpec(filter, QuerySpec.MAX_PAGE_SIZE)
            .pageFor(scope, Selector.ITEM);
        return items.query(scope, request).objects().stream()
            .map(object -> String.valueOf(object.get("title")))
            .toList();
    }

    /** Every page of a listing followed to its end, the titles in the order read. */
    private List<String> walk(Map<String, Object> filter, int pageSize) {
        List<String> read = new ArrayList<>();
        Optional<String> after = Optional.empty();
        do {
            PageRequest request = new QuerySpec(filter, pageSize, after.orElse(null), null, null,
                List.of()).pageFor(scope, Selector.ITEM);
            Page<Map<String, Object>> page = items.query(scope, request);
            assertThat(page.objects()).hasSizeLessThanOrEqualTo(pageSize);
            page.objects().forEach(object -> read.add(String.valueOf(object.get("title"))));
            after = page.nextCursor();
        } while (after.isPresent());
        return read;
    }

    private static WorklistException refusalFrom(Runnable call) {
        Throwable thrown = catchThrowable(call::run);
        assertThat(thrown).isInstanceOf(WorklistException.class);
        return (WorklistException) thrown;
    }
}
