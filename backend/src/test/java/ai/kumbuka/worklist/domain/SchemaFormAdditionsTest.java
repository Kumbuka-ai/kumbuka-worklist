/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The form check of {@code define} closes an entry of {@code fields.schema}
 * against the six members of the core and the members the build adds
 * (REA-0019 D18): an added member that arrived is handed to the type check
 * unread under its name; a member neither declares is handed to none and is
 * refused by the core as {@code CONTRACT_FIELD_UNDECLARED} at its entry; and
 * no answer of the community changes -- the type check's refusal of an entry
 * stands at that entry, and the first refusal is the first in the order of the
 * entries.
 *
 * <p>In the domain alone, with the community type check; every expectation
 * is a literal written here from the order.
 */
class SchemaFormAdditionsTest {

    /** A member no build declares. */
    private static final String STRAY = "zz_stray_member_5521";

    private static final Set<String> ORIGIN = Set.of("origin");

    @Test
    void r2_an_added_member_is_handed_on_unread_and_a_stray_one_is_not() {
        Map<String, Object> entry = entry("plain", "text");
        entry.put("origin", Map.of("from", "elsewhere"));
        entry.put(STRAY, true);

        SchemaForm.Read read = SchemaForm.read(version(entry), ORIGIN);

        assertThat(read.draft().added())
            .as("RED STATE before the change: the stray member is handed on beside the added one")
            .containsExactly(Map.of("origin", Map.of("from", "elsewhere")));
        assertThat(read.undeclared()).as("the entry that carried the stray member")
            .containsExactly(0);
    }

    @Test
    void r2_a_stray_member_is_refused_by_the_core_at_its_entry() {
        Map<String, Object> stray = entry("loose", "text");
        stray.put(STRAY, true);

        assertThat(refusals(Set.of(), entry("plain", "text"), stray))
            .as("the code and the path the community check answered for it before")
            .containsExactly("CONTRACT_FIELD_UNDECLARED fields.schema[1]");
        assertThat(SchemaForm.read(version(entry("plain", "text"), stray), Set.of())
                .draft().added())
            .as("RED STATE before the change: the stray member arrives at the check, which "
                + "is the one that refuses it")
            .allSatisfy(added -> assertThat(added).isEmpty());
    }

    @Test
    void the_community_answers_stay_in_the_order_of_the_entries() {
        Map<String, Object> stray = entry("loose", "text");
        stray.put(STRAY, true);
        Map<String, Object> strayRecord = entry("box", "record");
        strayRecord.put(STRAY, true);
        Map<String, Object> member = entry("member", "text");
        member.put("parent", 0);

        assertThat(refusals(Set.of(), entry("holder", "text"), member, stray,
                entry("box", "record")))
            .as("in the order of the entries, each by its position and code")
            .containsExactly("CONTRACT_FIELD_MISTYPED fields.schema[1]",
                "CONTRACT_FIELD_UNDECLARED fields.schema[2]",
                "CONTRACT_FIELD_MISTYPED fields.schema[3]");
        assertThat(refusals(Set.of(), strayRecord))
            .as("a record with a stray member is refused for its type, as before")
            .containsExactly("CONTRACT_FIELD_MISTYPED fields.schema[0]");
        assertThat(refusals(Set.of(), stray, entry("box", "record")))
            .containsExactly("CONTRACT_FIELD_UNDECLARED fields.schema[0]",
                "CONTRACT_FIELD_MISTYPED fields.schema[1]");
        assertThat(refusals(Set.of(), entry("box", "record"), stray))
            .containsExactly("CONTRACT_FIELD_MISTYPED fields.schema[0]",
                "CONTRACT_FIELD_UNDECLARED fields.schema[1]");
        assertThat(refusals(Set.of(), entry("plain", "text"))).isEmpty();
    }

    @Test
    void an_added_member_reaches_the_check_which_decides_on_it() {
        Map<String, Object> entry = entry("plain", "text");
        entry.put("origin", Map.of("from", "elsewhere"));

        assertThat(refusals(ORIGIN, entry))
            .as("the community check knows no added member and refuses it, at its entry")
            .containsExactly("CONTRACT_FIELD_UNDECLARED fields.schema[0]");
        assertThat(SchemaForm.read(version(entry), ORIGIN).undeclared())
            .as("the core refuses nothing of it").isEmpty();
    }

    /** The refusals of a version, the core's and the community check's, as code and path. */
    @SafeVarargs
    private static List<String> refusals(Set<String> added, Map<String, Object>... entries) {
        SchemaForm.Read read = SchemaForm.read(version(entries), added);
        return read.refusals(new CommunityControlFieldTypeCheck()
                .definitionRefusals(read.draft())).stream()
            .map(refusal -> refusal.code() + " " + refusal.path())
            .toList();
    }

    private static Map<String, Object> entry(String name, String type) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("type", type);
        return entry;
    }

    @SafeVarargs
    private static Map<String, Object> version(Map<String, Object>... entries) {
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("schema", new ArrayList<>(List.of(entries)));
        return version;
    }
}
