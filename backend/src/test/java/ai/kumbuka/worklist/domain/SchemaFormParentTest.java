/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The form of {@code parent} on an entry of {@code fields.schema} (REA-0027
 * D7, D22), and the community default of the check of a definition that
 * refuses it: a parent is the position of an earlier entry of the same list,
 * a whole number from 0; a name is unique among the entries of one parent;
 * the community build refuses an entry with a parent as mistyped and an
 * entry with a member it does not know as undeclared, in the order of the
 * entries. Every expectation is a literal written here.
 */
class SchemaFormParentTest {

    private static final String SENT = "zz_sent_name_4417";

    /** The members the community build adds to an entry: none. */
    private static final Set<String> NONE = Set.of();

    @Test
    void a_parent_is_read_as_the_position_of_an_earlier_entry() {
        SchemaDraft read = SchemaForm.read(version(
            entry("site", "record", null),
            entry("label", "text", 0),
            entry("visits", "record", BigInteger.ONE),
            entry("day", "date", new BigDecimal("2")),
            entry("note", "text", 0L)), NONE).draft();

        assertThat(read.schema()).extracting(SchemaDraft.Entry::parent)
            .containsExactly(null, 0, 1, 2, 0);
        assertThat(read.added()).as("parent is a member the form reads, not one it passes on")
            .allSatisfy(added -> assertThat(added).isEmpty());
    }

    @Test
    void a_parent_that_is_no_earlier_position_is_argument_invalid_at_its_path() {
        List<@Nullable Object> refused = new ArrayList<>(List.of(1, 2, -1, "0",
            new BigDecimal("0.5"), new BigDecimal("1.0"), true, Map.of(), List.of(0)));
        for (Object parent : refused) {
            WorklistException thrown = catchThrowableOfType(WorklistException.class, () ->
                SchemaForm.read(version(entry("holder", "text", null), entry(SENT, "text",
                    parent)), NONE));
            assertThat(thrown).as("parent %s", parent).isNotNull();
            assertThat(thrown.reason()).as("parent %s", parent)
                .isEqualTo(WorklistException.Reason.ARGUMENT_INVALID);
            assertThat(thrown.offenders()).containsExactly("fields.schema[1].parent");
        }
    }

    /**
     * A decimal whose magnitude cannot be a position of the list is refused at
     * the path of its parent without being expanded into its digits: {@code
     * 1E+999999999} is a few bytes on the wire and a billion digits as a whole
     * number, beyond the range of a {@code BigInteger}, and {@code 1E+100000000}
     * a hundred million digits within it. A decimal with scale 0 that is a
     * position is still taken.
     */
    @Test
    void a_decimal_parent_beyond_every_position_is_refused_without_expanding_it() {
        for (String parent : List.of("1E+100000000", "1E+999999999",
                "-1E+999999999", "1E+10")) {
            WorklistException thrown = assertTimeoutPreemptively(Duration.ofSeconds(1), () ->
                catchThrowableOfType(WorklistException.class, () ->
                    SchemaForm.read(version(entry("holder", "text", null), entry(SENT, "text",
                        new BigDecimal(parent))), NONE)), "parent " + parent + " is read at once");
            assertThat(thrown).as("parent %s", parent).isNotNull();
            assertThat(thrown.reason()).as("parent %s", parent)
                .isEqualTo(WorklistException.Reason.ARGUMENT_INVALID);
            assertThat(thrown.offenders()).as("parent %s", parent)
                .containsExactly("fields.schema[1].parent");
        }

        SchemaDraft read = SchemaForm.read(version(entry("site", "record", null),
            entry("visits", "record", 0), entry("day", "date", new BigDecimal("1E+0"))), NONE)
            .draft();
        assertThat(read.schema()).extracting(SchemaDraft.Entry::parent)
            .as("1E+0 at position 2 is the position 1").containsExactly(null, 0, 1);
    }

    @Test
    void a_name_is_unique_among_the_entries_of_one_parent() {
        SchemaDraft read = SchemaForm.read(version(
            entry("name", "text", null),
            entry("contacts", "record", null),
            entry("name", "text", 1),
            entry("address", "record", 1),
            entry("name", "text", 3)), NONE).draft();
        assertThat(read.schema()).extracting(SchemaDraft.Entry::name)
            .as("one name under three parents, the top included")
            .containsExactly("name", "contacts", "name", "address", "name");

        WorklistException twice = catchThrowableOfType(WorklistException.class, () ->
            SchemaForm.read(version(entry("contacts", "record", null), entry("name", "text", 0),
                entry("name", "text", 0)), NONE));
        assertThat(twice.reason()).isEqualTo(WorklistException.Reason.ARGUMENT_INVALID);
        assertThat(twice.offenders()).as("the second name under the same parent")
            .containsExactly("fields.schema[2].name");

        WorklistException atTheTop = catchThrowableOfType(WorklistException.class, () ->
            SchemaForm.read(version(entry("name", "text", null), entry("name", "text", null)),
                NONE));
        assertThat(atTheTop.offenders()).as("and at the top, as before")
            .containsExactly("fields.schema[1].name");
    }

    /**
     * The parent is refused by the community check and the unknown member by
     * the core, which hands it to no check (REA-0019 D18); the answers of the
     * community build are the same, in the same order.
     */
    @Test
    void the_community_build_refuses_a_parent_as_mistyped_and_an_unknown_member_as_undeclared() {
        Map<String, Object> unknown = entry("loose", "text", null);
        unknown.put(SENT, true);
        SchemaForm.Read read = SchemaForm.read(version(
            entry("holder", "text", null),
            entry("member", "text", 0),
            unknown,
            entry("box", "record", null)), NONE);

        assertThat(read.refusals(new CommunityControlFieldTypeCheck()
                .definitionRefusals(read.draft())))
            .as("in the order of the entries, each by its position and code")
            .extracting(refusal -> refusal.code() + " " + refusal.path())
            .containsExactly("CONTRACT_FIELD_MISTYPED fields.schema[1]",
                "CONTRACT_FIELD_UNDECLARED fields.schema[2]",
                "CONTRACT_FIELD_MISTYPED fields.schema[3]");
    }

    private static Map<String, Object> version(Map<?, ?>... entries) {
        return Map.of("schema", List.of(entries), "enumerations", List.of());
    }

    private static Map<String, Object> entry(String name, String type, @Nullable Object parent) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("type", type);
        if (parent != null) {
            entry.put("parent", parent);
        }
        return entry;
    }
}
