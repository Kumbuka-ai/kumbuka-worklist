/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.architecture;

import ai.kumbuka.worklist.platform.SystemRoles;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The community edition's role mapping is the permission catalogue's table,
 * and nothing beside it.
 *
 * <p>The expectation is {@link #CATALOGUE}, the rows of the platform's
 * permission catalogue that carry a permission of this service, written here
 * role by role from the catalogue and never read from the mapping: permission
 * catalogue, platform-specs commit {@value #CATALOGUE_COMMIT}, sections A.3.3
 * (the permissions of the worklist and the verbs they serve), A.4.2 (the
 * owner, the whole registry) and A.4.3 (the roles in a scope). Three
 * statements are held against it:
 *
 * <ol>
 *   <li>every role of the table grants exactly the permissions of its row;</li>
 *   <li>the roles the catalogue gives no permission of this service -- the
 *       administration role, the member role, the roles of the other services
 *       -- grant none;</li>
 *   <li>the mapping names no role beyond the table, so every other role a
 *       token carries grants nothing here.</li>
 * </ol>
 *
 * <p>The permissions (A.3.3): {@code worklist.view.read}, {@code
 * worklist.item.create}, {@code worklist.item.update}, {@code
 * worklist.item.withdraw}, {@code worklist.item.claim}, {@code
 * worklist.item.accept}, {@code worklist.item.tag}, {@code
 * worklist.plan.create}, {@code worklist.plan.update}, {@code
 * worklist.plan.close}, {@code worklist.vocabulary.manage}. {@code
 * platform.tag.read}, which the reader role carries beside them, belongs to
 * the platform service and not here. Which door declares which is held by
 * {@code FacadeConformanceTest}.
 *
 * <p>{@code worklist.vocabulary.manage} addresses a scope, and no scope role
 * carries it: of the system roles the owner alone holds it, with the whole
 * registry. {@code worklist-personal}, which holds it with every {@code
 * worklist.*} permission, is an own role of a tenant (A.4.4) and no system
 * role; the community edition maps none of those, so it stays outside this
 * table, as a role the mapping must not name.
 */
class PermissionCatalogueTest {

    /** The commit of platform-specs whose catalogue this table is taken from. */
    static final String CATALOGUE_COMMIT = "823c5952df5f69ffcc32a76918d2d0cc23066c02";

    private static final String VIEW_READ = "worklist.view.read";
    private static final String ITEM_CREATE = "worklist.item.create";
    private static final String ITEM_UPDATE = "worklist.item.update";
    private static final String ITEM_WITHDRAW = "worklist.item.withdraw";
    private static final String ITEM_CLAIM = "worklist.item.claim";
    private static final String ITEM_ACCEPT = "worklist.item.accept";
    private static final String ITEM_TAG = "worklist.item.tag";
    private static final String PLAN_CREATE = "worklist.plan.create";
    private static final String PLAN_UPDATE = "worklist.plan.update";
    private static final String PLAN_CLOSE = "worklist.plan.close";
    private static final String VOCABULARY_MANAGE = "worklist.vocabulary.manage";

    /** The roles that carry a permission of this service, and those permissions. */
    static final Map<String, Set<String>> CATALOGUE = Map.of(
        "owner", Set.of(VIEW_READ, ITEM_CREATE, ITEM_UPDATE, ITEM_WITHDRAW, ITEM_CLAIM,
            ITEM_ACCEPT, ITEM_TAG, PLAN_CREATE, PLAN_UPDATE, PLAN_CLOSE, VOCABULARY_MANAGE),
        "worklist-reader", Set.of(VIEW_READ),
        "worklist-item-author", Set.of(ITEM_CREATE, ITEM_UPDATE, ITEM_TAG),
        "worklist-planner", Set.of(ITEM_UPDATE, ITEM_WITHDRAW, ITEM_CLAIM, ITEM_ACCEPT,
            PLAN_CREATE, PLAN_UPDATE, PLAN_CLOSE));

    /**
     * Roles the catalogue gives no permission of this service: the
     * administration role, the role words a token may carry beside them, and
     * the roles of the other services, as an agent's token carries them beside
     * {@code worklist-reader}.
     */
    static final List<String> WITHOUT_A_PERMISSION_HERE = List.of("administration", "admin",
        "member", "memory-reader", "memory-author", "memory-curator", "memory-personal",
        "dispatch-reader", "dispatch-commissioner", "dispatch-decider", "dispatch-executor",
        "platform-tag-steward");

    @Test
    void the_role_mapping_is_the_catalogue_s_table() {
        assertThat(offences(SystemRoles.mapped(), SystemRoles::permissionsOf))
            .as("the community edition maps the system roles to the permissions of the "
                + "catalogue at %s and to nothing else. Change the catalogue first, then this "
                + "table and the mapping together", CATALOGUE_COMMIT)
            .isEmpty();
    }

    @Test
    void the_agent_controller_s_roles_grant_reading_and_nothing_else() {
        assertThat(SystemRoles.permissionsOf(
                List.of("dispatch-reader", "memory-reader", "worklist-reader")))
            .as("the agent controller carries the narrow cut of the catalogue (A.6.2): it "
                + "reads the worklist and writes none of it")
            .containsExactly(VIEW_READ);
    }

    /**
     * The red state, observed on every build: a planted mapping wrong in every
     * way the three statements exist for.
     */
    @Test
    void the_checks_report_each_offence_they_exist_for() {
        Map<String, Set<String>> planted = new LinkedHashMap<>();
        planted.put("owner", Set.of(VIEW_READ, ITEM_CREATE, ITEM_UPDATE, ITEM_WITHDRAW,
            ITEM_CLAIM, ITEM_ACCEPT, ITEM_TAG, PLAN_CREATE, PLAN_UPDATE, VOCABULARY_MANAGE));
        planted.put("worklist-reader", Set.of(VIEW_READ, ITEM_CREATE));
        planted.put("worklist-item-author", Set.of(ITEM_CREATE, ITEM_UPDATE, ITEM_TAG));
        planted.put("worklist-planner", Set.of(ITEM_UPDATE, ITEM_WITHDRAW, ITEM_CLAIM,
            ITEM_ACCEPT, PLAN_CREATE, PLAN_UPDATE, PLAN_CLOSE));
        planted.put("administration", Set.of(VIEW_READ));
        planted.put("worklist-personal", Set.of(VIEW_READ));

        assertThat(offences(planted.keySet(), roles -> union(planted, roles)))
            .as("RED STATE, observed: a role short of a permission of its row, a role with one "
                + "beyond it, a role the catalogue gives nothing here that grants one, and a "
                + "role the table does not have are each reported")
            .containsExactlyInAnyOrder(
                "owner grants [worklist.item.accept, worklist.item.claim, worklist.item.create, "
                    + "worklist.item.tag, worklist.item.update, worklist.item.withdraw, "
                    + "worklist.plan.create, worklist.plan.update, worklist.view.read, "
                    + "worklist.vocabulary.manage]; the "
                    + "catalogue's row is [worklist.item.accept, worklist.item.claim, "
                    + "worklist.item.create, worklist.item.tag, worklist.item.update, "
                    + "worklist.item.withdraw, worklist.plan.close, worklist.plan.create, "
                    + "worklist.plan.update, worklist.view.read, worklist.vocabulary.manage]",
                "worklist-reader grants [worklist.item.create, worklist.view.read]; the "
                    + "catalogue's row is [worklist.view.read]",
                "administration grants [worklist.view.read]; the catalogue grants it no "
                    + "permission of this service",
                "administration is mapped and is no row of the catalogue",
                "worklist-personal is mapped and is no row of the catalogue");
    }

    // -----------------------------------------------------------------------

    static List<String> offences(Set<String> mapped,
                                 Function<Collection<String>, Set<String>> grants) {
        List<String> offences = new ArrayList<>();
        CATALOGUE.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(row -> {
            Set<String> granted = grants.apply(List.of(row.getKey()));
            if (!granted.equals(row.getValue())) {
                offences.add(row.getKey() + " grants " + sorted(granted) + "; the catalogue's "
                    + "row is " + sorted(row.getValue()));
            }
        });
        for (String role : WITHOUT_A_PERMISSION_HERE) {
            Set<String> granted = grants.apply(List.of(role));
            if (!granted.isEmpty()) {
                offences.add(role + " grants " + sorted(granted) + "; the catalogue grants it "
                    + "no permission of this service");
            }
        }
        mapped.stream().filter(role -> !CATALOGUE.containsKey(role)).sorted()
            .forEach(role -> offences.add(role + " is mapped and is no row of the catalogue"));
        return offences;
    }

    private static Set<String> union(Map<String, Set<String>> mapping, Collection<String> roles) {
        Set<String> granted = new TreeSet<>();
        roles.forEach(role -> granted.addAll(mapping.getOrDefault(role, Set.of())));
        return granted;
    }

    private static List<String> sorted(Set<String> permissions) {
        return List.copyOf(new TreeSet<>(permissions));
    }
}
