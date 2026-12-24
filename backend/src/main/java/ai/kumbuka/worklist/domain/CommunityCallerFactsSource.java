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

import java.util.Optional;
import java.util.UUID;

/**
 * The source of the facts of a call in the community build: what {@link
 * CallerFacts#of} answers, the subject and the permissions of the established
 * facts where they name the scope, none where they do not (REA-0019 D19).
 */
@ApplicationScoped
public class CommunityCallerFactsSource implements CallerFactsSource {

    @Override
    public CallerFacts facts(Optional<CallFacts> established, String subject, UUID scopeId) {
        return CallerFacts.of(established, subject, scopeId);
    }
}
