/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.adapter.payload;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * One page of the history of a control field of an item (REA-0019 D7), in the
 * shape of a listing: the entries under {@code objects}, one per act that
 * wrote the field with {@code act}, {@code kind}, {@code actor}, {@code at}
 * and {@code value}, and {@code next_cursor} while more follow.
 *
 * @param nextCursor the cursor to the rest; absent exactly when nothing
 *                   follows, and then left out of the answer
 */
public record HistoryPayload(
    @JsonProperty("objects") List<Map<String, Object>> objects,
    @JsonProperty("next_cursor") @Nullable String nextCursor) {
}
