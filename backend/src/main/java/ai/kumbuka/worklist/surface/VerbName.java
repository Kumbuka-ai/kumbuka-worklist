/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

/**
 * The name of a call of this service, as a text addressed to a caller or a log
 * line may name it (C12.3, C13.2).
 *
 * <p>One of the types a placeholder of a message bundle and a parameter of a
 * log facade may take. What this class holds, and the compiler enforces: the
 * constructor is private, and the one factory is package-private, so no code
 * outside the package {@code surface}, where the declaration of the verbs
 * lives, can make a {@code VerbName} from a text; and the kit's
 * {@code MessagePlaceholderTypeProbe} turns red where the type grows a public
 * constructor or a public factory from a text.
 *
 * <p>What no probe holds, and stays a matter of review: that the code of
 * {@code surface} calls {@link #of(String)} with the declared name of a verb
 * alone, never with the name of a call a request carried. Which of the
 * service's own types a declared verb comes from, and how it is spelled on
 * each surface, is the service's.
 */
public final class VerbName {

    private final String name;

    private VerbName(String name) {
        this.name = name;
    }

    /**
     * A declared verb's name, as one surface names it. Reachable from
     * {@code surface} alone; that only the declaration calls it is reviewed,
     * not probed.
     */
    static VerbName of(String declared) {
        return new VerbName(declared);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof VerbName that && name.equals(that.name);
    }

    @Override
    public int hashCode() {
        return name.hashCode();
    }

    @Override
    public String toString() {
        return name;
    }
}
