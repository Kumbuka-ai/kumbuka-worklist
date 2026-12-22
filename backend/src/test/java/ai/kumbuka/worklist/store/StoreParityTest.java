/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import ai.kumbuka.worklist.store.StoreParity.Allowed;
import ai.kumbuka.worklist.store.StoreParity.Difference;
import ai.kumbuka.worklist.store.StoreParity.Outcome;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The comparison of {@link StoreParity} on catalogues written out here, without
 * a database: what the translation of names turns into the dispatch side's
 * text, what it leaves as a difference, and how the list of admitted
 * differences is held to the differences found.
 */
class StoreParityTest {

    private static final Map<String, String> ONE_PAIR = Map.of("item_field_list", "field_list");

    private static final String POLICY = "command=* permissive=true roles=public "
        + "using=(tenant_id = x) check=(tenant_id = x)";

    @Test
    void a_rename_of_table_and_formed_names_is_no_difference() {
        StoreCatalog worklist = catalog("worklist", Map.of(
            "item_field_list", table(
                "column act_id", "type=bigint not_null=true default= identity= generated=",
                "constraint fk_item_field_list_item_act", "foreign key: FOREIGN KEY (tenant_id, "
                    + "scope_id, act_id) REFERENCES worklist.item_act(tenant_id, scope_id, id)",
                "policy item_field_list_tenant_isolation", POLICY)));
        StoreCatalog dispatch = catalog("dispatch", Map.of(
            "field_list", table(
                "column act_id", "type=bigint not_null=true default= identity= generated=",
                "constraint fk_field_list_act", "foreign key: FOREIGN KEY (tenant_id, "
                    + "scope_id, act_id) REFERENCES dispatch.act(tenant_id, scope_id, id)",
                "policy field_list_tenant_isolation", POLICY)));

        assertThat(StoreParity.differences(worklist, dispatch, ONE_PAIR)).isEmpty();
    }

    @Test
    void a_column_is_never_renamed_and_a_type_is_compared() {
        StoreCatalog worklist = catalog("worklist", Map.of("item_field_list", table(
            "column item_type_id", "type=bigint not_null=true default= identity= generated=",
            "column value_type", "type=character varying not_null=true default= identity= "
                + "generated=")));
        StoreCatalog dispatch = catalog("dispatch", Map.of("field_list", table(
            "column selector_id", "type=bigint not_null=true default= identity= generated=",
            "column value_type", "type=text not_null=true default= identity= generated=")));

        assertThat(StoreParity.differences(worklist, dispatch, ONE_PAIR))
            .extracting(Difference::subject)
            .containsExactly("column item_type_id", "column selector_id", "column value_type");
    }

    @Test
    void an_admitted_difference_passes_and_an_entry_without_one_fails() {
        StoreCatalog worklist = catalog("worklist", Map.of("item_field_list", table(
            "column extra", "type=bigint not_null=true default= identity= generated=")));
        StoreCatalog dispatch = catalog("dispatch", Map.of("field_list", table()));
        List<Allowed> allowed = List.of(
            new Allowed("item_field_list", "column extra", "source", "reason"),
            new Allowed("item_field_list", "column gone", "source", "reason"));

        Outcome outcome = StoreParity.compare(worklist, dispatch, allowed, ONE_PAIR);

        assertThat(outcome.unadmitted()).isEmpty();
        assertThat(outcome.unmatched()).extracting(Allowed::subject).containsExactly("column gone");
        assertThat(outcome.clean()).isFalse();
    }

    @Test
    void a_compared_table_missing_from_its_line_fails_loud() {
        StoreCatalog empty = catalog("worklist", Map.of());
        assertThatThrownBy(() -> StoreParity.differences(empty, catalog("dispatch", Map.of())))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("item_type | selector");
    }

    @Test
    void the_translation_replaces_whole_parts_of_a_name_and_the_longest_first() {
        assertThat(StoreParity.translateSubject("constraint uq_item_field_list_element_list_id"))
            .isEqualTo("constraint uq_field_list_element_list_id");
        assertThat(StoreParity.translateSubject("index uq_type_schema_version_active"))
            .isEqualTo("index uq_definition_version_active");
        assertThat(StoreParity.translateSubject("column item_type_id"))
            .as("a column keeps its name").isEqualTo("column item_type_id");
        assertThat(StoreParity.translateValue("REFERENCES worklist.item_type(tenant_id, id)"))
            .isEqualTo("REFERENCES dispatch.selector(tenant_id, id)");
        assertThat(StoreParity.translateValue("(item_type_id) worklist.item(id)"))
            .as("an unpaired table keeps its name, only the schema is translated")
            .isEqualTo("(item_type_id) dispatch.item(id)");
    }

    // ------------------------------------------------------------------

    private static StoreCatalog catalog(String schema, Map<String, Map<String, String>> tables) {
        return new StoreCatalog(schema, "role", new TreeMap<>(tables));
    }

    private static Map<String, String> table(String... entries) {
        Map<String, String> table = new TreeMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            table.put(entries[i], entries[i + 1]);
        }
        return table;
    }
}
