/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The form of the three filters of a listing of items by due date, decided
 * from the declaration alone, without a scope and without a database:
 * {@code due_from} and {@code due_until} take a calendar day
 * {@code YYYY-MM-DD}, {@code overdue} takes {@code true}. A value of another
 * form is {@code ARGUMENT_INVALID} naming the filter, as for every other filter
 * of a listing.
 */
class DueFilterFormTest {

    @Test
    void the_two_day_filters_read_a_calendar_day() {
        Map<QueryFilter, Object> parsed = QueryFilter.parse(Selector.ITEM,
            Map.of("due_from", "2026-03-01", "due_until", "2026-03-31"));

        assertThat(parsed)
            .containsEntry(QueryFilter.ITEM_DUE_FROM, LocalDate.of(2026, 3, 1))
            .containsEntry(QueryFilter.ITEM_DUE_UNTIL, LocalDate.of(2026, 3, 31));
    }

    @Test
    void overdue_reads_true_as_a_boolean_and_as_the_word() {
        assertThat(QueryFilter.parse(Selector.ITEM, Map.of("overdue", true)))
            .containsEntry(QueryFilter.ITEM_OVERDUE, Boolean.TRUE);
        assertThat(QueryFilter.parse(Selector.ITEM, Map.of("overdue", "true")))
            .as("as REST carries it, a query parameter")
            .containsEntry(QueryFilter.ITEM_OVERDUE, Boolean.TRUE);
    }

    @Test
    void the_three_combine_with_each_other_and_with_the_other_filters() {
        Map<QueryFilter, Object> parsed = QueryFilter.parse(Selector.ITEM, Map.of(
            "due_from", "2026-03-01", "due_until", "2026-03-31", "overdue", "true",
            "phase", "open"));

        assertThat(parsed).containsOnlyKeys(QueryFilter.ITEM_DUE_FROM, QueryFilter.ITEM_DUE_UNTIL,
            QueryFilter.ITEM_OVERDUE, QueryFilter.ITEM_PHASE);
    }

    @Test
    void a_day_filter_of_another_form_is_refused_naming_the_filter() {
        for (String filter : List.of("due_from", "due_until")) {
            for (Object wrong : List.of("2026-02-30", "2026-3-01", "20260301", " 2026-03-01",
                    "2026-03-01T00:00:00Z", "0000-01-01", "", "today", 20260301, true)) {
                assertRefused(filter, wrong);
            }
        }
    }

    @Test
    void overdue_with_any_value_but_true_is_refused_naming_the_filter() {
        for (Object wrong : List.of(false, "false", "TRUE", "yes", "1", 1, "")) {
            assertRefused("overdue", wrong);
        }
    }

    /**
     * The three filters belong to the item view: another view refuses them as
     * a filter it does not declare, and the filters it lists in their place
     * name none of the three.
     */
    @Test
    void the_three_filters_narrow_the_item_view_alone() {
        for (String view : List.of(Selector.MILESTONE, Selector.ITERATION, Selector.WORKSTREAM)) {
            for (String filter : List.of("due_from", "due_until", "overdue")) {
                WorklistException refusal = (WorklistException) catchThrowable(() ->
                    QueryFilter.parse(view, Map.of(filter, "true")));
                assertThat(refusal.reason()).as("%s %s", view, filter)
                    .isEqualTo(WorklistException.Reason.PREDICATE_UNKNOWN);
                assertThat(refusal.offenders()).as("%s %s", view, filter)
                    .containsExactly("filter");
                assertThat(refusal.accepts()).as("%s %s", view, filter)
                    .doesNotContain("filter.due_from", "filter.due_until", "filter.overdue");
            }
        }
    }

    private static void assertRefused(String filter, Object wrong) {
        WorklistException refusal = (WorklistException) catchThrowable(() ->
            QueryFilter.parse(Selector.ITEM, Map.of(filter, wrong)));
        assertThat(refusal).as("%s=%s", filter, wrong).isNotNull();
        assertThat(refusal.reason()).as("%s=%s", filter, wrong)
            .isEqualTo(WorklistException.Reason.ARGUMENT_INVALID);
        assertThat(refusal.offenders()).as("%s=%s", filter, wrong)
            .containsExactly("filter." + filter);
    }
}
