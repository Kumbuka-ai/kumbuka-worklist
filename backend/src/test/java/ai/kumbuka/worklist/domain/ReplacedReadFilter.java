/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A test double of the read filter: it records every value it is asked to
 * filter, and answers {@link #REPLACED} in place of the value of the field
 * named {@link #FIELD}, every other value unchanged; a value of a draft no
 * field in force declares it answers unchanged.
 *
 * <p>An alternative without a priority, enabled only by the profile of
 * {@link ReplaceablePartsIT} (REA-0026 D26).
 */
@Alternative
@ApplicationScoped
public class ReplacedReadFilter implements ControlFieldReadFilter {

    /** The field whose value the double replaces. */
    static final String FIELD = "amount";

    /** What the double answers in place of a value of {@link #FIELD}. */
    static final String REPLACED = "zz-replaced-by-the-filter";

    /** One value the double was asked to filter. */
    record Call(String field, String type, boolean many, String caller, Object value) {
    }

    private final List<Call> calls = new CopyOnWriteArrayList<>();

    @Override
    public Object answered(ControlField field, CallerFacts caller, Object value) {
        calls.add(new Call(field.name, field.type, field.many, caller.subject(), value));
        return FIELD.equals(field.name) ? REPLACED : value;
    }

    @Override
    public Optional<Object> answeredUndeclared(CallerFacts caller, String name,
                                               Object value) {
        return Optional.of(value);
    }

    /** Every field may be listed by: this double is about the values answered. */
    @Override
    public boolean listable(List<ControlField> declarations, CallerFacts caller) {
        return true;
    }

    /** Every value asked about since the last reset, in the order asked. */
    List<Call> calls() {
        return List.copyOf(calls);
    }

    void reset() {
        calls.clear();
    }
}
