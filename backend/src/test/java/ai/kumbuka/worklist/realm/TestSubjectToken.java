/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.realm;

import ai.kumbuka.security.quarkus.CallFactsAugmentor;
import io.quarkus.arc.Arc;
import io.quarkus.security.identity.AuthenticationRequestContext;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.quarkus.test.security.TestIdentityAssociation;
import io.smallrye.mutiny.Uni;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The token a test identity stands for, and the facts of its calls,
 * established as a deployment establishes them.
 *
 * <p>The suite switches its identities programmatically and with no realm
 * (application.properties of the tests): an identity set on the test's
 * {@link TestIdentityAssociation} carries a subject, but no token, and Quarkus
 * applies no augmentor to it. The permission check reads the roles from the
 * token's realm roles. So the identity built here carries a token -- the
 * subject as {@code sub}, the roles as {@code realm_access.roles}, as Keycloak
 * issues them -- and is handed to the binding's own augmentor, which asks the
 * service's own facts source ({@code platform.CommunityCallFacts}). Every test
 * call is decided by the real check on the real facts, from the subject's
 * scopes in the substrate and the roles the test names; nothing here grants or
 * refuses anything.
 *
 * <p>The facts are established when the identity is built and serve every call
 * made under it, over HTTP and to a bean alike. A deployment establishes them
 * per call, so a scope published after the identity was built is in the facts
 * of the next call there; {@link #refresh} builds the identity the test holds
 * again for the same subject and roles, and the fixture calls it wherever it
 * stages a scope. A facts source that fails fails the test that set the
 * identity, loudly, rather than leaving an identity without facts.
 */
public final class TestSubjectToken {

    private TestSubjectToken() {
        // A token and the identity it stands for; nothing to instantiate.
    }

    /** The kind of identity a token names when a test names none: a person. */
    public static final String HUMAN = "human";

    /**
     * The identity of a subject holding these realm roles, with the facts of
     * its calls attached by the binding's augmentor. Its token names it a
     * human identity, as a person's token does.
     */
    public static SecurityIdentity identity(String subject, Set<String> roles) {
        return identity(subject, roles, HUMAN);
    }

    /**
     * The identity of a subject holding these realm roles whose token names
     * the kind given in its claim {@code identity_kind} -- human, technical or
     * internal -- or none where the kind is {@code null}.
     */
    public static SecurityIdentity identity(String subject, Set<String> roles,
                                            @Nullable String kind) {
        SecurityIdentity carried = QuarkusSecurityIdentity.builder()
            .setPrincipal(new Token(subject, roles, kind))
            .addRoles(roles)
            .build();
        AuthenticationRequestContext here = supplier -> Uni.createFrom().item(supplier);
        CallFactsAugmentor facts = Arc.container().instance(CallFactsAugmentor.class).get();
        return facts.augment(carried, here).await().indefinitely();
    }

    /**
     * Builds the identity the test holds again, for the same subject and
     * roles, so that its facts read the scopes as the substrate holds them
     * now. An identity this class did not build, or none, is left as it is.
     */
    public static void refresh() {
        TestIdentityAssociation association =
            Arc.container().instance(TestIdentityAssociation.class).get();
        SecurityIdentity held = association.getTestIdentity();
        if (held != null && held.getPrincipal() instanceof Token token) {
            association.setTestIdentity(identity(token.getName(), token.roles(), token.kind()));
        }
    }

    /**
     * The claims of the test subject's token: its subject, its realm roles and
     * the kind of identity it names.
     */
    static final class Token implements JsonWebToken {

        private final String subject;
        private final Set<String> roles;
        private final @Nullable String kind;
        private final Map<String, Object> claims;

        Token(String subject, Set<String> roles, @Nullable String kind) {
            this.subject = subject;
            this.roles = Set.copyOf(roles);
            this.kind = kind;
            Map<String, Object> carried = new LinkedHashMap<>();
            carried.put("sub", subject);
            carried.put("realm_access", Map.of("roles", List.copyOf(roles)));
            if (kind != null) {
                carried.put("identity_kind", kind);
            }
            this.claims = Map.copyOf(carried);
        }

        Set<String> roles() {
            return roles;
        }

        @Nullable String kind() {
            return kind;
        }

        @Override
        public String getName() {
            return subject;
        }

        @Override
        public Set<String> getClaimNames() {
            return claims.keySet();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T getClaim(String claimName) {
            return (T) claims.get(claimName);
        }
    }
}
