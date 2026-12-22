/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import io.quarkus.security.PermissionsAllowed;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The permission a door of the scope entrance hands on as the one its call
 * was checked for, which an act of the call records: the one its declaration
 * names, read from it.
 *
 * <p>The literals are those of the permission catalogue, for the doors whose
 * calls write an act and for the catalogue as a whole, and the number of the
 * doors declared today, written here and not read from the class they check.
 * The read by name is unambiguous only where every door declares one
 * permission under a name no other door carries.
 */
class ScopeEntrancePermissionTest {

    @Test
    void the_doors_of_the_calls_that_write_an_act_hand_on_the_permission_of_the_catalogue() {
        Map<String, String> expected = Map.of(
            "createItem", "worklist.item.create",
            "submit", "worklist.item.update",
            "updateItem", "worklist.item.update",
            "declareType", "worklist.schema.manage",
            "define", "worklist.schema.manage",
            "activate", "worklist.schema.manage");
        expected.forEach((door, permission) -> assertThat(ScopeEntrance.declared(door))
            .as("the door %s", door).isEqualTo(permission));
    }

    @Test
    void every_door_declares_one_permission_of_the_catalogue_under_a_name_of_its_own() {
        Set<String> catalogue = Set.of(
            "worklist.view.read",
            "worklist.item.create",
            "worklist.item.update",
            "worklist.item.withdraw",
            "worklist.item.claim",
            "worklist.item.accept",
            "worklist.item.tag",
            "worklist.plan.create",
            "worklist.plan.update",
            "worklist.plan.close",
            "worklist.vocabulary.manage",
            "worklist.schema.manage");
        Set<String> names = new HashSet<>();
        int doors = 0;
        for (Method method : ScopeEntrance.class.getDeclaredMethods()) {
            PermissionsAllowed declaration = method.getAnnotation(PermissionsAllowed.class);
            if (declaration != null) {
                doors++;
                assertThat(names.add(method.getName()))
                    .as("the name %s is the door of one method only", method.getName()).isTrue();
                assertThat(declaration.value()).as("the door %s declares one permission",
                    method.getName()).hasSize(1);
                assertThat(catalogue).as("the permission the door %s declares", method.getName())
                    .contains(declaration.value()[0]);
            }
        }
        assertThat(doors).as("the doors the entrance declares").isEqualTo(35);
    }

    @Test
    void a_name_that_is_no_door_is_refused() {
        assertThatThrownBy(() -> ScopeEntrance.declared("entered"))
            .isInstanceOf(IllegalStateException.class);
    }
}
