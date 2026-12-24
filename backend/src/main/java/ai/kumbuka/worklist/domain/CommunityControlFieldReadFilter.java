/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Optional;

/**
 * The read filter of the community build: every value is answered as it
 * stands, a value of a draft no field in force declares included. The community build knows no protection class (ADR-0018/C12).
 * Every field may be listed by, and the facts of the call decide nothing here,
 * nor do the scope and the item type of a draft.
 */
@ApplicationScoped
public class CommunityControlFieldReadFilter implements ControlFieldReadFilter {

    @Override
    public Object answered(ControlField field, CallerFacts caller, Object value) {
        return value;
    }

    @Override
    public Optional<Object> answeredUndeclared(CallerFacts caller, String name, Object value) {
        return Optional.of(value);
    }

    @Override
    public boolean listable(List<ControlField> declarations, CallerFacts caller) {
        return true;
    }
}
