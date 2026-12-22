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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * The tree of a field with members, written as elements and read back, in the
 * domain alone (REA-0027 D2, D22, D24, D25): the kind of each element follows
 * from the structure of the declaration, never from the name of a type; a
 * member not sent has no element and an empty list stays a list; a tree that
 * does not fit stops with an internal error naming no value. Every
 * expectation is a literal written here.
 */
class FieldTreeTest {

    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf28");
    private static final String UNFIT = "zz-unfit-4417";

    /**
     * The declaration: a field {@code contacts} marked many, whose members are
     * {@code name}, {@code phones} marked many and {@code address}, whose
     * member is {@code city}. The types are deliberately not record: the kind
     * follows from the structure alone.
     */
    private final ControlField contacts = field(1, "contacts", "text", true, null);
    private final ControlField name = field(2, "name", "text", false, 1L);
    private final ControlField phones = field(3, "phones", "text", true, 1L);
    private final ControlField address = field(4, "address", "date", false, 1L);
    private final ControlField city = field(5, "city", "text", false, 4L);
    private final ControlField tags = field(6, "tags", "text", true, null);
    private final DeclaredVersion version = version(contacts, name, phones, address, city, tags);

    @Test
    void the_kind_of_each_element_follows_from_the_structure_of_the_declaration() {
        List<ItemFieldListElement> written = write(contacts, tree());

        assertThat(lines(written))
            .as("kind member parent ordinal type value, in the order written")
            .containsExactly(
                "record - - 0 text -",
                "value name 0 0 text Ada",
                "list phones 0 1 text -",
                "record address 0 2 date -",
                "value city 3 0 text Berlin",
                "record - - 1 text -",
                "value name 5 0 text Bob");
        assertThat(new FieldTree(version).read(contacts, written))
            .as("read back as it was written: the empty list a list, the missing member absent")
            .isEqualTo(tree());
        assertThat(version.heldAsList(address)).isTrue();
        assertThat(version.hasMembers(tags)).isFalse();
    }

    @Test
    void a_field_without_members_marked_many_is_written_as_values_at_the_top() {
        CheckedNode values = new CheckedNode.Items(List.of(value("x"), value("y")));
        List<ItemFieldListElement> written = write(tags, values);
        assertThat(lines(written)).containsExactly("value - - 0 text x", "value - - 1 text y");
        assertThat(new FieldTree(version).read(tags, written)).isEqualTo(values);
    }

    @Test
    void a_tree_that_does_not_fit_stops_with_an_internal_error_that_names_no_value() {
        List<CheckedNode> unfit = List.of(
            value(UNFIT),
            new CheckedNode.Items(List.of(value(UNFIT))),
            new CheckedNode.Items(List.of(members("city", value(UNFIT)))),
            new CheckedNode.Items(List.of(members("phones", value(UNFIT)))),
            new CheckedNode.Items(List.of(members("address", value(UNFIT)))),
            new CheckedNode.Items(List.of(members("name", members("city", value(UNFIT))))));
        for (CheckedNode tree : unfit) {
            IllegalStateException thrown = catchThrowableOfType(IllegalStateException.class,
                () -> write(contacts, tree));
            assertThat(thrown).as("%s", tree).isNotNull();
            assertThat(thrown.getMessage()).startsWith("the type check admitted a tree that "
                + "does not fit the declaration").doesNotContain(UNFIT).doesNotContain("city");
        }
    }

    // -----------------------------------------------------------------------

    /** Two contacts: one with an empty list of phones and an address, one with a name alone. */
    private static CheckedNode tree() {
        return new CheckedNode.Items(List.of(
            members("name", value("Ada"), "phones", new CheckedNode.Items(List.of()),
                "address", members("city", value("Berlin"))),
            members("name", value("Bob"))));
    }

    private List<ItemFieldListElement> write(ControlField field, CheckedNode tree) {
        ItemFieldList list = new ItemFieldList();
        list.scopeId = SCOPE;
        list.id = 100L;
        list.actId = 1L;
        list.controlFieldId = field.id;
        list.valueType = field.type;
        List<ItemFieldListElement> written = new ArrayList<>();
        new FieldTree(version).write(list, field, tree, element -> {
            element.id = 1000L + written.size();
            written.add(element);
            return element;
        });
        return written;
    }

    private List<String> lines(List<ItemFieldListElement> written) {
        Map<Long, Integer> places = new HashMap<>();
        Map<Long, String> names = new HashMap<>();
        version.fields().forEach(field -> names.put(field.id, field.name));
        List<String> lines = new ArrayList<>();
        for (ItemFieldListElement element : written) {
            places.put(element.id, places.size());
            lines.add(String.join(" ", element.kind.name().toLowerCase(java.util.Locale.ROOT),
                element.memberFieldId == null ? "-" : names.get(element.memberFieldId),
                element.parentElementId == null ? "-"
                    : String.valueOf(places.get(element.parentElementId)),
                String.valueOf(element.ordinal), element.valueType,
                element.kind == ElementKind.VALUE ? element.typed().textValue() : "-"));
        }
        return lines;
    }

    private static CheckedNode value(String text) {
        return new CheckedNode.Value(TypedValue.ofText(text));
    }

    private static CheckedNode members(Object... pairs) {
        Map<String, CheckedNode> members = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            members.put((String) pairs[i], (CheckedNode) pairs[i + 1]);
        }
        return new CheckedNode.Members(members);
    }

    private static ControlField field(long id, String name, String type, boolean many,
                                      @Nullable Long parent) {
        ControlField field = new ControlField();
        field.id = id;
        field.scopeId = SCOPE;
        field.definitionVersionId = 1L;
        field.name = name;
        field.type = type;
        field.many = many;
        field.parentFieldId = parent;
        return field;
    }

    private static DeclaredVersion version(ControlField... fields) {
        ItemType type = new ItemType();
        type.id = 1L;
        type.name = "dossier";
        TypeSchemaVersion version = new TypeSchemaVersion();
        version.id = 1L;
        version.itemTypeId = 1L;
        version.version = 1;
        version.state = TypeSchemaVersion.ACTIVE;
        version.createdAt = java.time.Instant.EPOCH;
        return new DeclaredVersion(type, version, List.of(fields), List.of(), List.of());
    }
}
