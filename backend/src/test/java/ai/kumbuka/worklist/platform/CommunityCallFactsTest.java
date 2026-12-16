/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.platform;

import ai.kumbuka.security.contract.CallFacts;
import ai.kumbuka.security.contract.PresentedCredential;
import ai.kumbuka.security.contract.ScopeGrant;
import ai.kumbuka.worklist.tenancy.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The facts of a call as this service establishes them on its own, from a token's
 * claims and a scope set held in memory: the subject, the realm roles and what
 * they grant here, the scopes with id and slug, the tenant, no actor, and the
 * channel and authentication context as far as the token carries them. That
 * the scope set is the view's under the real role and grant is
 * {@code ScopeDirectoryIT}'s, and that the facts decide the calls is
 * {@code PermissionCheckIT}'s.
 */
class CommunityCallFactsTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-00000000f001");
    private static final UUID SCOPE = UUID.fromString("00000000-0000-0000-0000-00000000f011");

    @Test
    void the_facts_carry_the_subject_its_roles_their_permissions_and_its_scopes() {
        CallFacts facts = source().factsOf(new PresentedCredential("a-subject", Map.of(
                "sub", "a-subject",
                "realm_access", Map.of("roles", List.of("worklist-reader", "memory-reader", "")),
                "azp", "a-client",
                "amr", List.of("pwd", "otp"),
                "acr", "1",
                "auth_time", 1_700_000_000L)))
            .orElseThrow();

        assertThat(facts.subject()).isEqualTo("a-subject");
        assertThat(facts.actor()).as("the service on its own knows no delegated identity")
            .isEmpty();
        assertThat(facts.roleAnchors()).containsExactlyInAnyOrder("worklist-reader",
            "memory-reader");
        assertThat(facts.permissions())
            .as("what the roles grant in this service, and a role of another service grants "
                + "nothing here")
            .containsExactly("worklist.view.read");
        assertThat(facts.scopes()).containsExactly(new ScopeGrant(SCOPE, "a-scope"));
        assertThat(facts.tenant()).isEqualTo(TENANT);
        assertThat(facts.channel()).isEqualTo("a-client");
        assertThat(facts.authentication().method()).isEqualTo("pwd,otp");
        assertThat(facts.authentication().contextClass()).isEqualTo("1");
        assertThat(facts.authentication().authenticatedAt())
            .isEqualTo(Instant.ofEpochSecond(1_700_000_000L));
    }

    @Test
    void a_token_without_realm_roles_grants_nothing_and_names_no_channel() {
        CallFacts facts = source().factsOf(new PresentedCredential("a-subject",
                Map.of("sub", "a-subject", "amr", "pwd", "iat", 1_600_000_000L)))
            .orElseThrow();

        assertThat(facts.roleAnchors()).isEmpty();
        assertThat(facts.permissions()).isEmpty();
        assertThat(facts.channel()).isEqualTo(CommunityCallFacts.UNNAMED_CHANNEL);
        assertThat(facts.authentication().method()).isEqualTo("pwd");
        assertThat(facts.authentication().contextClass()).isEmpty();
        assertThat(facts.authentication().authenticatedAt())
            .as("the moment of issue, where the token names no moment of authentication")
            .isEqualTo(Instant.ofEpochSecond(1_600_000_000L));
    }

    @Test
    void a_principal_without_a_name_has_no_facts() {
        assertThat(source().factsOf(new PresentedCredential(" ", Map.of())))
            .as("every declared door refuses a call without facts")
            .isEmpty();
    }

    @Test
    void realm_roles_that_are_no_list_of_names_grant_no_role() {
        assertThat(CommunityCallFacts.realmRoles(Map.of("realm_access", "owner"))).isEmpty();
        assertThat(CommunityCallFacts.realmRoles(Map.of("realm_access",
            Map.of("roles", "owner")))).isEmpty();
        assertThat(CommunityCallFacts.realmRoles(Map.of("realm_access",
            Map.of("roles", List.of("owner", 7))))).containsExactly("owner");
    }

    /** The facts source over one scope held in memory and a fixed tenant. */
    private static CommunityCallFacts source() {
        CommunityCallFacts source = new CommunityCallFacts();
        source.scopes = new ScopeDirectory() {
            @Override
            public List<ScopeAccess> visibleScopes(String subject) {
                return List.of(new ScopeAccess(SCOPE, TENANT, "a-scope", false, "project",
                    false, true));
            }
        };
        source.tenants = new TenantContext() {
            @Override
            public UUID current() {
                return TENANT;
            }

            @Override
            public AutoCloseable bind(UUID tenantId) {
                return () -> { };
            }

            @Override
            public void clearThread() {
                // Nothing is bound on a thread here, so there is nothing to clear.
            }
        };
        return source;
    }
}
