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
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A read filter that hides the value of one field, for the build test of the
 * tree in the core and of the draft read (REA-0026 D26, REA-0019 S3): it
 * answers {@link #HIDDEN} in place of every value of the field {@link #FIELD},
 * passes every other value as it is, and records every value it was asked
 * about, with its field.
 *
 * <p>Test code only, and enabled by a test profile alone: an {@link
 * Alternative} without a priority.
 */
@Alternative
@ApplicationScoped
public class RecordReadFilter implements ControlFieldReadFilter {

    /** The field whose value the double hides. */
    static final String FIELD = "hidden";

    /** What the double answers in place of a value of {@link #FIELD}. */
    static final String HIDDEN = "zz-hidden-by-the-filter";

    /** One value the double was asked to filter. */
    record Call(String field, Object value) {
    }

    private final List<Call> calls = new CopyOnWriteArrayList<>();

    @Override
    public Object answered(ControlField field, String caller, Object value) {
        calls.add(new Call(field.name, value));
        return FIELD.equals(field.name) ? HIDDEN : value;
    }

    /** Every value asked about since the last reset, in the order asked. */
    List<Call> calls() {
        return List.copyOf(calls);
    }

    void reset() {
        calls.clear();
    }
}
