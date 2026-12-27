/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The three filters of the item view by the due date, read without a database:
 * {@code due_from} and {@code due_until} take a calendar day written
 * {@code YYYY-MM-DD}, {@code overdue} takes {@code true} alone, all three
 * combine with each other and with the filters the view had, and a value of
 * another form is refused naming the filter.
 *
 * <p>Every expected name, day and refused value is a literal written here from
 * the order; {@link QueryFilter} is asked, never used as the expectation. Which items a filter answers is the store's,
 * and stands in {@code ItemDueDateIT}.
 */
class DueDateFilterTest {

    private static final UUID SCOPE = UUID.fromString("5d0c1b2a-3e4f-4a5b-8c6d-7e8f9a0b1c2d");

    @Test
    void the_item_view_declares_the_three_filters_and_no_other_view_does() {
        assertThat(QueryFilter.of(Selector.ITEM).stream().map(QueryFilter::filterName))
            .contains("due_from", "due_until", "overdue");
        for (String view : Selector.VIEWS.stream().filter(v -> !Selector.ITEM.equals(v)).toList()) {
            assertThat(QueryFilter.of(view).stream().map(QueryFilter::filterName))
                .as("the %s view", view)
                .doesNotContain("due_from", "due_until", "overdue");
        }
    }

    @Test
    void the_three_combine_with_each_other_and_with_the_filters_the_view_had() {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("due_from", "2026-12-01");
        filter.put("due_until", "2026-12-31");
        filter.put("overdue", true);
        filter.put("phase", "open");
        filter.put("tag", "urgent");

        PageRequest request = page(filter);

        assertThat(request.value(QueryFilter.ITEM_DUE_FROM)).contains(LocalDate.of(2026, 12, 1));
        assertThat(request.value(QueryFilter.ITEM_DUE_UNTIL)).contains(LocalDate.of(2026, 12, 31));
        assertThat(request.value(QueryFilter.ITEM_OVERDUE)).contains(Boolean.TRUE);
        assertThat(request.value(QueryFilter.ITEM_PHASE)).contains("open");
        assertThat(request.value(QueryFilter.ITEM_TAG)).contains("urgent");
    }

    @Test
    void overdue_takes_true_as_a_flag_and_as_the_word_a_query_string_carries() {
        assertThat(page(Map.of("overdue", true)).value(QueryFilter.ITEM_OVERDUE))
            .contains(Boolean.TRUE);
        assertThat(page(Map.of("overdue", "true")).value(QueryFilter.ITEM_OVERDUE))
            .contains(Boolean.TRUE);
    }

    @Test
    void a_day_outside_the_form_is_refused_naming_the_filter() {
        for (String name : List.of("due_from", "due_until")) {
            for (Object outside : List.of("2026-02-30", "2026-2-3", "20261227", "27.12.2026",
                    "2026-12-27T00:00", "", " ", "yesterday", 20261227, true)) {
                WorklistException refusal = refusalFrom(Map.of(name, outside));
                assertThat(refusal.reason())
                    .as("%s=%s", name, outside)
                    .isEqualTo(WorklistException.Reason.ARGUMENT_INVALID);
                assertThat(refusal.offenders()).containsExactly("filter." + name);
            }
        }
    }

    @Test
    void overdue_refuses_false_and_every_other_value_naming_the_filter() {
        for (Object outside : List.of(false, "false", "yes", "1", 1, "TRUE", "")) {
            WorklistException refusal = refusalFrom(Map.of("overdue", outside));
            assertThat(refusal.reason())
                .as("overdue=%s", outside)
                .isEqualTo(WorklistException.Reason.ARGUMENT_INVALID);
            assertThat(refusal.offenders()).containsExactly("filter.overdue");
        }
    }

    /**
     * A cursor is bound to its filter: the next page of a walk by one bound of
     * the due date is refused under another bound, so a walk cannot carry its
     * position into a different set and skip or repeat an item there.
     */
    @Test
    void a_cursor_of_one_due_bound_is_foreign_to_another() {
        PageRequest december = page(Map.of("due_until", "2026-12-31"));
        String cursor = PageCursor.encode(december, PageCursor.Position.of(SortKey.ID, 3,
            Instant.parse("2026-12-27T10:00:00Z"), 0));

        assertThatCode(() -> new QuerySpec(Map.of("due_until", "2026-12-31"), 2, cursor, null, null,
                List.of()).pageFor(SCOPE, Selector.ITEM))
            .as("the same filter continues")
            .doesNotThrowAnyException();
        Throwable other = catchThrowable(() -> new QuerySpec(Map.of("due_until", "2026-12-30"), 2,
            cursor, null, null, List.of()).pageFor(SCOPE, Selector.ITEM));
        assertThat(other).isInstanceOfSatisfying(WorklistException.class, refused ->
            assertThat(refused.reason()).isEqualTo(WorklistException.Reason.CURSOR_FOREIGN));
    }

    private static PageRequest page(Map<String, Object> filter) {
        return new QuerySpec(filter, QuerySpec.DEFAULT_PAGE_SIZE).pageFor(SCOPE, Selector.ITEM);
    }

    private static WorklistException refusalFrom(Map<String, Object> filter) {
        Throwable thrown = catchThrowable(() -> page(filter));
        assertThat(thrown).isInstanceOf(WorklistException.class);
        return (WorklistException) thrown;
    }
}
