/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;

/**
 * The page of the history of a control field a call asks for (REA-0019 D7):
 * its size and where it continues, read as a {@code query} reads them, before
 * any scope is resolved (C1.3).
 *
 * @param pageSize the size of the page, from {@link QuerySpec#MIN_PAGE_SIZE}
 *                 to {@link QuerySpec#MAX_PAGE_SIZE}
 * @param after    the cursor of the previous page, in the form this service
 *                 writes; absent for the first page
 */
public record HistoryRequest(int pageSize, @Nullable String after) {

    /**
     * The page as a caller sent it, checked for its form.
     *
     * @throws WorklistException {@code PAGE_SIZE_REJECTED} for a size out of
     *         its bounds, {@code CURSOR_MALFORMED} for a cursor this service did
     *         not hand out
     */
    public static HistoryRequest of(@Nullable Object pageSize, @Nullable Object after) {
        int size = QuerySpec.pageSizeOf(pageSize);
        String cursor = QuerySpec.cursorOf(after).orElse(null);
        if (cursor != null) {
            PageCursor.requireFormed(cursor);
        }
        return new HistoryRequest(size, cursor);
    }
}
