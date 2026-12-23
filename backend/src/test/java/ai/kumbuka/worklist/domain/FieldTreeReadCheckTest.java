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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * A stored tree is read against the declaration of its version (REA-0019
 * D17): a row under a record is held by a member declared under the field of
 * that record, a row under a list by the member of the list itself, a row at
 * the top by the field of the list, each of the kind its declaration gives
 * it. Any other row -- a member of another branch of the same version, a
 * member of another version, a list child of a foreign member, a row of the
 * wrong kind, a row no read reaches, a member twice under one record -- stops
 * the read with an internal error that names no value and no name; nothing is
 * skipped, repaired or filled in. A tree the writer wrote reads back as it was
 * written. Every expectation is a literal written here.
 */
class FieldTreeReadCheckTest {

    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000d017");
    private static final String UNFIT = "zz-unfit-4417";

    /**
     * The declaration: {@code contacts} marked many, whose members are {@code
     * name}, {@code phones} marked many and {@code address}, whose member is
     * {@code city}; {@code visits}, a member of {@code contacts} marked many
     * whose member is {@code day}; {@code tags} marked many at the top; and
     * {@code site}, not marked many, whose member is {@code label}.
     */
    private final ControlField contacts = field(1, "contacts", "text", true, null);
    private final ControlField name = field(2, "name", "text", false, 1L);
    private final ControlField phones = field(3, "phones", "text", true, 1L);
    private final ControlField address = field(4, "address", "text", false, 1L);
    private final ControlField city = field(5, "city", "text", false, 4L);
    private final ControlField visits = field(6, "visits", "text", true, 1L);
    private final ControlField day = field(7, "day", "text", false, 6L);
    private final ControlField tags = field(8, "tags", "text", true, null);
    private final ControlField site = field(9, "site", "text", false, null);
    private final ControlField label = field(10, "label", "text", false, 9L);
    private final DeclaredVersion version =
        version(contacts, name, phones, address, city, visits, day, tags, site, label);

    @Test
    void a_tree_the_writer_wrote_reads_back_as_it_was_written() {
        CheckedNode tree = new CheckedNode.Items(List.of(
            members("name", value("Ada"),
                "phones", new CheckedNode.Items(List.of(value("1"), value("2"))),
                "address", members("city", value("Berlin")),
                "visits", new CheckedNode.Items(List.of(members("day", value("d1")),
                    members()))),
            members()));
        List<ItemFieldListElement> written = write(contacts, tree);

        assertThat(new FieldTree(version).read(contacts, written)).isEqualTo(tree);
    }

    @Test
    void a_record_of_a_field_not_marked_many_the_writer_wrote_reads_back_as_it_was_written() {
        CheckedNode tree = members("label", value("north"));
        List<ItemFieldListElement> written = write(site, tree);

        assertThat(written).as("one record and its member").hasSize(2);
        assertThat(new FieldTree(version).read(site, written)).isEqualTo(tree);
    }

    @Test
    void a_member_of_another_branch_of_the_same_version_under_a_record_stops_the_read() {
        List<ItemFieldListElement> rows = List.of(
            row(10, null, null, ElementKind.RECORD, 0, null),
            row(11, 10L, city.id, ElementKind.VALUE, 0, UNFIT));

        assertRefused(contacts, rows);
    }

    @Test
    void a_list_child_held_by_a_foreign_member_stops_the_read() {
        List<ItemFieldListElement> rows = List.of(
            row(10, null, null, ElementKind.RECORD, 0, null),
            row(11, 10L, phones.id, ElementKind.LIST, 0, null),
            row(12, 11L, name.id, ElementKind.VALUE, 0, UNFIT));

        assertRefused(contacts, rows);
    }

    @Test
    void a_child_held_by_a_field_of_another_version_stops_the_read() {
        long foreign = 99L;
        assertRefused(contacts, List.of(
            row(10, null, null, ElementKind.RECORD, 0, null),
            row(11, 10L, foreign, ElementKind.VALUE, 0, UNFIT)));
        assertRefused(contacts, List.of(
            row(10, null, null, ElementKind.RECORD, 0, null),
            row(11, 10L, phones.id, ElementKind.LIST, 0, null),
            row(12, 11L, foreign, ElementKind.VALUE, 0, UNFIT)));
    }

    @Test
    void a_row_of_a_kind_its_declaration_does_not_give_stops_the_read() {
        assertRefused(contacts, List.of(
            row(10, null, null, ElementKind.RECORD, 0, null),
            row(11, 10L, name.id, ElementKind.RECORD, 0, null)));
        assertRefused(contacts, List.of(
            row(10, null, null, ElementKind.RECORD, 0, null),
            row(11, 10L, phones.id, ElementKind.VALUE, 0, UNFIT)));
        assertRefused(contacts, List.of(
            row(10, null, null, ElementKind.RECORD, 0, null),
            row(11, 10L, address.id, ElementKind.VALUE, 0, UNFIT)));
        assertRefused(contacts, List.of(row(10, null, null, ElementKind.VALUE, 0, UNFIT)));
        assertRefused(contacts, List.of(row(10, null, null, ElementKind.LIST, 0, null)));
        assertRefused(tags, List.of(row(10, null, null, ElementKind.RECORD, 0, null)));
    }

    @Test
    void a_row_at_the_top_that_holds_a_member_stops_the_read() {
        assertRefused(tags, List.of(row(10, null, tags.id, ElementKind.VALUE, 0, UNFIT)));
    }

    @Test
    void a_row_no_read_reaches_stops_the_read() {
        assertRefused(contacts, List.of(
            row(10, null, null, ElementKind.RECORD, 0, null),
            row(11, 77L, name.id, ElementKind.VALUE, 0, UNFIT)));
    }

    @Test
    void a_member_twice_under_one_record_stops_the_read() {
        assertRefused(contacts, List.of(
            row(10, null, null, ElementKind.RECORD, 0, null),
            row(11, 10L, name.id, ElementKind.VALUE, 0, "first"),
            row(12, 10L, name.id, ElementKind.VALUE, 1, UNFIT)));
    }

    // -----------------------------------------------------------------------

    private void assertRefused(ControlField field, List<ItemFieldListElement> rows) {
        IllegalStateException thrown = catchThrowableOfType(IllegalStateException.class,
            () -> new FieldTree(version).read(field, rows));
        assertThat(thrown).as("the read of %s stops", lines(rows)).isNotNull();
        assertThat(thrown.getMessage()).as("no value and no name in %s", thrown.getMessage())
            .doesNotContain(UNFIT).doesNotContain("first");
        for (String declared : List.of("contacts", "name", "phones", "address", "city",
                "visits", "day", "tags", "site", "label")) {
            assertThat(thrown.getMessage()).as("no declared name in %s", thrown.getMessage())
                .doesNotContain(declared);
        }
    }

    private static List<String> lines(List<ItemFieldListElement> rows) {
        return rows.stream().map(row -> row.id + "<" + row.parentElementId + " member "
            + row.memberFieldId + " " + row.kind).toList();
    }

    /** One stored row of the list of {@code contacts} or {@code tags}, as the store hands it out. */
    private ItemFieldListElement row(long id, @Nullable Long parent, @Nullable Long member,
                                     ElementKind kind, int ordinal, @Nullable String text) {
        ItemFieldListElement element = new ItemFieldListElement();
        element.scopeId = SCOPE;
        element.id = id;
        element.fieldListId = 100L;
        element.controlFieldId = 1L;
        element.parentElementId = parent;
        element.memberFieldId = member;
        element.kind = kind;
        element.ordinal = ordinal;
        element.valueType = "text";
        element.textValue = text;
        return element;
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
