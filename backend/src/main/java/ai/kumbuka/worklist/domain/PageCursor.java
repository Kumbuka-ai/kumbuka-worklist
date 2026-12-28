/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The way from one page of a {@code query} to the next.
 *
 * <p>A keyset cursor: it carries the sort values of the last object the page
 * held, and the next page starts strictly after that position in the sort. No
 * offset, so an object inserted between two pages shifts nothing that was
 * already answered, and no lookup of the object, so an object whose filtered
 * field changed in between still marks the place.
 *
 * <h2>What it is bound to</h2>
 *
 * Version {@value #VERSION} encodes the scope, the view, a fingerprint of the
 * filter, the sort and its direction beside the position. A cursor is only
 * true of the query that handed it out: read against another scope it would
 * place a walk at a position of someone else's order; against another filter
 * or sort it would skip or repeat objects without saying so. Each of these is
 * refused as {@code CURSOR_FOREIGN} rather than applied. What is not bound is
 * the page size, which a walk may change at any page.
 *
 * <h2>The day of {@code overdue}</h2>
 *
 * A listing filtered by {@link QueryFilter#ITEM_OVERDUE} compares against a
 * day, and the clock moves while a caller pages. The day is fixed by the first
 * page: its cursor carries it as a ninth field, {@code YYYY-MM-DD}, and every
 * later page of the listing compares against that day and does not read the
 * clock for it ({@link PageRequest#overdueOn}). Otherwise a walk over midnight
 * UTC would compare its pages against two days, and an item that became
 * overdue in between would be answered by a later page although the first did
 * not, or be missed where it stands before the position. The day also enters
 * the fingerprint of the filter, so that a cursor whose day was changed no
 * longer matches its own filter. A cursor of an {@code overdue} listing
 * without the day, or with a field there that is no calendar day, is
 * {@code CURSOR_MALFORMED}; one with a changed day, or with a day on a
 * listing without {@code overdue}, is {@code CURSOR_FOREIGN}. A listing
 * without {@code overdue} writes and reads the eight fields as before.
 *
 * <p>The scope and the filter travel as fingerprints, the first sixteen hex
 * digits of a SHA-256, so the cursor names no identity of the platform. There
 * is no signature and no secret: a caller who forges a cursor for their own
 * query reaches nothing the query would not answer anyway.
 *
 * <p>Opaque to a caller on purpose: what it encodes is this service's to
 * change, and a caller who builds one by hand breaks when it does.
 */
public final class PageCursor {

    private static final String VERSION = "v1";
    private static final String SEPARATOR = "|";
    private static final int FIELDS = 8;
    /** The fields of a cursor of a listing by {@code overdue}: the eight, then its day. */
    private static final int DATED_FIELDS = FIELDS + 1;
    private static final int FINGERPRINT_HEX = 16;

    private PageCursor() {
    }

    /**
     * Where an object stands in a sort: the value of the sort's own field, and
     * the number every sort ends on.
     *
     * @param lead the number itself for {@link SortKey#ID}, the creation
     *             instant for {@link SortKey#CREATED_AT}, the rank for
     *             {@link SortKey#RANK}; for a sort by a control field the
     *             value it was listed with as text after {@link #VALUED}, or
     *             {@link #UNVALUED} among the items without one
     */
    public record Position(Object lead, long number) {

        /** The position of an object with these values, in this sort. */
        public static Position of(SortKey sort, long number, Instant createdAt, int rank) {
            return new Position(switch (sort) {
                case ID -> number;
                case CREATED_AT -> createdAt;
                case RANK -> rank;
            }, number);
        }
    }

    /** How a sort by a control field is named on the wire, and in a cursor. */
    public static final String FIELD_SORT = "fields.";

    /** The lead of a position with a value of the sorted field: this, then the value. */
    public static final String VALUED = "v";

    /** The lead of a position among the items without a value of the sorted field. */
    public static final String UNVALUED = "-";

    /** What a cursor of the history of a field binds its filter to, before the item. */
    private static final String HISTORY = "history";

    /** The cursor that continues after this position, bound to the request. */
    static String encode(PageRequest request, Position at) {
        LocalDate overdueOn = request.overdueOn();
        if (overdueOn == null && request.filters().containsKey(QueryFilter.ITEM_OVERDUE)) {
            throw new IllegalStateException("a cursor of overdue without its day");
        }
        return encode(fingerprint(request.scopeId().toString()), request.view(),
            fingerprint(request.filters(), request.fields(), overdueOn),
            sortName(request.sort(), request.sortField()), request.direction(), at, overdueOn);
    }

    /**
     * The cursor of the history of a field of an item that continues after
     * the act given: a cursor of the item view in the sort by number, bound
     * to the scope, the item and the field, so that a cursor of a listing, of
     * another item or of another field is foreign to it.
     */
    static String encodeHistory(UUID scopeId, long item, String field, long act) {
        return encode(fingerprint(scopeId.toString()), Selector.ITEM,
            fingerprint(HISTORY + SEPARATOR + item + SEPARATOR + field), SortKey.ID.wireName(),
            SortKey.Direction.ASC, new Position(act, act), null);
    }

    private static String encode(String scope, String view, String filter, String sort,
                                 SortKey.Direction direction, Position at,
                                 @Nullable LocalDate overdueOn) {
        String plain = String.join(SEPARATOR, VERSION, scope, view, filter, sort,
            direction.wireName(), String.valueOf(at.lead()), String.valueOf(at.number()));
        if (overdueOn != null) {
            plain = plain + SEPARATOR + overdueOn;
        }
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }

    /** The name a cursor carries its sort under: a key, or a control field. */
    private static String sortName(SortKey sort, @Nullable String sortField) {
        return sortField == null ? sort.wireName() : FIELD_SORT + sortField;
    }

    /**
     * The position a cursor continues after, checked against the query it is
     * passed back to.
     *
     * @throws WorklistException {@code CURSOR_MALFORMED} for a cursor this
     *         service did not hand out, {@code CURSOR_FOREIGN} for one handed
     *         out by a query other than this one
     */
    static Position decode(String cursor, UUID scopeId, String view,
                           Map<QueryFilter, Object> filters, SortKey sort,
                           SortKey.Direction direction) {
        return decode(cursor, new PageRequest(scopeId, view, filters, QuerySpec.MIN_PAGE_SIZE,
            sort, direction, null));
    }

    /**
     * The position a cursor continues after, checked against the request it
     * is passed back to: its scope, its view, its filters -- the control
     * fields among them -- its sort, by a key or by a control field, and its
     * direction. The page size and the position of the request are not read.
     *
     * @throws WorklistException {@code CURSOR_MALFORMED} for a cursor this
     *         service did not hand out, {@code CURSOR_FOREIGN} for one handed
     *         out by a query other than this one
     */
    static Position decode(String cursor, PageRequest request) {
        Formed formed = bindAllButFilter(cursor, request);
        refuseForeign(formed.parts().get(3),
            fingerprint(request.filters(), request.fields(), formed.overdueOn()));
        return formed.at();
    }

    /**
     * The request continuing after the position a cursor carries, checked as
     * {@link #decode} checks it -- except that a request filtering by control
     * fields leaves the filter to {@link #bound}: the same value in another
     * spelling is the same filter only by the type each declaration reads it
     * in, which the declarations of the scope give and this does not know.
     * A request filtering by {@code overdue} continues on the day the cursor
     * carries.
     *
     * @throws WorklistException {@code CURSOR_MALFORMED} or {@code CURSOR_FOREIGN}
     *         as {@link #decode}
     */
    static PageRequest continued(String cursor, PageRequest request) {
        Formed formed = bindAllButFilter(cursor, request);
        PageRequest dated = request.withOverdueOn(formed.overdueOn());
        if (request.fields().isEmpty()) {
            refuseForeign(formed.parts().get(3),
                fingerprint(dated.filters(), dated.fields(), dated.overdueOn()));
            return dated.after(formed.at());
        }
        return dated.after(formed.at(), formed.parts().get(3));
    }

    /**
     * The request with its control fields in the canonical form the
     * declarations read them in, its cursor bound to that filter.
     *
     * @param read each control field by its name, its value in the canonical
     *             form of every declaration that reads it
     * @throws WorklistException {@code CURSOR_FOREIGN} for a cursor of another filter
     */
    static PageRequest bound(PageRequest request, Map<String, Object> read) {
        String carried = request.carried();
        if (carried != null) {
            refuseForeign(carried, fingerprint(request.filters(), read, request.overdueOn()));
        }
        return request.withFields(read);
    }

    private static Formed bindAllButFilter(String cursor, PageRequest request) {
        Formed formed = formed(cursor);
        List<String> parts = formed.parts();
        refuseForeign(parts.get(1), fingerprint(request.scopeId().toString()));
        refuseForeign(parts.get(2), request.view());
        refuseForeign(parts.get(4), sortName(request.sort(), request.sortField()));
        refuseForeign(parts.get(5), request.direction().wireName());
        boolean overdue = request.filters().containsKey(QueryFilter.ITEM_OVERDUE);
        if (overdue && formed.overdueOn() == null) {
            throw malformed();
        }
        if (!overdue && formed.overdueOn() != null) {
            throw foreign();
        }
        return formed;
    }

    /**
     * The act a cursor of the history of a field continues after, checked
     * against the history it is passed back to.
     *
     * @throws WorklistException {@code CURSOR_MALFORMED} for a cursor this
     *         service did not hand out, {@code CURSOR_FOREIGN} for one handed
     *         out by a listing or by the history of another item or field
     */
    static long decodeHistory(String cursor, UUID scopeId, long item, String field) {
        Formed formed = formed(cursor);
        List<String> parts = formed.parts();
        refuseForeign(parts.get(1), fingerprint(scopeId.toString()));
        refuseForeign(parts.get(2), Selector.ITEM);
        refuseForeign(parts.get(3), fingerprint(HISTORY + SEPARATOR + item + SEPARATOR + field));
        refuseForeign(parts.get(4), SortKey.ID.wireName());
        refuseForeign(parts.get(5), SortKey.Direction.ASC.wireName());
        if (formed.overdueOn() != null) {
            throw foreign();
        }
        return formed.at().number();
    }

    /**
     * Refuses a cursor this service cannot have handed out, by its form alone:
     * what can be decided without the scope it is passed back to (C1.3).
     *
     * @throws WorklistException {@code CURSOR_MALFORMED} for a cursor of no
     *         form this service writes
     */
    static void requireFormed(String cursor) {
        formed(cursor);
    }

    /**
     * The fields of a cursor in the form this service writes: version
     * {@value #VERSION}, {@value #FIELDS} fields, a sort it declares and a
     * position that sort can lead with, and on a listing by {@code overdue} a
     * ninth, its day, a calendar day. The position is read against the sort
     * the cursor carries itself, so the check needs neither the scope nor the
     * query; {@link #decode} then binds the sort to the query's.
     *
     * @throws WorklistException {@code CURSOR_MALFORMED} for any other text
     */
    private static Formed formed(String cursor) {
        String[] parts = plain(cursor).split("\\|", -1);
        if (parts.length != FIELDS && parts.length != DATED_FIELDS
                || !VERSION.equals(parts[0])) {
            throw malformed();
        }
        LocalDate overdueOn = parts.length == DATED_FIELDS
            ? ItemFields.calendarDay(parts[FIELDS]).orElseThrow(PageCursor::malformed)
            : null;
        if (parts[4].startsWith(FIELD_SORT)) {
            return new Formed(List.of(parts), fieldPosition(parts[6], parts[7])
                .orElseThrow(PageCursor::malformed), overdueOn);
        }
        SortKey carried = SortKey.named(parts[4]).orElseThrow(PageCursor::malformed);
        return new Formed(List.of(parts), position(carried, parts[6], parts[7])
            .orElseThrow(PageCursor::malformed), overdueOn);
    }

    /**
     * A cursor's fields, the position they name under the sort they name, and
     * the day of {@code overdue} where it carries one.
     */
    private record Formed(List<String> parts, Position at, @Nullable LocalDate overdueOn) {
    }

    /**
     * The position a sort leads with: the number for {@code id}, an instant
     * for {@code created_at}, a rank for {@code rank}, then the number, a whole
     * number from 1; under {@code id} the two are the same.
     */
    private static Optional<Position> position(SortKey sort, String lead, String number) {
        try {
            long n = Long.parseLong(number);
            Object value = switch (sort) {
                case ID -> Long.parseLong(lead);
                case CREATED_AT -> Instant.parse(lead);
                case RANK -> Integer.parseInt(lead);
            };
            if (n < 1 || sort == SortKey.ID && !value.equals(n)) {
                return Optional.empty();
            }
            return Optional.of(new Position(value, n));
        } catch (NumberFormatException | DateTimeParseException unreadable) {
            return Optional.empty();
        }
    }

    /**
     * The position in a sort by a control field: {@link #UNVALUED}, or the
     * value as text after {@link #VALUED}, which the listing reads in the type
     * of its field; then the number, a whole number from 1.
     */
    private static Optional<Position> fieldPosition(String lead, String number) {
        try {
            long n = Long.parseLong(number);
            if (n < 1 || !(UNVALUED.equals(lead) || lead.startsWith(VALUED))) {
                return Optional.empty();
            }
            return Optional.of(new Position(lead, n));
        } catch (NumberFormatException unreadable) {
            return Optional.empty();
        }
    }

    private static void refuseForeign(String carried, String asked) {
        if (!carried.equals(asked)) {
            throw foreign();
        }
    }

    private static WorklistException foreign() {
        return new WorklistException(
            WorklistException.Reason.CURSOR_FOREIGN,
            List.of(QuerySpec.AFTER_ARGUMENT));
    }

    /** The refusal of a cursor this service did not hand out, or of no cursor at all. */
    static WorklistException malformed() {
        return new WorklistException(
            WorklistException.Reason.CURSOR_MALFORMED,
            List.of(QuerySpec.AFTER_ARGUMENT));
    }

    /**
     * The filter in one canonical text, in declaration order, so that the same
     * filter written in another order has the same fingerprint. A control
     * field enters by its name and its value as the request holds it: in the
     * canonical form of its declarations once {@link #bound} gave it, so that
     * another spelling of the same value has the same fingerprint too. The
     * day of {@code overdue} enters last, and only where there is one, so
     * that the text of every other filter is the one it was before the day.
     */
    private static String fingerprint(Map<QueryFilter, Object> filters,
                                      Map<String, Object> fields,
                                      @Nullable LocalDate overdueOn) {
        StringBuilder canonical = new StringBuilder();
        for (QueryFilter filter : QueryFilter.values()) {
            if (filters.containsKey(filter)) {
                canonical.append(filter.name()).append('=').append(filters.get(filter)).append('\n');
            }
        }
        new TreeMap<>(fields).forEach((name, value) -> canonical.append(FIELD_SORT).append(name)
            .append('=').append(value).append('\n'));
        if (overdueOn != null) {
            canonical.append(QueryFilter.ITEM_OVERDUE.name()).append('@').append(overdueOn)
                .append('\n');
        }
        return fingerprint(canonical.toString());
    }

    private static String fingerprint(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, FINGERPRINT_HEX);
        } catch (NoSuchAlgorithmException absent) {
            // Every Java platform is required to provide SHA-256.
            throw new IllegalStateException(absent);
        }
    }

    private static String plain(String cursor) {
        try {
            return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException notBase64) {
            return "";
        }
    }
}
