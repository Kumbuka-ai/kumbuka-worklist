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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The due date of an item in the service, against the database under the
 * runtime role: written in the phases draft, open and in progress, frozen once
 * the item is closed, removed by the empty string, and found by the three
 * filters of a listing, the bounding days included, over several pages, and
 * {@code overdue} on the day its first page began when the walk crosses
 * midnight UTC.
 *
 * <p>The clock is the test's ({@link SettableClock}): today is 2031-03-10 in
 * UTC, at 23:30, when it is already the 11th from UTC+1 eastwards. Every expectation
 * is written here -- a title, a day, a phase, a reason or an argument path --
 * except in the two cases that compare an item with itself as read before a
 * write, to show the write changed nothing.
 *
 * <p>The red state of the bounds is observed at unit speed in
 * {@code DueWindowTest}, that of the field class in {@code FieldClassTest}.
 * That these cases turn red without the comparison in the store
 * ({@code ItemRepository}) or without the refusal of a write to a closed item
 * is a claim: it needs a database, and was not run where the change was made.
 */
@QuarkusTest
@TestProfile(SettableClock.Profile.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class DueDateIT {

    private static final Instant NOW = Instant.parse("2031-03-10T23:30:00Z");

    @Inject ItemService items;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject SettableClock clock;

    private UUID scope;

    @BeforeEach
    void aScopeOfItsOwn() {
        clock.set(NOW);
        scope = UUID.randomUUID();
        selectors.open(scope, Selector.ITEM);
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(scope, "planned", 1, true, false, false, false);
        vocabulary.declareStatus(scope, "doing", 2, true, true, false, false);
        vocabulary.declareStatus(scope, "done", 3, false, false, true, true);
    }

    // ====================================================================
    // Written in draft, open and in progress; frozen once closed.
    // ====================================================================

    @Test
    void the_due_date_changes_in_draft_open_and_in_progress_and_is_answered_as_written() {
        UUID item = ItemLifecycle.draft(items, scope,
            Map.of("title", "dated", "due_date", "2031-04-01"));
        assertThat(items.read(scope, item).get("due_date"))
            .as("created with a day: answered as that day")
            .isEqualTo("2031-04-01");

        assertThat(update(item, "2031-04-02").get("due_date")).as("draft").isEqualTo("2031-04-02");
        ItemLifecycle.submit(items, scope, item);
        assertThat(update(item, "2031-04-03").get("due_date")).as("open").isEqualTo("2031-04-03");
        ItemLifecycle.typed(items, scope, item);
        ItemLifecycle.start(items, scope, item, null);
        assertThat(items.read(scope, item).get("phase")).isEqualTo("in_progress");
        assertThat(update(item, "2031-04-04").get("due_date")).as("in progress")
            .isEqualTo("2031-04-04");
        assertThat(items.read(scope, item).get("due_date")).as("and reads back so")
            .isEqualTo("2031-04-04");
    }

    @Test
    void the_due_date_of_a_closed_item_is_refused_and_stays() {
        UUID item = ItemLifecycle.open(items, scope,
            Map.of("title", "closes with a day", "due_date", "2031-04-01"));
        ItemLifecycle.close(items, scope, item, "done");
        Map<String, Object> before = items.read(scope, item);

        for (String change : List.of("2031-05-01", "")) {
            WorklistException refusal = refusalFrom(() -> update(item, change));
            assertThat(refusal.reason()).as("closed, written '%s'", change)
                .isEqualTo(WorklistException.Reason.TRANSITION_REFUSED);
        }
        assertThat(items.read(scope, item)).as("nothing is written").isEqualTo(before);
        assertThat(before.get("due_date")).isEqualTo("2031-04-01");
    }

    /** The empty string removes the day, as it removes a priority; the answer then names none. */
    @Test
    void the_empty_string_removes_the_due_date() {
        UUID item = ItemLifecycle.open(items, scope,
            Map.of("title", "loses its day", "due_date", "2031-04-01"));

        Map<String, Object> answer = update(item, "");

        assertThat(answer.get("due_date")).isNull();
        assertThat(items.read(scope, item).get("due_date")).isNull();
    }

    /** The same day again is no change, and a write that changes nothing moves no token. */
    @Test
    void the_same_day_written_again_writes_nothing() {
        UUID item = ItemLifecycle.open(items, scope,
            Map.of("title", "kept", "due_date", "2031-04-01"));
        String token = ItemLifecycle.tokenOf(items, scope, item);

        update(item, "2031-04-01");

        assertThat(ItemLifecycle.tokenOf(items, scope, item)).isEqualTo(token);
    }

    @Test
    void a_due_date_of_another_form_is_refused_on_create_and_on_update() {
        WorklistException onCreate = refusalFrom(() -> ItemLifecycle.draft(items, scope,
            Map.of("title", "wrongly dated", "due_date", "2031-02-29")));
        assertThat(onCreate.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(onCreate.offenders()).containsExactly("fields.due_date");

        UUID item = ItemLifecycle.open(items, scope,
            Map.of("title", "dated", "due_date", "2031-04-01"));
        WorklistException onUpdate = refusalFrom(() -> update(item, "01.04.2031"));
        assertThat(onUpdate.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(onUpdate.offenders()).containsExactly("fields.due_date");
        assertThat(items.read(scope, item).get("due_date")).isEqualTo("2031-04-01");
    }

    // ====================================================================
    // The filters: exactly the matching items, the bounding days included.
    // ====================================================================

    @Test
    void due_until_answers_the_items_due_on_or_before_its_day() {
        stage();
        assertThat(titles(Map.of("due_until", "2031-03-10"), 200))
            .containsExactlyInAnyOrder("yesterday", "today", "closed yesterday",
                "draft long past", "in progress past");
    }

    @Test
    void due_from_answers_the_items_due_on_or_after_its_day() {
        stage();
        assertThat(titles(Map.of("due_from", "2031-03-10"), 200))
            .containsExactlyInAnyOrder("today", "tomorrow");
    }

    @Test
    void due_from_and_due_until_together_answer_the_range_both_days_included() {
        stage();
        assertThat(titles(Map.of("due_from", "2031-03-09", "due_until", "2031-03-10"), 200))
            .containsExactlyInAnyOrder("yesterday", "today", "closed yesterday");
        assertThat(titles(Map.of("due_from", "2031-03-10", "due_until", "2031-03-10"), 200))
            .as("a range of one day")
            .containsExactly("today");
    }

    /**
     * Overdue: due before today in UTC and in a phase other than closed. The
     * item due today is not yet overdue, the closed one is never, the one
     * without a date has nothing to be late with; a draft and an item in
     * progress are overdue as an open one is.
     */
    @Test
    void overdue_answers_the_items_due_before_today_that_are_not_closed() {
        stage();
        assertThat(titles(Map.of("overdue", true), 200))
            .containsExactlyInAnyOrder("yesterday", "draft long past", "in progress past");
    }

    @Test
    void overdue_turns_with_the_day_in_utc() {
        stage();
        clock.set(Instant.parse("2031-03-11T00:00:00Z"));
        assertThat(titles(Map.of("overdue", true), 200))
            .as("at midnight UTC the item due on the 10th is overdue")
            .containsExactlyInAnyOrder("yesterday", "today", "draft long past",
                "in progress past");
    }

    @Test
    void the_due_filters_combine_with_each_other_and_with_the_other_filters() {
        stage();
        assertThat(titles(Map.of("overdue", true, "due_from", "2031-03-09"), 200))
            .containsExactly("yesterday");
        assertThat(titles(Map.of("overdue", true, "due_until", "2031-03-08"), 200))
            .containsExactlyInAnyOrder("draft long past", "in progress past");
        assertThat(titles(Map.of("overdue", true, "phase", "open"), 200))
            .containsExactly("yesterday");
        assertThat(titles(Map.of("overdue", true, "phase", "closed"), 200))
            .as("closed and overdue exclude each other")
            .isEmpty();
        assertThat(titles(Map.of("due_until", "2031-03-10", "status", "done"), 200))
            .containsExactly("closed yesterday");
    }

    @Test
    void an_item_without_a_due_date_is_under_none_of_the_three_filters() {
        stage();
        for (Map<String, Object> filter : List.<Map<String, Object>>of(
                Map.of("due_from", "0001-01-01"), Map.of("due_until", "9999-12-31"),
                Map.of("overdue", true))) {
            assertThat(titles(filter, 200)).as("%s", filter).doesNotContain("undated");
        }
    }

    /** Page by page, one item at a time: each matching item once, none missing. */
    @Test
    void a_walk_over_pages_answers_every_matching_item_once() {
        stage();
        assertThat(titles(Map.of("due_until", "9999-12-31"), 1))
            .containsExactlyInAnyOrder("draft long past", "in progress past", "yesterday",
                "closed yesterday", "today", "tomorrow")
            .doesNotHaveDuplicates();
        assertThat(titles(Map.of("overdue", true), 1))
            .containsExactlyInAnyOrder("yesterday", "draft long past", "in progress past")
            .doesNotHaveDuplicates();
        assertThat(titles(Map.of("due_from", "2031-03-09", "due_until", "2031-03-11"), 2))
            .containsExactlyInAnyOrder("yesterday", "closed yesterday", "today", "tomorrow")
            .doesNotHaveDuplicates();
    }

    /**
     * A walk over midnight UTC compares all its pages against the day its
     * first page began on: the clock moves from 23:30 on the 10th to 00:30 on
     * the 11th between the two pages, and the items due on the 10th, overdue
     * from the 11th, appear on neither page, the one standing after the
     * position of the cursor included. Two pages of two, each overdue item
     * once.
     *
     * <p>RED STATE, observed 2026-12-28 in the checks of the pull request,
     * with the binding taken out ({@code ItemService.overdueFixed} reading the
     * clock on every page): this case failed on its second page, "Expecting
     * actual: ["due day one, after", "overdue third"] to contain exactly (and
     * in same order): ["overdue third"] but some elements were not expected:
     * ["due day one, after"]", with the two cases of the same walk in
     * {@code DueDateSurfaceIT}, and nothing else (994 run, 3 failures).
     */
    @Test
    void an_overdue_walk_over_midnight_utc_answers_what_was_overdue_when_it_began() {
        // Created in this order, so that by number the items due on the 10th
        // stand before and after the position the first page ends on.
        ItemLifecycle.open(items, scope, Map.of("title", "overdue first", "due_date", "2031-03-09"));
        ItemLifecycle.open(items, scope, Map.of("title", "due day one, before", "due_date", "2031-03-10"));
        ItemLifecycle.open(items, scope, Map.of("title", "overdue second", "due_date", "2031-03-01"));
        ItemLifecycle.open(items, scope, Map.of("title", "due day one, after", "due_date", "2031-03-10"));
        ItemLifecycle.open(items, scope, Map.of("title", "overdue third", "due_date", "2031-03-08"));
        Map<String, Object> overdue = Map.of("overdue", true);

        Page<Map<String, Object>> first = page(overdue, 2, null);
        clock.set(Instant.parse("2031-03-11T00:30:00Z"));
        Page<Map<String, Object>> second = page(overdue, 2, first.nextCursor().orElseThrow());

        assertThat(titlesOf(first)).containsExactly("overdue first", "overdue second");
        assertThat(titlesOf(second))
            .as("after midnight: the day of the first page, so not the item due on the 10th")
            .containsExactly("overdue third");
        assertThat(second.nextCursor()).as("two pages, and no third").isEmpty();
    }

    // ====================================================================
    // Fixtures
    // ====================================================================

    /** Seven items: one per case a filter has to admit or leave out. */
    private void stage() {
        ItemLifecycle.draft(items, scope,
            Map.of("title", "draft long past", "due_date", "2031-03-01"));
        ItemLifecycle.inProgress(items, scope,
            Map.of("title", "in progress past", "due_date", "2031-03-08"), null);
        ItemLifecycle.open(items, scope, Map.of("title", "yesterday", "due_date", "2031-03-09"));
        ItemLifecycle.closed(items, scope,
            Map.of("title", "closed yesterday", "due_date", "2031-03-09"), "done");
        ItemLifecycle.open(items, scope, Map.of("title", "today", "due_date", "2031-03-10"));
        ItemLifecycle.open(items, scope, Map.of("title", "tomorrow", "due_date", "2031-03-11"));
        ItemLifecycle.open(items, scope, Map.of("title", "undated"));
    }

    private Map<String, Object> update(UUID item, String dueDate) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("due_date", dueDate);
        fields.put("conflict_token", ItemLifecycle.tokenOf(items, scope, item));
        return items.update(scope, item, fields, Acting.updating(ItemLifecycle.CALLER)).answer();
    }

    /** One page of a listing of the scope's items, after the cursor given. */
    private Page<Map<String, Object>> page(Map<String, Object> filter, int pageSize,
                                           String after) {
        PageRequest request = new QuerySpec(filter, pageSize, after, null, null, List.of())
            .pageFor(scope, Selector.ITEM);
        return items.query(scope, request);
    }

    private static List<String> titlesOf(Page<Map<String, Object>> page) {
        return page.objects().stream().map(object -> String.valueOf(object.get("title"))).toList();
    }

    /** The titles of every page of a listing, in the order the pages answered them. */
    private List<String> titles(Map<String, Object> filter, int pageSize) {
        List<String> titles = new ArrayList<>();
        String after = null;
        do {
            PageRequest request = new QuerySpec(filter, pageSize, after, null, null, List.of())
                .pageFor(scope, Selector.ITEM);
            Page<Map<String, Object>> page = items.query(scope, request);
            assertThat(page.objects()).hasSizeLessThanOrEqualTo(pageSize);
            page.objects().forEach(object -> titles.add(String.valueOf(object.get("title"))));
            after = page.nextCursor().orElse(null);
        } while (after != null);
        return titles;
    }

    private static WorklistException refusalFrom(Runnable call) {
        Throwable thrown = catchThrowable(call::run);
        assertThat(thrown).isInstanceOf(WorklistException.class);
        return (WorklistException) thrown;
    }
}
