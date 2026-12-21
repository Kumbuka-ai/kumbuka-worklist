/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.jwt.JsonWebToken;

/**
 * Derives the calling subject from the token, and from nothing else.
 *
 * <p>The subject is the token's stable subject — {@code sub}, pinned in the
 * configuration rather than left to the default chain, because that chain falls
 * through to a display name and an identifier that can change is one that stops
 * matching the rows it wrote.
 *
 * <p>It is never read from a request body. Authorship is server-derived from the
 * write channel, so a surface that accepted a subject would let a caller sign
 * somebody else's name to a transition — and here it would do worse than that:
 * the scope directory answers for the bound subject only, and its answer is the
 * set of scopes a call may address, so a caller-supplied subject would be a
 * caller-supplied authorisation.
 *
 * <p><strong>There is one capacity beside the subject, {@link #person()}, and
 * exactly one act asks it.</strong> {@code activate} puts a schema in force and
 * is the act of a person (DEC-0059/C18), so it reads whether the token names
 * the caller a human identity, from its claim {@code identity_kind}, and is
 * refused for any other kind. Nothing else is decided by the kind of a caller,
 * and nothing is projected differently for different callers: an item reads
 * the same to everyone who may see its scope. A further capacity that no act
 * consults would be a permission-shaped field that decides nothing, and the
 * first person to read it would assume it did.
 */
@RequestScoped
public class CallerActor {

    @Inject SecurityIdentity identity;

    /**
     * The subject this request acts as.
     *
     * <p>No refusal of its own. A request that got this far authenticated, and
     * what the subject may do is answered by the permission check against the
     * facts of its call -- its roles and the scopes the directory publishes to
     * it -- in the one place that decides.
     */
    public String subject() {
        return identity.getPrincipal().getName();
    }

    /**
     * Whether the token names the caller a person: its claim
     * {@code identity_kind} is {@code human} (DEC-0059/C17), as the verified
     * access token, which quarkus-oidc makes the principal, carries it. A token
     * that names another kind, or none, names no person.
     */
    public boolean person() {
        return identity.getPrincipal() instanceof JsonWebToken token
            && HUMAN.equals(String.valueOf((Object) token.getClaim(IDENTITY_KIND)));
    }

    /** The claim of the access token that names the kind of the identity. */
    static final String IDENTITY_KIND = "identity_kind";

    /** The kind a person's token names. */
    static final String HUMAN = "human";
}
