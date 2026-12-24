/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.security.contract.CallFacts;

import java.util.Optional;
import java.util.UUID;

/**
 * Where the facts of a call the read filter is told come from, the part a
 * build replaces beside the read filter (REA-0019 D19; REA-0026 D26).
 *
 * <p>The community build carries {@link CommunityCallerFactsSource}, which
 * answers what {@link CallerFacts#of} answers. A build replaces it by a CDI
 * alternative with a priority, resolved when the application is built: no
 * configuration switch and no lookup at run time. A build may so name a right
 * for the one scope it is granted in.
 *
 * <p>The service asks it at most once per call and scope ({@link
 * CallerFactsOnce}), when it first asks the read filter a question in that
 * scope in the call; a call that asks the filter nothing asks it nothing. It decides none of the core's own checks: the
 * permission check of the doors reads the facts of the call as they were
 * established, never this source. An answer that is {@code null} or names
 * another subject than the caller's is a defect of the build, and the call
 * fails as an unexpected failure that carries none of the answer.
 */
public interface CallerFactsSource {

    /**
     * The facts of a call for one scope.
     *
     * @param established the facts the service established for the call, the ones the
     *                    permission check of the doors decided on; empty for a call that
     *                    carries none
     * @param subject     the calling subject, as the service derived it from the token;
     *                    the empty text for an anonymous identity
     * @param scopeId     the technical identity of the scope the facts are asked for
     * @return the facts of the call in that scope, with the subject of the established
     *         facts or, without them, the subject given; never {@code null}
     */
    CallerFacts facts(Optional<CallFacts> established, String subject, UUID scopeId);
}
