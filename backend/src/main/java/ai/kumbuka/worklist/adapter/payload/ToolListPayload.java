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

/**
 * The answer to {@code tools/list}: the declared tools, in the order of the
 * declaration, and, as the declaration document carries them, the permissions
 * a build checks without a call of its own and the forms it may answer in
 * place of a value (REA-0019 D19); each of the two is left out where the
 * build names none, so the community answer is the list of tools alone.
 */
public record ToolListPayload(
    @JsonProperty("tools") List<ToolPayload> tools,
    @JsonProperty("permissions") @Nullable List<String> permissions,
    @JsonProperty("value_forms") @Nullable List<ValueFormPayload> valueForms) {
}
