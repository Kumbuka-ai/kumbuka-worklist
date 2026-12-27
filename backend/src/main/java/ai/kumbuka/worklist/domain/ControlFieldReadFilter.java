/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The read filter of control field values, one of the three replaceable parts
 * (REA-0026 D5, D26): a public interface with one community default,
 * {@link CommunityControlFieldReadFilter}, which an enterprise build replaces
 * by a CDI alternative with a priority.
 *
 * <p>Every question is told the facts of the call ({@link CallerFacts}) in
 * place of the subject alone (REA-0019 D15, D16), as the source of the facts
 * of the build answers them for the scope of the call ({@link
 * CallerFactsSource}, REA-0019 D19).
 *
 * <p>{@link #answered} is called for every control field value the service
 * answers under the declaration of its field, a single value and a whole list.
 * {@link #answeredUndeclared(CallerFacts, UUID, Optional, String, Object)} is
 * called, told the scope and the item type of the draft (REA-0019 D19), for
 * every value of a draft the service answers whose name
 * the version in force of the item's type does not declare at the top of its
 * schema, and for every value of a draft it answers whose item has no type or
 * whose type has no version in force (REA-0019 D16): a value a replaced filter hid under
 * an earlier declaration must not come out unasked after a change of the type
 * or of the version in force. Neither is called at a {@code define}.
 *
 * <p>A write and a submit ask the same questions, with the same facts and the
 * value in the same form as a read, so that they tell a caller nothing of a
 * value the filter does not answer it whole (REA-0019 D21). A value held
 * under a declared field is withheld where {@link #answered} answers it
 * otherwise than as it is held, as JSON, or {@link #withholds} answers true
 * (REA-0019 D23); a value of a draft under a name no field declares is
 * withheld where {@link #answeredUndeclared(CallerFacts, UUID, Optional,
 * String, Object)} leaves its name out. So a filter can say that it withholds
 * a value whose answer equals the value held, as a draft may hold exactly the
 * form the filter answers in its place. A write of a control field whose value held is withheld from the
 * caller is refused with {@code ROLE_INSUFFICIENT}, naming the field and
 * nothing of the value, unless it sends the field back in the form the filter
 * answered, which counts as not named; a write of a draft value under a name
 * no field declares is refused where the filter leaves the name out, whether a
 * value is held under it or not. So a caller cannot overwrite a value withheld
 * from it by an update, except one that changes the type of an open item,
 * which compares nothing. A submit answers in this order (REA-0019 D22): it
 * asks of the values of the draft under undeclared names one after another
 * until the filter answers one, and a value answered refuses with {@code
 * CONTRACT_FIELD_UNDECLARED}, the later ones unasked; then the type check over
 * the declared values, whose refusal at a field withheld from the caller is
 * {@code CONTRACT_FIELD_MISTYPED} at that field, whatever the check found;
 * then, where the filter left out every such value, the submit refuses with
 * {@code CONTRACT_FIELD_MISTYPED} at {@code fields.values}, naming neither
 * a name nor a value. The workspace a write merges into and a submit
 * checks is still read unfiltered, so that a value the filter hides is never
 * written back in its place.
 *
 * <p>Three duties of every implementation, which the service relies on:
 * whether {@link #answeredUndeclared(CallerFacts, UUID, Optional, String,
 * Object)} answers empty depends on the caller, the scope, the item type and
 * the name, and not on the value, since at a write the service asks it with
 * the value held or, where none is held, with the value sent, and a write of
 * the name is to be answered alike in both cases; whether {@link #withholds}
 * answers true depends on the caller, the field and which paths the value
 * fills, and never on what a path the filter withholds holds, so that its
 * answer tells nothing of a withheld content; and no method changes the value
 * it is handed. The service checks neither of the first two. Of the third it
 * does not check that the value stays unchanged either, but it holds the
 * value it compares an answer with before it asks, so that a filter that
 * changes the value it is handed does not make a withheld value count as
 * answered whole.
 *
 * <p>{@link #listable} is called by {@code query} of items, once for every
 * control field the call names under {@code filter} or in {@code sort} that a
 * version of an item type of the scope declares at the top of its schema,
 * before the value is read, its type or the sort is checked, or a row of the
 * items is read (REA-0019 D15): belonging to the answer then tells nothing of
 * a value the caller may not list by. A field refused answers
 * {@code ROLE_INSUFFICIENT}, naming the field by its path and nothing of the
 * value or the reason.
 */
public interface ControlFieldReadFilter {

    /**
     * The value to answer in place of the value given.
     *
     * @param field  the control field of the value: its name, its type, and whether
     *               it is marked many
     * @param caller the facts of the call: its subject and the names of the rights it
     *               holds in the scope addressed
     * @param value  the value as it would be answered: of a field marked many the
     *               whole list, in the order of its places; not to be changed
     * @return the value to answer; never {@code null}
     */
    Object answered(ControlField field, CallerFacts caller, Object value);

    /**
     * Whether the value held under a declared field is withheld from the
     * caller, whole or in part, though {@link #answered} may answer it as
     * JSON alike (REA-0019 D23). The service counts a value as withheld where
     * {@link #answered} answers it otherwise than as it is held, or this
     * answers true; a write and a submit then answer as for every withheld
     * value. The read answers {@link #answered} all the same.
     *
     * <p>Whether it answers true depends on the caller, the field and which
     * paths the value fills, and never on what a path the filter withholds
     * holds. It does not change the value. The service asks it after {@link
     * #answered}, with the same facts and the same object it handed {@link
     * #answered}, and only where the answer of {@link #answered} equals the
     * value held as JSON; a filter whose {@link #answered} changes the object
     * it is handed hands this method the object so changed. Not asked for a
     * name no field declares: the empty answer of {@link
     * #answeredUndeclared(CallerFacts, UUID, Optional, String, Object)} says
     * that exactly.
     *
     * <p>By default {@code false}, so that a filter that does not override it
     * answers as before: a value then counts as withheld where its answer
     * differs from it alone.
     *
     * @param field  the control field of the value, as {@link #answered} receives it
     * @param caller the facts of the call, as {@link #answered} receives them
     * @param value  the value as {@link #answered} receives it; not to be changed
     * @return whether the value is withheld from the caller
     */
    default boolean withholds(ControlField field, CallerFacts caller, Object value) {
        return false;
    }

    /**
     * Whether the caller sees a value of a draft that no field of the version
     * in force declares, and as what.
     *
     * @param caller the facts of the call, as {@link #answered} receives them
     * @param name   the name the value stands under in the workspace of the draft
     * @param value  the whole value, as written into the workspace; not to be
     *               changed, and empty or not is not to depend on it
     * @return the value to answer, or empty to withhold it: the name is then left
     *         out of {@code fields.values}; never {@code null}
     */
    Optional<Object> answeredUndeclared(CallerFacts caller, String name, Object value);

    /**
     * Whether the caller sees a value of a draft that no field of the version
     * in force declares, and as what, told the scope of the draft and, where
     * the draft has one, its item type (REA-0019 D19). The service asks this
     * form.
     *
     * <p>By default the answer of {@link #answeredUndeclared(CallerFacts,
     * String, Object)}, so that a filter that overrides only that form keeps
     * its answer.
     *
     * @param caller   the facts of the call, as {@link #answered} receives them
     * @param scopeId  the technical identity of the scope of the draft
     * @param itemType the technical identity of the item type of the draft; empty, never
     *                 {@code null}, for a draft without a type
     * @param name     the name the value stands under in the workspace of the draft
     * @param value    the whole value, as written into the workspace; not to be
     *                 changed, and empty or not is not to depend on it
     * @return the value to answer, or empty to withhold it: the name is then left
     *         out of {@code fields.values}; never {@code null}
     */
    default Optional<Object> answeredUndeclared(CallerFacts caller, UUID scopeId,
                                                Optional<Long> itemType, String name,
                                                Object value) {
        return answeredUndeclared(caller, name, value);
    }

    /**
     * Whether the caller may list items by a control field: filter by its
     * value or sort by it.
     *
     * @param declarations every declaration of the field's name at the top of a
     *                     schema, one per version of an item type of the scope that
     *                     declares it, never empty
     * @param caller       the facts of the call, as {@link #answered} receives them
     * @return whether the listing goes ahead
     */
    boolean listable(List<ControlField> declarations, CallerFacts caller);
}
