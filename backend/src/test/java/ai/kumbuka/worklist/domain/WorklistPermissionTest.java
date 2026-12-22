/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.domain.OpenCallService.Call;
import ai.kumbuka.worklist.domain.OpenCallService.Verb;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The permission under which an answer offers a call open on an object is the
 * one the call's door declares: the table of the permission catalogue (A.3.3,
 * N5), written here call by call and never read from the mapping. The
 * transitions of an item and its addendum stand under the catalogue's interim
 * rows until each has a permission of its own (REA-0011 S15). What is
 * offered is decided from it, never what is allowed.
 */
class WorklistPermissionTest {

    private static final String VIEW_READ = "worklist.view.read";
    private static final String ITEM_UPDATE = "worklist.item.update";
    private static final String ITEM_WITHDRAW = "worklist.item.withdraw";
    private static final String ITEM_TAG = "worklist.item.tag";
    private static final String PLAN_UPDATE = "worklist.plan.update";
    private static final String PLAN_CLOSE = "worklist.plan.close";

    @Test
    void each_open_call_is_offered_under_the_permission_its_door_declares() {
        Map<Call, String> table = new LinkedHashMap<>();
        table.put(new Call(Verb.READ, Selector.ITEM, 1L, null), VIEW_READ);
        table.put(new Call(Verb.READ, Selector.ITERATION, 1L, 2L), VIEW_READ);
        table.put(new Call(Verb.READ, Selector.WORKSTREAM, 1L, null), VIEW_READ);
        // history reads under the door of read (REA-0019 D7).
        table.put(new Call(Verb.HISTORY, Selector.ITEM, 1L, null), VIEW_READ);
        table.put(new Call(Verb.UPDATE, Selector.ITEM, 1L, null), ITEM_UPDATE);
        table.put(new Call(Verb.UPDATE, Selector.ITERATION, 1L, null), PLAN_UPDATE);
        table.put(new Call(Verb.UPDATE, Selector.MILESTONE, 1L, null), PLAN_UPDATE);
        table.put(new Call(Verb.UPDATE, Selector.ITERATION, 1L, 2L), PLAN_UPDATE);
        table.put(new Call(Verb.CLOSE, Selector.ITERATION, 1L, null), PLAN_CLOSE);
        table.put(new Call(Verb.CLOSE, Selector.MILESTONE, 1L, null), PLAN_CLOSE);
        table.put(new Call(Verb.CLOSE, Selector.ITEM, 1L, null), ITEM_UPDATE);
        table.put(new Call(Verb.SUBMIT, Selector.ITEM, 1L, null), ITEM_UPDATE);
        table.put(new Call(Verb.START, Selector.ITEM, 1L, null), ITEM_UPDATE);
        table.put(new Call(Verb.RETURN, Selector.ITEM, 1L, null), ITEM_UPDATE);
        table.put(new Call(Verb.ADDENDUM, Selector.ITEM, 1L, null), ITEM_UPDATE);
        table.put(new Call(Verb.DISCARD, Selector.ITEM, 1L, null), ITEM_WITHDRAW);
        table.put(new Call(Verb.ADVANCE, Selector.ITERATION, null, null), PLAN_UPDATE);
        table.put(new Call(Verb.PLAN, Selector.ITERATION, 1L, null), PLAN_UPDATE);
        table.put(new Call(Verb.PLAN, Selector.ITERATION, 1L, 2L), PLAN_UPDATE);
        table.put(new Call(Verb.UNPLAN, Selector.ITERATION, 1L, 2L), PLAN_UPDATE);
        table.put(new Call(Verb.RELATE, Selector.ITEM, 1L, null), ITEM_UPDATE);
        table.put(new Call(Verb.UNRELATE, Selector.ITEM, 1L, null), ITEM_UPDATE);
        table.put(new Call(Verb.BOOK, Selector.ITEM, 1L, null), ITEM_UPDATE);
        table.put(new Call(Verb.TAG_ATTACH, Selector.ITEM, 1L, null), ITEM_TAG);
        table.put(new Call(Verb.TAG_DETACH, Selector.ITEM, 1L, null), ITEM_TAG);

        assertThat(table.keySet().stream().map(Call::verb).distinct().toList())
            .as("the table names every verb an answer offers")
            .containsExactlyInAnyOrder(Verb.values());
        List<String> offences = table.entrySet().stream()
            .filter(row -> !row.getValue().equals(WorklistPermission.of(row.getKey())))
            .map(row -> row.getKey() + " is offered under " + WorklistPermission.of(row.getKey())
                + "; its door declares " + row.getValue())
            .toList();
        assertThat(offences)
            .as("an answer offers a call where the permission its door declares is held")
            .isEmpty();
    }
}
