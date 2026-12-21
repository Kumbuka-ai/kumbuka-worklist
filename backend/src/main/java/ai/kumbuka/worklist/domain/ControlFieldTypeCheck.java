/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.util.List;
import java.util.Map;

/**
 * The type check of control fields, one of the three replaceable parts
 * (REA-0026 D5, D26): a public interface with one community default,
 * {@link CommunityControlFieldTypeCheck}, which an enterprise build replaces by
 * a CDI alternative with a priority. No configuration switch and no lookup at
 * runtime.
 *
 * <p>Called at every act that writes control fields, and at {@code define}.
 * It answers refusals and never a value: the service raises the first refusal
 * of a list, and admits the act or the version where the list is empty.
 * Turning a checked value into stored rows stays in the core.
 */
public interface ControlFieldTypeCheck {

    /**
     * The refusals of the values of an act, in the order the act is refused by
     * them; empty where the act is admitted.
     *
     * @param version  the version of the item, with everything it declares
     * @param contract the fields of the version the act is checked against, in their
     *                 order, each with whether the act must carry it
     * @param values   the values of the act by field name, as the service read them
     *                 from the wire: JSON objects as maps, arrays as lists, strings,
     *                 booleans, and numbers; a value not sent is absent, never
     *                 {@code null}, and every name is one the version declares
     */
    List<FieldRefusal> refusals(DeclaredVersion version, List<FieldContract> contract,
                                Map<String, Object> values);

    /**
     * The value of a field of an admitted act, typed. Asked once per field the
     * act sends a value for, after {@link #refusals} answered none for the act.
     *
     * @param version the version of the item, with everything it declares
     * @param field   the field the value is sent for
     * @param value   the value as {@link #refusals} received it
     */
    CheckedField checked(DeclaredVersion version, ControlField field, Object value);

    /**
     * The refusals of a version {@code define} would write, in the order
     * {@code define} is refused by them; empty where the version is admitted.
     * Each names the position of its entry in {@code fields.schema}, never a
     * name or a value the caller sent.
     *
     * @param version the version as the caller sent it and the form check read it
     */
    List<DefinitionRefusal> definitionRefusals(SchemaDraft version);
}
