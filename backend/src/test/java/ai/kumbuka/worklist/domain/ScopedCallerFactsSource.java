/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.security.contract.CallFacts;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A test double of the source of the facts of a call: it answers the
 * community default's facts and adds the right {@link #GRANTED} in the one
 * scope a test grants it in, and records every scope it is asked for. Armed
 * with a defect, it answers no facts or the facts of another subject.
 *
 * <p>An alternative without a priority, enabled by the profile of {@link
 * CallerFactsSourceIT}.
 */
@Alternative
@ApplicationScoped
public class ScopedCallerFactsSource implements CallerFactsSource {

    /** A right no catalogue of the core holds, granted in one scope alone. */
    static final String GRANTED = "elsewhere.value.reveal";

    /** The defects the source can be armed with. */
    enum Defect { NONE, NULL, OTHER_SUBJECT }

    private final CallerFactsSource community = new CommunityCallerFactsSource();
    private final List<UUID> asked = new CopyOnWriteArrayList<>();
    private volatile @Nullable UUID grantedIn;
    private volatile Defect defect = Defect.NONE;

    @Override
    public @Nullable CallerFacts facts(Optional<CallFacts> established, String subject,
                                       UUID scopeId) {
        asked.add(scopeId);
        CallerFacts facts = community.facts(established, subject, scopeId);
        return switch (defect) {
            case NULL -> null;
            case OTHER_SUBJECT -> new CallerFacts("someone-else", facts.rights());
            case NONE -> {
                if (!scopeId.equals(grantedIn)) {
                    yield facts;
                }
                Set<String> rights = new HashSet<>(facts.rights());
                rights.add(GRANTED);
                yield new CallerFacts(facts.subject(), rights);
            }
        };
    }

    /** Grants {@link #GRANTED} in the scope given, and in no other. */
    void grantIn(@Nullable UUID scopeId) {
        grantedIn = scopeId;
    }

    /** Answers with the defect given from now on. */
    void arm(Defect armed) {
        defect = armed;
    }

    /** Every scope asked for since the last reset, in the order asked. */
    List<UUID> asked() {
        return List.copyOf(asked);
    }

    void reset() {
        asked.clear();
        defect = Defect.NONE;
    }
}
