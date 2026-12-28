/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * The due dates a listing of items admits, from its filters
 * {@link QueryFilter#ITEM_DUE_FROM}, {@link QueryFilter#ITEM_DUE_UNTIL} and
 * {@link QueryFilter#ITEM_OVERDUE}, as a lower bound the due date reaches and
 * an upper bound it stays below.
 *
 * <p>Both inclusive days of the filters become bounds of one kind here, so
 * that the store compares in one way: {@code due_from} is the lowest day
 * admitted, and {@code due_until} admits its own day because its bound is the
 * day after it. {@code overdue} admits the days before today, so an item due
 * today is not yet overdue; that it also leaves out a closed item is the
 * phase's, not the date's, and stands beside this in the listing. An item
 * without a due date has no day to compare and stands in no window.
 */
final class DueWindow {

    private DueWindow() {
    }

    /** The day of the service in UTC, whatever zone its clock carries. */
    static LocalDate today(Clock clock) {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    /**
     * The first day a due date may not reach: the day after {@code due_until}
     * where it is given, today where {@code overdue} is asked, the earlier of
     * the two where both are; empty where neither is.
     */
    static Optional<LocalDate> before(Optional<LocalDate> dueUntil, boolean overdue,
                                      LocalDate today) {
        return before(dueUntil, overdue ? Optional.of(today) : Optional.empty());
    }

    /**
     * The first day a due date may not reach, as {@link #before(Optional, boolean,
     * LocalDate)}, with the day {@code overdue} compares against where it is
     * asked and empty where it is not: on a listing that pages, the day its
     * first page fixed ({@link PageRequest#overdueOn}).
     */
    static Optional<LocalDate> before(Optional<LocalDate> dueUntil,
                                      Optional<LocalDate> overdueOn) {
        Optional<LocalDate> afterUntil = dueUntil.map(day -> day.plusDays(1));
        if (overdueOn.isEmpty()) {
            return afterUntil;
        }
        LocalDate today = overdueOn.get();
        return Optional.of(afterUntil.filter(day -> day.isBefore(today)).orElse(today));
    }
}
