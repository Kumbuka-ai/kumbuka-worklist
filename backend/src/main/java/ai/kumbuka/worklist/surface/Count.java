/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import java.util.Collection;

/**
 * How many members a collection holds, as a log line may carry it (C13.2).
 *
 * <p>One of the platform's types of a facade method. Built from a collection
 * the service holds, never from a number: a number a caller sent cannot
 * become one, because no factory takes one and the constructor is private.
 */
public final class Count {

    private final int size;

    private Count(int size) {
        this.size = size;
    }

    /** How many members {@code members} holds. */
    public static Count of(Collection<?> members) {
        return new Count(members.size());
    }

    @Override
    public String toString() {
        return Integer.toString(size);
    }
}
