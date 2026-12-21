/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

/**
 * A field of a version as one act is checked against it: whether the act must
 * carry a value of it. A required field that is in force from an earlier act
 * of the item need not be named again.
 *
 * @param field    the field of the version
 * @param required whether the act must carry a value of the field
 */
public record FieldContract(ControlField field, boolean required) {
}
