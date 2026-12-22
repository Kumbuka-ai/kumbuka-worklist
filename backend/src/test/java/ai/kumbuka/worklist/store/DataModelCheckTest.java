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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The check of Part 1 of the data model document ({@link DataModelCheck#againstCatalog})
 * on a catalogue and a document written out here: what it reports when the two
 * disagree, and that the reading of Part 1 refuses a line it cannot read. The
 * real document against the real line is {@link DataModelDocumentIT}.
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

        Keys:

        - primary key (`id`);
        - unique (`tenant_id`, `scope_id`, `name`);
        - foreign key (`tenant_id`, `scope_id`) to `scope_usage` (`tenant_id`, `scope_id`) on delete cascade, so a type falls with its scope;
        - unique index over (`tenant_id, name`) where `(name <> ''::text)`.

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
    void a_wrong_type_is_reported() {
        String document = DOCUMENT.replace("| `name` | `text` | yes |", "| `name` | `varchar` | yes |");

        assertThat(DataModelCheck.againstCatalog(catalog(), DataModelDocument.parse(document)))
            .containsExactly(
                "the column item_type.name is of the type text, the document says varchar");
    }

    @Test
    void a_wrong_requirement_is_reported() {
        String document = DOCUMENT.replace("| `name` | `text` | yes |", "| `name` | `text` | no |");

        assertThat(DataModelCheck.againstCatalog(catalog(), DataModelDocument.parse(document)))
            .containsExactly("the column item_type.name is required, the document says no");
    }

    /** The red probe of the keys: a key of the line the document does not state. */
    @Test
    void a_key_missing_from_the_document_is_reported() {
        String document = DOCUMENT.replace("- unique (`tenant_id`, `scope_id`, `name`);\n", "");

        assertThat(DataModelCheck.againstCatalog(catalog(), DataModelDocument.parse(document)))
            .containsExactly("the table item_type has the key unique (tenant_id, scope_id, name), "
                + "which the document does not state");
    }

    /** The red probe of the keys: a key the document states otherwise than the line has it. */
    @Test
    void a_wrong_key_in_the_document_is_reported() {
        String document = DOCUMENT.replace("to `scope_usage` (`tenant_id`, `scope_id`) on delete "
            + "cascade", "to `scope_usage` (`scope_id`, `tenant_id`) on delete cascade");

        assertThat(DataModelCheck.againstCatalog(catalog(), DataModelDocument.parse(document)))
            .containsExactly(
                "the table item_type has the key foreign key (tenant_id, scope_id) to scope_usage "
                    + "(tenant_id, scope_id) on delete cascade, which the document does not state",
                "the document states the key foreign key (tenant_id, scope_id) to scope_usage "
                    + "(scope_id, tenant_id) on delete cascade of the table item_type, which the "
                    + "line does not have");
    }

    /** The red probe of the reading: a column row in a broken form fails with its line number. */
    @Test
    void a_column_row_in_a_broken_form_fails_with_its_line_number() {
        String document = DOCUMENT.replace("| `name` | `text` | yes | The name. |",
            "| `name` | `text` | yes | The name. |\n| `ghost` | text | no | Planted. |");

        assertThatThrownBy(() -> DataModelDocument.parse(document))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("line 15 ")
            .hasMessageContaining("`ghost`");
    }

    /** The red probe of the reading: a table heading without backticks fails with its line number. */
    @Test
    void a_table_heading_without_backticks_fails_with_its_line_number() {
        String document = DOCUMENT.replace("#### `item_type`", "#### item_type");

        assertThatThrownBy(() -> DataModelDocument.parse(document))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("line 7 ")
            .hasMessageContaining("#### item_type");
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

    private static final String KEY_TAIL = " deferrable=false deferred=false validated=true";
    private static final String INDEX_TAIL = " valid=true ready=true";

    private static StoreCatalog catalog() {
        Map<String, String> table = new TreeMap<>();
        table.put("column id", "type=bigint not_null=true default= identity=always generated=");
        table.put("column name", "type=text not_null=true default= identity= generated=");
        table.put("grant table", "INSERT,SELECT");
        table.put("grant column created_at", "UPDATE");
        table.put("row level security", "enabled=true forced=true");
        table.put("constraint item_type_pkey", "primary key: PRIMARY KEY (id)" + KEY_TAIL + INDEX_TAIL);
        table.put("constraint uq_item_type_name", "unique: UNIQUE (tenant_id, scope_id, name)"
            + KEY_TAIL + INDEX_TAIL);
        table.put("constraint fk_item_type_scope_usage", "foreign key: FOREIGN KEY (tenant_id, "
            + "scope_id) REFERENCES worklist.scope_usage(tenant_id, scope_id) ON DELETE CASCADE "
            + "on_update=a on_delete=c match=s" + KEY_TAIL);
        table.put("constraint ck_item_type_name", "check: CHECK ((length(name) > 0))" + KEY_TAIL);
        table.put("index uq_item_type_tenant_name", "CREATE UNIQUE INDEX ON worklist.item_type "
            + "USING btree (tenant_id, name) WHERE (name <> ''::text)" + INDEX_TAIL);
        table.put("index idx_item_type_scope", "CREATE INDEX ON worklist.item_type USING btree "
            + "(tenant_id, scope_id)" + INDEX_TAIL);
        Map<String, Map<String, String>> tables = new TreeMap<>();
        tables.put("item_type", table);
        return new StoreCatalog("worklist", "kumbuka_worklist", tables);
    }
}
