/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.security.contract.CallFacts;
import ai.kumbuka.worklist.domain.WorklistException;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The code a call refused by the permission check is answered with.
 *
 * <p>The check has decided already, before the door opened, and it decided
 * no: the call does not hold the permission the door declares, or it may
 * address no scope at all. What is left is which of the service's codes says
 * so, and that is chosen here, once, for both adapters, from the same facts
 * the check read (contract C8.7). Nothing here admits a call or refuses one
 * that was admitted.
 *
 * <ul>
 *   <li>A call with no facts, with no permission of this service, or with no
 *       scope it may address sees no scope of this service, and a call that
 *       names one is answered {@code NOT_FOUND}.</li>
 *   <li>A call whose permissions here are read permissions only is told so:
 *       {@code SCOPE_READ_ONLY}.</li>
 *   <li>Every other call holds some permission of this service and not the one
 *       the door declares: {@code ROLE_INSUFFICIENT}.</li>
 * </ul>
 *
 * <p>A scope outside the call's set is no case of this class: the check answers
 * it as a scope that does not exist, and writes its reason to the log and
 * nowhere else.
 */
public final class PermissionRefusal {

    /** The prefix every permission of this service carries. */
    private static final String SERVICE = "worklist.";

    /** The act every read permission ends in. */
    private static final String READ = ".read";

    /** The argument a refusal about the addressed scope names. */
    private static final String SCOPE_ARGUMENT = "scope";

    private PermissionRefusal() {
        // One mapping and nothing to instantiate.
    }

    /** The refusal of a call the permission check refused, with the facts it read. */
    public static WorklistException of(Optional<CallFacts> facts) {
        if (facts.isEmpty()) {
            return new WorklistException(WorklistException.Reason.SCOPE_UNRESOLVED);
        }
        Set<String> held = facts.get().permissions().stream()
            .filter(permission -> permission.startsWith(SERVICE))
            .collect(Collectors.toSet());
        if (held.isEmpty() || facts.get().scopes().isEmpty()) {
            return new WorklistException(WorklistException.Reason.SCOPE_UNRESOLVED);
        }
        return held.stream().allMatch(permission -> permission.endsWith(READ))
            ? new WorklistException(WorklistException.Reason.SCOPE_READ_ONLY,
                List.of(SCOPE_ARGUMENT))
            : new WorklistException(WorklistException.Reason.ROLE_INSUFFICIENT);
    }
}
