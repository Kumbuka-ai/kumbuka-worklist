/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What {@link PageCursor#requireFormed} decides without a scope (C1.3): a
 * cursor whose position no sort of this service leads with is malformed by
 * its form, before any query is known. The texts are written here from the
 * form {@code v1} names, not read from a cursor the service handed out; the
 * paths through the surface, on a visible and an invisible scope, are
 * {@code QueryNarrowingIT}'s.
 *
 * <p>The day of {@code overdue}: a listing by it fixes the day with its first
 * page, its cursor carries the day as a ninth field and the next page
 * continues on that day; a cursor without it, with another or with no calendar
 * day there is refused naming {@code after} alone. The expected texts and
 * fingerprints are written here: the fingerprints are the first sixteen hex
 * digits of the SHA-256 of the scope's id and of the filter's canonical text
 * the form {@code v1} describes, computed outside the class. The walk over
 * midnight against the database is {@code DueDateIT}'s and
 * {@code DueDateSurfaceIT}'s.
 *
 * <p>RED STATE, observed 2026-12-28 with the day taken out of the cursor
 * ({@code PageCursor.encode} writing eight fields whatever the request): 25
 * run, 7 failures, 1 error.
 * {@link #an_overdue_listing_writes_its_day_as_the_ninth_field} failed on the
 * missing field,
 * {@link #the_next_page_of_an_overdue_listing_continues_on_the_day_its_cursor_carries}
 * with {@code CURSOR_MALFORMED}, and the cases that change the day the service
 * wrote found none to change. The cursor of
 * {@link #a_listing_without_overdue_writes_and_takes_the_cursor_of_before} is
 * the one the state before the day was added writes for the same request,
 * compared there by a probe that was not kept.
 */
class PageCursorTest {

    private static final String SCOPE = "0123456789abcdef";

    @ParameterizedTest
    @ValueSource(strings = {
        "v1|" + SCOPE + "|item|" + SCOPE + "|id|asc|x|1",
        "v1|" + SCOPE + "|item|" + SCOPE + "|id|asc|2|1",
        "v1|" + SCOPE + "|item|" + SCOPE + "|id|asc|0|0",
        "v1|" + SCOPE + "|item|" + SCOPE + "|id|asc|1|x",
        "v1|" + SCOPE + "|item|" + SCOPE + "|created_at|asc|yesterday|1",
        "v1|" + SCOPE + "|item|" + SCOPE + "|rank|asc|1.5|1",
        "v1|" + SCOPE + "|item|" + SCOPE + "|title|asc|1|1",
        "v2|" + SCOPE + "|item|" + SCOPE + "|id|asc|1|1",
        "v1|" + SCOPE + "|item|" + SCOPE + "|id|asc|1",
    })
    void a_cursor_no_query_writes_is_malformed_by_its_form(String plain) {
        assertThatThrownBy(() -> PageCursor.requireFormed(encoded(plain)))
            .isInstanceOfSatisfying(WorklistException.class, refused -> assertThat(
                refused.reason()).isEqualTo(WorklistException.Reason.CURSOR_MALFORMED));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "v1|" + SCOPE + "|item|" + SCOPE + "|id|asc|3|3",
        "v1|" + SCOPE + "|item|" + SCOPE + "|created_at|desc|2031-03-04T05:06:07.123456Z|3",
        "v1|" + SCOPE + "|item|" + SCOPE + "|rank|asc|-4|3",
    })
    void a_cursor_in_the_form_a_query_writes_passes_without_a_scope(String plain) {
        assertThatCode(() -> PageCursor.requireFormed(encoded(plain))).doesNotThrowAnyException();
    }

    @Test
    void a_cursor_the_service_wrote_is_formed_and_decodes_to_its_position() {
        UUID scope = UUID.fromString("7c1d2e3f-4a5b-4c6d-8e7f-9a0b1c2d3e4f");
        PageRequest request = new PageRequest(scope, Selector.ITEM, Map.of(), 2,
            SortKey.CREATED_AT, SortKey.Direction.ASC, null);
        Instant at = Instant.parse("2031-03-04T05:06:07.123456Z");
        String cursor = PageCursor.encode(request, new PageCursor.Position(at, 5));

        assertThatCode(() -> PageCursor.requireFormed(cursor)).doesNotThrowAnyException();
        assertThat(PageCursor.decode(cursor, scope, Selector.ITEM, Map.of(), SortKey.CREATED_AT,
            SortKey.Direction.ASC)).isEqualTo(new PageCursor.Position(at, 5));
    }

    // ====================================================================
    // The day of overdue.
    // ====================================================================

    private static final UUID LISTED = UUID.fromString("7c1d2e3f-4a5b-4c6d-8e7f-9a0b1c2d3e4f");
    /** The first sixteen hex digits of the SHA-256 of {@link #LISTED} as text. */
    private static final String LISTED_PRINT = "7d55abf746746c25";
    private static final LocalDate MARCH_10 = LocalDate.of(2031, 3, 10);

    @Test
    void an_overdue_listing_writes_its_day_as_the_ninth_field() {
        String cursor = PageCursor.encode(overdue().withOverdueOn(MARCH_10),
            new PageCursor.Position(5L, 5));

        // SHA-256 of "ITEM_OVERDUE=true\nITEM_OVERDUE@2031-03-10\n", the day entered last.
        assertThat(plain(cursor))
            .isEqualTo("v1|" + LISTED_PRINT + "|item|40bdac8e117b1b09|id|asc|5|5|2031-03-10");
    }

    @Test
    void the_next_page_of_an_overdue_listing_continues_on_the_day_its_cursor_carries() {
        String cursor = PageCursor.encode(overdue().withOverdueOn(MARCH_10),
            new PageCursor.Position(5L, 5));

        PageRequest next = PageCursor.continued(cursor, overdue());

        assertThat(next.overdueOn()).isEqualTo(LocalDate.of(2031, 3, 10));
        assertThat(next.after()).isEqualTo(new PageCursor.Position(5L, 5));
    }

    @Test
    void an_overdue_listing_without_its_day_writes_no_cursor() {
        assertThatThrownBy(() -> PageCursor.encode(overdue(), new PageCursor.Position(5L, 5)))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void a_cursor_of_an_overdue_listing_without_its_day_is_malformed() {
        String written = plain(PageCursor.encode(overdue().withOverdueOn(MARCH_10),
            new PageCursor.Position(5L, 5)));
        String withoutDay = written.substring(0, written.lastIndexOf('|'));

        assertRefusedNamingNoValue(encoded(withoutDay), WorklistException.Reason.CURSOR_MALFORMED);
    }

    @Test
    void a_cursor_whose_day_was_changed_is_foreign() {
        String written = plain(PageCursor.encode(overdue().withOverdueOn(MARCH_10),
            new PageCursor.Position(5L, 5)));
        String changed = written.replace("|2031-03-10", "|2031-03-11");
        assertThat(changed).isNotEqualTo(written);

        assertRefusedNamingNoValue(encoded(changed), WorklistException.Reason.CURSOR_FOREIGN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2031-02-30", "31-03-10", "2031-3-10", "tomorrow", ""})
    void a_cursor_whose_day_is_no_calendar_day_is_malformed(String day) {
        String written = plain(PageCursor.encode(overdue().withOverdueOn(MARCH_10),
            new PageCursor.Position(5L, 5)));
        String cursor = encoded(written.replace("|2031-03-10", "|" + day));

        assertThatThrownBy(() -> PageCursor.requireFormed(cursor))
            .isInstanceOfSatisfying(WorklistException.class, refused -> assertThat(
                refused.reason()).isEqualTo(WorklistException.Reason.CURSOR_MALFORMED));
        assertRefusedNamingNoValue(cursor, WorklistException.Reason.CURSOR_MALFORMED);
    }

    @Test
    void a_cursor_with_a_day_on_a_listing_without_overdue_is_foreign() {
        String cursor = encoded("v1|" + LISTED_PRINT + "|item|0e5fd0cd1fd40c20|id|asc|5|5|2031-03-10");

        assertThatThrownBy(() -> PageCursor.continued(cursor, dueUntil()))
            .isInstanceOfSatisfying(WorklistException.class, refused -> assertThat(
                refused.reason()).isEqualTo(WorklistException.Reason.CURSOR_FOREIGN));
    }

    /**
     * A listing without {@code overdue} writes the cursor it wrote before the
     * day was added, and takes one written then: the text below is the cursor
     * of {@code due_until=2031-03-10} after item 5 in the form {@code v1},
     * the filter's fingerprint the SHA-256 of {@code "ITEM_DUE_UNTIL=2031-03-10
"}.
     */
    @Test
    void a_listing_without_overdue_writes_and_takes_the_cursor_of_before() {
        String before = "v1|" + LISTED_PRINT + "|item|0e5fd0cd1fd40c20|id|asc|5|5";

        assertThat(plain(PageCursor.encode(dueUntil(), new PageCursor.Position(5L, 5))))
            .isEqualTo(before);
        PageRequest next = PageCursor.continued(encoded(before), dueUntil());
        assertThat(next.after()).isEqualTo(new PageCursor.Position(5L, 5));
        assertThat(next.overdueOn()).isNull();
    }

    private static PageRequest overdue() {
        return new PageRequest(LISTED, Selector.ITEM, Map.of(QueryFilter.ITEM_OVERDUE, true), 2,
            SortKey.ID, SortKey.Direction.ASC, null);
    }

    private static PageRequest dueUntil() {
        return new PageRequest(LISTED, Selector.ITEM,
            Map.of(QueryFilter.ITEM_DUE_UNTIL, LocalDate.of(2031, 3, 10)), 2,
            SortKey.ID, SortKey.Direction.ASC, null);
    }

    /** Refused with the reason given, naming the argument {@code after} and no value. */
    private static void assertRefusedNamingNoValue(String cursor, WorklistException.Reason reason) {
        assertThatThrownBy(() -> PageCursor.continued(cursor, overdue()))
            .isInstanceOfSatisfying(WorklistException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(reason);
                assertThat(refused.offenders()).isEqualTo(List.of("after"));
                assertThat(String.valueOf(refused.getMessage())).doesNotContain("2031");
            });
    }

    private static String plain(String cursor) {
        return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
    }

    private static String encoded(String plain) {
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }
}
