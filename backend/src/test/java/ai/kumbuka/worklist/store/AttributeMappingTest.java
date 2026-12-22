/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Part 2 of the data model document against the attribute tables of the
 * previous line, read from its V4 and V14 ({@link OldAttributeLine}): every
 * column of {@code attribute_definition} and {@code attribute_option} and every
 * type the check of {@code attribute_definition.type} admits has a destination
 * in Part 2, or stands there as dropped, not carried or open with a reason.
 *
 * <p>The red probes plant a source column and a source type without a row,
 * on the reading of the migrations, not in the files.
 */
class AttributeMappingTest {

    @Test
    void every_source_column_of_the_previous_line_has_a_destination() throws IOException {
        List<String> findings = DataModelCheck.againstOldColumns(OldAttributeLine.read(),
            DataModelDocument.read());

        assertThat(findings).as("the findings of Part 2 on the source columns").isEmpty();
    }

    @Test
    void every_source_type_of_the_previous_line_has_a_destination() throws IOException {
        List<String> findings = DataModelCheck.againstOldTypes(OldAttributeLine.read(),
            DataModelDocument.read());

        assertThat(findings).as("the findings of Part 2 on the source types").isEmpty();
    }

    /**
     * What the reading of the two migrations finds, written out from reading
     * them: an empty reading would leave the check above with nothing to
     * check and green.
     */
    @Test
    void the_reading_of_the_previous_line_finds_its_columns() throws IOException {
        OldAttributeLine old = OldAttributeLine.read();

        assertThat(old.columns()).containsOnlyKeys("attribute_definition", "attribute_option");
        assertThat(old.columns().get("attribute_definition")).containsExactly(
            "id", "tenant_id", "scope_id", "key", "name", "description", "type", "rank",
            "sortable", "status", "created_at", "updated_at");
        assertThat(old.columns().get("attribute_option")).containsExactly(
            "id", "tenant_id", "scope_id", "definition_id", "name", "description", "rank",
            "status", "created_at", "updated_at");
    }

    /** What the reading finds of the type check, written out from reading the migrations. */
    @Test
    void the_reading_of_the_previous_line_finds_its_types() throws IOException {
        OldAttributeLine old = OldAttributeLine.read();

        assertThat(old.types()).containsExactly(
            "text", "number", "date", "boolean", "choice", "multi_choice", "item_reference",
            "text_list");
    }

    /** The red probe: a source column planted without a row in Part 2. */
    @Test
    void a_source_column_planted_without_a_destination_is_reported() throws IOException {
        OldAttributeLine read = OldAttributeLine.read();
        Map<String, Set<String>> columns = new LinkedHashMap<>();
        read.columns().forEach((table, set) -> columns.put(table, new LinkedHashSet<>(set)));
        columns.get("attribute_option").add("colour");

        List<String> findings = DataModelCheck.againstOldLine(
            new OldAttributeLine(columns, read.types()), DataModelDocument.read());

        assertThat(findings).containsExactly(
            "the source column attribute_option.colour has no row in Part 2");
    }

    /** The red probe of the types: a type planted without a row in Part 2. */
    @Test
    void a_source_type_planted_without_a_destination_is_reported() throws IOException {
        OldAttributeLine read = OldAttributeLine.read();
        Set<String> types = new LinkedHashSet<>(read.types());
        types.add("url");

        List<String> findings = DataModelCheck.againstOldLine(
            new OldAttributeLine(read.columns(), types), DataModelDocument.read());

        assertThat(findings).containsExactly("the source type url has no row in Part 2");
    }

    /** A planted later migration adding a column is read like the real ones. */
    @Test
    void a_later_statement_adds_a_column() {
        assertThat(plantedLine().columns().get("attribute_definition"))
            .containsExactly("type", "colour");
    }

    /** A planted later migration widening the type check is read like the real ones. */
    @Test
    void a_later_statement_replaces_the_type_check() {
        assertThat(plantedLine().types()).containsExactly("text", "url");
    }

    private static OldAttributeLine plantedLine() {
        return OldAttributeLine.parse(List.of("""
            -- CREATE TABLE worklist.attribute_definition (ignored, a comment)
            CREATE TABLE worklist.attribute_definition (
                id    UUID PRIMARY KEY,
                type  TEXT NOT NULL,
                CONSTRAINT ck_attribute_definition_type CHECK (type IN ('text'))
            );
            """, """
            ALTER TABLE worklist.attribute_definition
                ADD COLUMN colour TEXT;
            ALTER TABLE worklist.attribute_definition
                ADD CONSTRAINT ck_attribute_definition_type CHECK (type IN (
                    'text', 'url'));
            ALTER TABLE worklist.attribute_definition DROP COLUMN id;
            """));
    }
}
