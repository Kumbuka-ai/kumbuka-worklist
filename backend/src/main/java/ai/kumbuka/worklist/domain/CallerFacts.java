/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.util.Objects;
import java.util.Set;

/**
 * The facts of a call the read filter is told in place of the caller
 * (REA-0019 D15, D16): the subject that calls, and the names of the rights it
 * holds in the scope the call addresses.
 *
 * <p>The core hands them on to the filter and reads nothing out of them: it
 * asks no name whether it is one of its own permissions, and it decides none
 * of its own checks by them.
 *
 * @param subject the calling subject, as the service derived it from the token;
 *                the empty text for an anonymous identity
 * @param rights  the names of the rights the caller holds in the scope
 *                addressed; a name outside the core's catalogue is a name
 *                like any other
 */
public record CallerFacts(String subject, Set<String> rights) {

    public CallerFacts {
        Objects.requireNonNull(subject, "subject");
        rights = Set.copyOf(rights);
    }
}
