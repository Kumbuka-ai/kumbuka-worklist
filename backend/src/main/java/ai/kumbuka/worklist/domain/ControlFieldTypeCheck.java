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
 * <p>The service asks the check once for every act that writes control
 * fields, a submit, an intake and every later write of an item, after it has
 * refused a field the version does not declare and before anything is
 * written; it raises the first refusal answered as the refusal of the act and
 * admits the act when the list is empty. For an admitted act it then asks the
 * check for the tree of each value sent ({@link #checked}); turning that tree
 * into stored rows stays with the service, which places it against the
 * declaration of the version and stops the act where it does not fit
 * (REA-0027 D7), and so does reading the rows back: the service reads a
 * stored tree against the declaration and fails loud on a row that does not
 * fit it, whatever a check admitted (REA-0019 D17).
 *
 * <p>It asks the check once for every {@code define}, through {@link
 * #definitionRefusals(DefinedType, SchemaDraft)}, told the scope and the name
 * of the type beside the version as the caller sent it and the form check read
 * it, under the lock of the row of the type and before anything is written
 * (REA-0019 D19): a check that compares earlier versions of the type sees
 * every version committed before it, and two {@code define} of one type are
 * asked one after the other. The check is asked for a name the scope declares
 * no type of as well, which has no row to lock, and so without a lock. The service raises the first refusal answered as the
 * refusal of {@code define}, before {@code ITEM_TYPE_UNKNOWN} for such a name,
 * and writes the version when the list is empty. Writing the version stays with
 * the service. A version with more entries than {@link
 * ItemTypeService#DECLARATION_BOUND} is refused by the core before the check
 * is asked, and never reaches it: a check may refuse a version below that
 * bound, and no check can admit one beyond it (REA-0019 D17).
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
     * The value of a field of an admitted act, typed, as the tree the core
     * writes (REA-0027 D7): a value for a field not marked many, a list of
     * values for one marked many, and, for a field with members declared under
     * it, the members of its record, or a list of records where it is marked
     * many, each member a value, a list or a record as its declaration gives
     * it. Asked once per field the act sends a value for, after {@link
     * #refusals} answered none for the act. A tree that does not fit the
     * declaration stops the act as an internal error and writes nothing
     * (REA-0027 D24).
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

    /**
     * The refusals of a version {@code define} would write, as {@link
     * #definitionRefusals(SchemaDraft)} answers them, told the scope and the
     * name of the type beside the version (REA-0019 D19). The service asks this
     * form, under the lock of the row of the type where the scope declares it.
     *
     * <p>By default the answer of {@link #definitionRefusals(SchemaDraft)}, so
     * that a check that overrides only that form keeps its answer.
     *
     * @param type    the item type the version is for, by its name, with its scope
     * @param version the version, as {@link #definitionRefusals(SchemaDraft)} receives it
     */
    default List<DefinitionRefusal> definitionRefusals(DefinedType type, SchemaDraft version) {
        return definitionRefusals(version);
    }
}
