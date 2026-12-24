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
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A test double of the read filter that overrides the form of {@code
 * answeredUndeclared} told the scope and the item type of the draft: it
 * records every such question and answers every value unchanged. The form
 * without scope and type fails the call, since the service must not ask it.
 *
 * <p>An alternative without a priority, enabled by the profile of {@link
 * UndeclaredDraftValueIT}.
 */
@Alternative
@ApplicationScoped
public class TypedUndeclaredFilter implements ControlFieldReadFilter {

    /** One question about a value no field in force declares. */
    record Asked(UUID scopeId, Optional<Long> itemType, String name) {
    }

    private final List<Asked> asked = new CopyOnWriteArrayList<>();

    @Override
    public Object answered(ControlField field, CallerFacts caller, Object value) {
        return value;
    }

    @Override
    public Optional<Object> answeredUndeclared(CallerFacts caller, String name, Object value) {
        throw new AssertionError("the service asks the form told the scope and the item type");
    }

    @Override
    public Optional<Object> answeredUndeclared(CallerFacts caller, UUID scopeId,
                                               Optional<Long> itemType, String name,
                                               Object value) {
        asked.add(new Asked(scopeId, itemType, name));
        return Optional.of(value);
    }

    @Override
    public boolean listable(List<ControlField> declarations, CallerFacts caller) {
        return true;
    }

    /** Every question about an undeclared value since the last reset, in order. */
    List<Asked> asked() {
        return List.copyOf(asked);
    }

    void reset() {
        asked.clear();
    }
}
