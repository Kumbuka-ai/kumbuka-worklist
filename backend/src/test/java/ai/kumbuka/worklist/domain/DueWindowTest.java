/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The bounds a listing of items puts on the due date, without a database.
 *
 * <p>The store keeps an item whose due date reaches the lower bound and stays
 * below the upper one. Every expectation is a day written here from the order
 * that brought the filters: {@code due_until} includes its own day, an item
 * due today is not yet overdue, and today is the day in UTC.
 *
 * <p>RED STATE, observed 2026-12-27 by taking each mechanism out and running
 * this class: without the day added to {@code due_until} the bound was its own
 * day, and {@link #due_until_admits_its_own_day} failed reading
 * {@code Optional[2026-03-10]} where 2026-03-11 was expected; with the bound of
 * {@code overdue} moved to the day after today, an item due today counted as
 * overdue, and {@link #overdue_admits_the_days_before_today_and_not_today}
 * failed reading {@code Optional[2026-03-11]} where 2026-03-10 was expected.
 * Each time {@link #due_until_and_overdue_together_keep_the_earlier_bound}
 * failed with it, and nothing else.
 */
class DueWindowTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 3, 10);

    @Test
    void due_until_admits_its_own_day() {
        assertThat(DueWindow.before(Optional.of(LocalDate.of(2026, 3, 10)), false, TODAY))
            .as("a due date of 2026-03-10 stays below the bound, one of 2026-03-11 does not")
            .contains(LocalDate.of(2026, 3, 11));
    }

    @Test
    void overdue_admits_the_days_before_today_and_not_today() {
        assertThat(DueWindow.before(Optional.empty(), true, TODAY))
            .as("due 2026-03-09 is overdue on 2026-03-10, due 2026-03-10 is not yet")
            .contains(LocalDate.of(2026, 3, 10));
    }

    @Test
    void due_until_and_overdue_together_keep_the_earlier_bound() {
        assertThat(DueWindow.before(Optional.of(LocalDate.of(2026, 3, 1)), true, TODAY))
            .as("a day long past: its own bound, 2026-03-02")
            .contains(LocalDate.of(2026, 3, 2));
        assertThat(DueWindow.before(Optional.of(LocalDate.of(2026, 3, 9)), true, TODAY))
            .as("yesterday: the day after it is today")
            .contains(LocalDate.of(2026, 3, 10));
        assertThat(DueWindow.before(Optional.of(LocalDate.of(2026, 3, 20)), true, TODAY))
            .as("a day to come: today, since nothing due later is overdue")
            .contains(LocalDate.of(2026, 3, 10));
    }

    @Test
    void neither_filter_puts_no_upper_bound() {
        assertThat(DueWindow.before(Optional.empty(), false, TODAY)).isEmpty();
    }

    /**
     * Today is the day in UTC by the service's clock, whatever zone the clock
     * carries: at 23:30 UTC on 2026-03-10 it is the 11th in Kiritimati
     * (UTC+14) and still the 10th here; at 00:30 UTC on the 11th it is the
     * 10th in Honolulu (UTC-10) and the 11th here.
     */
    @Test
    void today_is_the_day_in_utc_of_the_service_clock() {
        assertThat(DueWindow.today(Clock.fixed(Instant.parse("2026-03-10T23:30:00Z"),
                ZoneId.of("Pacific/Kiritimati"))))
            .isEqualTo(LocalDate.of(2026, 3, 10));
        assertThat(DueWindow.today(Clock.fixed(Instant.parse("2026-03-11T00:30:00Z"),
                ZoneId.of("Pacific/Honolulu"))))
            .isEqualTo(LocalDate.of(2026, 3, 11));
    }
}
