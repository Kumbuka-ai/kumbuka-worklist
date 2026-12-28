/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * A {@link QuerySpec} checked against one view of one scope: the filters the
 * view declares with their values in form, the size of one page, the sort, and
 * the position of the last object the previous page carried.
 *
 * <p>What it does not yet know is whether a well-formed filter value names
 * something the scope declared — a status name, a milestone number, a
 * workstream token. That needs the scope's vocabulary and is the view's
 * service's to answer.
 *
 * <p>Nor does it know whether a control field a listing of items filters or
 * sorts by is one an item type of the scope declares, or whether the value
 * given can be read in its type: those are the declarations of the scope's
 * item types (REA-0019 D9), and the item view's service answers them.
 *
 * @param scopeId   the scope the page is of; a cursor is bound to it
 * @param fields    the control fields a listing of items is filtered by, in the
 *                  order the surface hands them over, each by its name and with the
 *                  value as the caller sent it, or, once the item view's service
 *                  has read it against the declarations, in its canonical form;
 *                  empty on every other view
 * @param sortField the control field a listing of items is sorted by, by its
 *                  name; absent where it sorts by {@link #sort} alone, and then
 *                  {@link #sort} is {@link SortKey#ID}, which ends the sort
 * @param after     where the previous page ended; absent on the first page
 * @param carried   the fingerprint of the filter the cursor of {@link #after}
 *                  carries, where the request filters by control fields and so
 *                  binds it only once the declarations have read their values
 *                  ({@link PageCursor#bound}); absent otherwise
 * @param overdueOn the day {@link QueryFilter#ITEM_OVERDUE} compares against:
 *                  the day the first page of the listing read from the clock,
 *                  and on every later page the day its cursor carries; absent
 *                  on a request without {@code overdue}, and on its first page
 *                  until the item view's service has read the clock
 */
public record PageRequest(UUID scopeId, String view, Map<QueryFilter, Object> filters,
                          Map<String, Object> fields, int pageSize, SortKey sort,
                          @Nullable String sortField, SortKey.Direction direction,
                          PageCursor.@Nullable Position after, @Nullable String carried,
                          @Nullable LocalDate overdueOn) {

    public PageRequest {
        filters = Map.copyOf(filters);
        // In the order the surface hands them over, which the listing question asks them in.
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        if (overdueOn != null && !filters.containsKey(QueryFilter.ITEM_OVERDUE)) {
            throw new IllegalArgumentException("a day of overdue on a request without overdue");
        }
    }

    /** A request whose cursor, if any, is bound whole. */
    public PageRequest(UUID scopeId, String view, Map<QueryFilter, Object> filters,
                       Map<String, Object> fields, int pageSize, SortKey sort,
                       @Nullable String sortField, SortKey.Direction direction,
                       PageCursor.@Nullable Position after) {
        this(scopeId, view, filters, fields, pageSize, sort, sortField, direction, after, null,
            null);
    }

    /** A request without a control field in its filter or its sort. */
    public PageRequest(UUID scopeId, String view, Map<QueryFilter, Object> filters,
                       int pageSize, SortKey sort, SortKey.Direction direction,
                       PageCursor.@Nullable Position after) {
        this(scopeId, view, filters, Map.of(), pageSize, sort, null, direction, after);
    }

    /** The same request, continuing after the position given. */
    PageRequest after(PageCursor.Position position) {
        return after(position, null);
    }

    /**
     * The same request, continuing after the position given, with the
     * fingerprint of the filter its cursor carries still to be bound.
     */
    PageRequest after(PageCursor.Position position, @Nullable String carriedFilter) {
        return new PageRequest(scopeId, view, filters, fields, pageSize, sort, sortField,
            direction, position, carriedFilter, overdueOn);
    }

    /**
     * The same request with its control fields as the declarations read
     * them, and nothing left to bind.
     */
    PageRequest withFields(Map<String, Object> read) {
        return new PageRequest(scopeId, view, filters, read, pageSize, sort, sortField,
            direction, after, null, overdueOn);
    }

    /** The same request, its {@code overdue} comparing against the day given. */
    PageRequest withOverdueOn(@Nullable LocalDate day) {
        return new PageRequest(scopeId, view, filters, fields, pageSize, sort, sortField,
            direction, after, carried, day);
    }

    /** The value of one filter, when the caller named it. */
    public Optional<Object> value(QueryFilter filter) {
        return Optional.ofNullable(filters.get(filter));
    }

    /**
     * The page from at most {@code pageSize + 1} rows the store returned in
     * this request's order. The extra row is not answered; it says only that
     * more follows, without a second query. The cursor of the next page is
     * absent exactly when nothing follows: a hidden ceiling -- an answer that
     * reads complete and is not -- cannot be expressed.
     *
     * @param positionOf where an object stands in this request's sort
     */
    <T> Page<Map<String, Object>> page(List<T> fetched,
                                       Function<T, PageCursor.Position> positionOf,
                                       Function<T, Map<String, Object>> project) {
        boolean more = fetched.size() > pageSize;
        List<T> rows = more ? fetched.subList(0, pageSize) : fetched;
        Optional<String> next = more
            ? Optional.of(PageCursor.encode(this, positionOf.apply(rows.getLast())))
            : Optional.empty();
        return new Page<>(rows.stream().map(project).toList(), next);
    }
}
