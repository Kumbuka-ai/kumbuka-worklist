/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The check of Part 1 of the data model document ({@link DataModelCheck#againstCatalog})
 * on a catalogue and a document written out here: what it reports when the two
 * disagree. The real document against the real line is {@link DataModelDocumentIT}.
 */
class DataModelCheckTest {

    private static final String DOCUMENT = """
        # The data model

        ## Part 1: the tables

        ### V3: item types

        #### `item_type`

        A type of item.

        | Column | Type | Required | Meaning |
        |---|---|---|---|
        | `id` | `bigint` | yes | The identity. |
        | `name` | `text` | yes | The name. |

        | Grant to `kumbuka_worklist` | Privileges |
        |---|---|
        | table | `SELECT, INSERT` |
        | column `created_at` | `UPDATE` |

        ## Part 2: a proposal
        """;

    @Test
    void a_document_that_states_the_catalogue_has_no_finding() {
        assertThat(DataModelCheck.againstCatalog(catalog(), DataModelDocument.parse(DOCUMENT)))
            .isEmpty();
    }

    /** The red probe: a column of the line the document does not describe. */
    @Test
    void a_column_missing_from_the_document_is_reported() {
        StoreCatalog planted = catalog();
        planted.tables().get("item_type").put("column created_at",
            "type=timestamp with time zone not_null=true default= identity= generated=");

        assertThat(DataModelCheck.againstCatalog(planted, DataModelDocument.parse(DOCUMENT)))
            .containsExactly("the column item_type.created_at is not in the document");
    }

    @Test
    void a_column_the_line_does_not_have_is_reported() {
        String document = DOCUMENT.replace("| `name` | `text` | yes | The name. |",
            "| `name` | `text` | yes | The name. |\n| `colour` | `text` | no | Planted. |");

        assertThat(DataModelCheck.againstCatalog(catalog(), DataModelDocument.parse(document)))
            .containsExactly("the document describes a column item_type.colour the line does "
                + "not have");
    }

    @Test
    void a_wrong_type_and_a_wrong_requirement_are_reported() {
        String document = DOCUMENT.replace("| `name` | `text` | yes |", "| `name` | `varchar` | no |");

        assertThat(DataModelCheck.againstCatalog(catalog(), DataModelDocument.parse(document)))
            .containsExactly(
                "the column item_type.name is of the type text, the document says varchar",
                "the column item_type.name is required, the document says no");
    }

    @Test
    void a_table_on_one_side_only_is_reported() {
        StoreCatalog planted = catalog();
        planted.tables().put("item_planted", new TreeMap<>());

        assertThat(DataModelCheck.againstCatalog(planted, DataModelDocument.parse(DOCUMENT)))
            .containsExactly("the table item_planted is not in the document");
    }

    @Test
    void a_privilege_other_than_the_document_states_is_reported() {
        StoreCatalog planted = catalog();
        planted.tables().get("item_type").put("grant table", "DELETE,INSERT,SELECT");
        planted.tables().get("item_type").remove("grant column created_at");

        assertThat(DataModelCheck.againstCatalog(planted, DataModelDocument.parse(DOCUMENT)))
            .containsExactly(
                "the runtime role holds [] on item_type column created_at, the document says "
                    + "[UPDATE]",
                "the runtime role holds [DELETE,INSERT,SELECT] on item_type table, the document "
                    + "says [INSERT,SELECT]");
    }

    private static StoreCatalog catalog() {
        Map<String, String> table = new TreeMap<>();
        table.put("column id", "type=bigint not_null=true default= identity=always generated=");
        table.put("column name", "type=text not_null=true default= identity= generated=");
        table.put("grant table", "INSERT,SELECT");
        table.put("grant column created_at", "UPDATE");
        table.put("row level security", "enabled=true forced=true");
        Map<String, Map<String, String>> tables = new TreeMap<>();
        tables.put("item_type", table);
        return new StoreCatalog("worklist", "kumbuka_worklist", tables);
    }
}
