/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.adapter.payload;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

/** A form a build may answer in place of a value, as {@code tools/list} carries it. */
public record ValueFormPayload(
    @JsonProperty("form") Map<String, Object> form,
    @JsonProperty("description") String description) {
}
