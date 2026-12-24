/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.security.contract.CallFacts;
import ai.kumbuka.security.quarkus.CurrentCallFacts;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The facts of one call, asked of the source ({@link CallerFactsSource}) the
 * first time they are needed for a scope and kept for the rest of the call, so
 * that the source is asked at most once per call and scope, by a listing of
 * many items as by the read of one (REA-0019 D19).
 *
 * <p>An answer that is {@code null} or names another subject than the
 * caller's fails the call as an {@link IllegalStateException}, which the
 * surface answers as an unexpected failure; its message names neither the
 * subject nor a right, and the log of an unexpected failure carries class
 * names alone.
 */
@RequestScoped
public class CallerFactsOnce {

    @Inject CallerFactsSource source;
    @Inject SecurityIdentity identity;
    @Inject CurrentCallFacts call;

    private final Map<UUID, CallerFacts> asked = new HashMap<>();

    /** The facts of this call for the scope given, asked of the source once per scope. */
    public CallerFacts of(UUID scopeId) {
        CallerFacts held = asked.get(scopeId);
        if (held != null) {
            return held;
        }
        Optional<CallFacts> established = call.find();
        String subject = identity.isAnonymous() ? "" : identity.getPrincipal().getName();
        CallerFacts answered = source.facts(established, subject, scopeId);
        if (answered == null) {
            throw new IllegalStateException("the source of the facts of a call answered none");
        }
        String caller = established.map(CallFacts::subject).orElse(subject);
        if (!caller.equals(answered.subject())) {
            throw new IllegalStateException(
                "the source of the facts of a call answered another subject than the caller's");
        }
        asked.put(scopeId, answered);
        return answered;
    }
}
