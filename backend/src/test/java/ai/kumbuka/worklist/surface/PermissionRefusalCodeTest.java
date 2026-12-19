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
import ai.kumbuka.security.contract.ScopeGrant;
import ai.kumbuka.worklist.domain.WorklistException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The code a refusal of the permission check is answered with, chosen from the
 * facts the check read (contract C8.7): no facts, no permission of the
 * worklist or no scope is {@code NOT_FOUND}; permissions of the worklist that
 * are read permissions only are {@code SCOPE_READ_ONLY}; any other is
 * {@code ROLE_INSUFFICIENT}. The rows are the contract's, written here. The
 * code on the wire, for callers of the kit realms, is measured by the
 * conformance kit (isolation.PermissionRefusalProbe); this is the unit test of
 * the class that chooses it.
 */
class PermissionRefusalCodeTest {

    private static final Set<ScopeGrant> ONE_SCOPE = Set.of(
        new ScopeGrant(UUID.fromString("00000000-0000-0000-0000-00000000d011"), "a-scope"));

    @Test
    void a_call_that_sees_no_scope_of_the_worklist_is_answered_as_not_found() {
        assertThat(PermissionRefusal.of(Optional.empty()).reason())
            .as("no facts").isEqualTo(WorklistException.Reason.SCOPE_UNRESOLVED);
        assertThat(PermissionRefusal.of(facts(Set.of(), ONE_SCOPE)).reason())
            .as("no permission at all").isEqualTo(WorklistException.Reason.SCOPE_UNRESOLVED);
        assertThat(PermissionRefusal.of(facts(Set.of("memory.entry.read",
                "dispatch.instance.read"), ONE_SCOPE)).reason())
            .as("permissions of other services alone")
            .isEqualTo(WorklistException.Reason.SCOPE_UNRESOLVED);
        assertThat(PermissionRefusal.of(facts(Set.of("worklist.view.read"), Set.of())).reason())
            .as("no scope it may address").isEqualTo(WorklistException.Reason.SCOPE_UNRESOLVED);
    }

    @Test
    void a_call_whose_permissions_here_are_to_read_only_is_told_so() {
        WorklistException refused = PermissionRefusal.of(
            facts(Set.of("worklist.view.read", "memory.entry.read"), ONE_SCOPE));

        assertThat(refused.reason()).isEqualTo(WorklistException.Reason.SCOPE_READ_ONLY);
        assertThat(refused.offenders())
            .as("the row SCOPE_READ_ONLY of the shared code table names no member beside attempted")
            .isEmpty();
    }

    @Test
    void every_other_call_holding_a_permission_here_is_told_its_role_is_insufficient() {
        assertThat(PermissionRefusal.of(facts(Set.of("worklist.item.create",
                "worklist.item.update", "worklist.item.tag"), ONE_SCOPE)).reason())
            .as("the item author, refused a read or an act on the plan")
            .isEqualTo(WorklistException.Reason.ROLE_INSUFFICIENT);
        assertThat(PermissionRefusal.of(facts(Set.of("worklist.view.read",
                "worklist.item.tag"), ONE_SCOPE)).reason())
            .as("reading and one write beside it is more than read permissions only")
            .isEqualTo(WorklistException.Reason.ROLE_INSUFFICIENT);
    }

    private static Optional<CallFacts> facts(Set<String> permissions, Set<ScopeGrant> scopes) {
        return Optional.of(new CallFacts("a-subject", Optional.empty(), Set.of(), permissions,
            scopes, UUID.fromString("00000000-0000-0000-0000-00000000d001"), "a-client",
            new AuthenticationContext("", "", Instant.EPOCH)));
    }
}
