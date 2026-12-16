/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.security.contract.AuthenticationContext;
import ai.kumbuka.security.contract.CallFacts;
import ai.kumbuka.security.contract.Refusal;
import ai.kumbuka.security.contract.ScopeGrant;
import ai.kumbuka.security.quarkus.Decision;
import ai.kumbuka.security.quarkus.DeclaredPermissionCheck;
import ai.kumbuka.security.quarkus.ScopePermission;
import ai.kumbuka.worklist.platform.SystemRoles;
import io.quarkus.security.PermissionsAllowed;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The doors of the administration surface, decided by the permission check
 * the binding runs, on the facts the service establishes on its own for a
 * caller's roles: a caller holding {@code worklist-planner} without
 * {@code owner} is refused with {@code ROLE_INSUFFICIENT}, 403, an owner is
 * admitted.
 *
 * <p>The permission is read from the door's own declaration, the roles' grants
 * from the role mapping, and the decision from the binding's check; nothing
 * here decides anything. The expectation -- who passes and with which code
 * the others are refused -- is the operator's decision of 2026-12-06 in the
 * permission catalogue (A.3.3), written here. {@code AdministrationSurfaceIT}
 * makes the same calls over REST against the database.
 */
class VocabularyPermissionTest {

    private static final String SCOPE = "a-scope";

    private static final Set<ScopeGrant> ONE_SCOPE = Set.of(
        new ScopeGrant(UUID.fromString("00000000-0000-0000-0000-00000000d011"), SCOPE));

    private static final List<String> DOORS = List.of("readVocabulary", "keepVocabulary");

    @Test
    void a_planner_without_the_owner_role_is_refused_at_every_door_as_role_insufficient() {
        Optional<CallFacts> planner = factsOf("worklist-planner");

        for (String door : DOORS) {
            assertThat(DeclaredPermissionCheck.decide(planner, permissionOf(door)))
                .as("RED STATE, observed: the planner holds every write of the plan and the "
                    + "items and not the vocabulary's, and %s refuses it", door)
                .isInstanceOfSatisfying(Decision.Refused.class, refused ->
                    assertThat(refused.refusal()).isInstanceOf(Refusal.PermissionMissing.class));
        }
        RefusalCode answered = RefusalCode.of(PermissionRefusal.of(planner).reason());
        assertThat(answered).as("the code the refusal is answered with")
            .isEqualTo(RefusalCode.ROLE_INSUFFICIENT);
        assertThat(answered.status()).isEqualTo(403);
    }

    @Test
    void a_reader_is_refused_at_every_door_as_read_only() {
        Optional<CallFacts> reader = factsOf("worklist-reader");

        for (String door : DOORS) {
            assertThat(DeclaredPermissionCheck.decide(reader, permissionOf(door)))
                .as("a reader is refused at %s", door)
                .isInstanceOf(Decision.Refused.class);
        }
        assertThat(RefusalCode.of(PermissionRefusal.of(reader).reason()))
            .isEqualTo(RefusalCode.SCOPE_READ_ONLY);
    }

    @Test
    void the_owner_is_admitted_at_every_door() {
        Optional<CallFacts> owner = factsOf("owner");

        for (String door : DOORS) {
            assertThat(DeclaredPermissionCheck.decide(owner, permissionOf(door)))
                .as("the owner holds the whole registry and passes %s", door)
                .isInstanceOf(Decision.Admitted.class);
        }
    }

    @Test
    void no_role_in_a_scope_and_not_the_administration_role_passes_a_door() {
        for (String role : List.of("worklist-reader", "worklist-item-author",
                "worklist-planner", "administration")) {
            for (String door : DOORS) {
                assertThat(DeclaredPermissionCheck.decide(factsOf(role), permissionOf(door)))
                    .as("%s at %s", role, door)
                    .isInstanceOf(Decision.Refused.class);
            }
        }
    }

    /** The permission a door declares, for a call addressing {@link #SCOPE}. */
    private static ScopePermission permissionOf(String door) {
        try {
            PermissionsAllowed declared = ScopeEntrance.class
                .getMethod(door, String.class, String.class)
                .getAnnotation(PermissionsAllowed.class);
            assertThat(declared).as("%s declares its permission", door).isNotNull();
            assertThat(declared.value()).as("%s declares one permission", door).hasSize(1);
            return new ScopePermission(declared.value()[0], SCOPE);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The facts of a call holding this role alone, in the one scope. */
    private static Optional<CallFacts> factsOf(String role) {
        return Optional.of(new CallFacts("a-subject", Optional.empty(), Set.of(role),
            SystemRoles.permissionsOf(List.of(role)), ONE_SCOPE,
            UUID.fromString("00000000-0000-0000-0000-00000000d001"), "a-client",
            new AuthenticationContext("", "", Instant.EPOCH)));
    }
}
