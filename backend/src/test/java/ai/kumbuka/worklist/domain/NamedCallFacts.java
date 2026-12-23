/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.security.contract.CallFacts;
import ai.kumbuka.security.contract.CallFactsSource;
import ai.kumbuka.security.contract.PresentedCredential;
import ai.kumbuka.worklist.platform.CommunityCallFacts;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Inject;

import java.util.Optional;
import java.util.Set;

/**
 * A source of the facts of a call that names the rights {@link #NAMED} for
 * every caller, in place of what the realm roles grant, for the build test of
 * the facts the read filter is told ({@link ReadFilterFactsIT}; REA-0019 D15).
 * Every other member of the facts -- the subject, the scopes, the tenant --
 * is the community source's, so the doors open as they do in the community
 * build.
 *
 * <p>Among the names is {@link #FOREIGN}, which no permission catalogue of
 * the core holds: the core must hand it to the filter as it hands every other.
 *
 * <p>Test code only, and enabled by a test profile alone: an {@link
 * Alternative} without a priority, which the community source, a default bean,
 * stands down for.
 */
@Alternative
@ApplicationScoped
public class NamedCallFacts implements CallFactsSource {

    /** A right of the form service.object.act that the core does not know. */
    static final String FOREIGN = "elsewhere.field.inspect";

    /** The rights this source names, the permissions the doors of the test ask among them. */
    static final Set<String> NAMED = Set.of("worklist.view.read", "worklist.item.create",
        "worklist.item.update", "worklist.item.withdraw", "worklist.item.tag",
        "worklist.plan.create", "worklist.plan.update", "worklist.plan.close",
        "worklist.schema.manage", FOREIGN);

    @Inject CommunityCallFacts community;

    @Override
    public Optional<CallFacts> factsOf(PresentedCredential credential) {
        return community.factsOf(credential).map(facts -> new CallFacts(facts.subject(),
            facts.actor(), facts.roleAnchors(), NAMED, facts.scopes(), facts.tenant(),
            facts.channel(), facts.authentication()));
    }
}
