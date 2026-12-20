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
import java.util.Base64;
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

    private static String encoded(String plain) {
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }
}
