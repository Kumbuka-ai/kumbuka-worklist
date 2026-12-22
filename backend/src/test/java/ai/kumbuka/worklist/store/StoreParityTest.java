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

import static ai.kumbuka.worklist.store.StoreLineParityIT.foreignKey;
import static ai.kumbuka.worklist.store.StoreLineParityIT.textColumn;
import static ai.kumbuka.worklist.store.StoreParity.ABSENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The comparison of {@link StoreParity} on catalogues written out here, without
 * a database: what the translation of names turns into the dispatch side's
 * text, what it leaves as a difference, that it never makes two things one,
 * and how the list of admitted differences is held to the differences found.
 */
class StoreParityTest {

    private static final Map<String, String> ONE_PAIR = Map.of("item_field_list", "field_list");

    private static final String POLICY = "command=* permissive=true roles=public "
        + "using=(tenant_id = x) check=(tenant_id = x)";

    private static final String BIGINT = "type=bigint not_null=true default= identity= "
        + "generated= collation=";

    @Test
    void a_translated_rename_is_no_difference() {
        StoreCatalog worklist = catalog("worklist", Map.of(
            "item_field_list", table(
                "column act_id", BIGINT,
                "constraint fk_item_field_list_item_act", "foreign key: FOREIGN KEY (tenant_id, "
                    + "scope_id, act_id) REFERENCES worklist.item_act(tenant_id, scope_id, id)",
                "policy item_field_list_tenant_isolation", POLICY)));
        StoreCatalog dispatch = catalog("dispatch", Map.of(
            "field_list", table(
                "column act_id", BIGINT,
                "constraint fk_field_list_act", "foreign key: FOREIGN KEY (tenant_id, "
                    + "scope_id, act_id) REFERENCES dispatch.act(tenant_id, scope_id, id)",
                "policy field_list_tenant_isolation", POLICY)));

        assertThat(StoreParity.differences(worklist, dispatch, ONE_PAIR)).isEmpty();
    }

    @Test
    void a_column_is_never_renamed() {
        StoreCatalog worklist = catalog("worklist", Map.of("item_field_list", table(
            "column item_type_id", BIGINT)));
        StoreCatalog dispatch = catalog("dispatch", Map.of("field_list", table(
            "column selector_id", BIGINT)));

        assertThat(StoreParity.differences(worklist, dispatch, ONE_PAIR))
            .extracting(Difference::subject)
            .containsExactly("column item_type_id", "column selector_id");
    }

    @Test
    void a_column_type_is_compared() {
        StoreCatalog worklist = catalog("worklist", Map.of("item_field_list", table(
            "column value_type", "type=character varying not_null=true default= identity= "
                + "generated= collation=default")));
        StoreCatalog dispatch = catalog("dispatch", Map.of("field_list", table(
            "column value_type", textColumn(true))));

        assertThat(StoreParity.differences(worklist, dispatch, ONE_PAIR))
            .extracting(Difference::subject)
            .containsExactly("column value_type");
    }

    @Test
    void an_admitted_difference_passes() {
        Outcome outcome = StoreParity.compare(extraColumn(), catalog("dispatch",
            Map.of("field_list", table())), List.of(extraAllowed()), ONE_PAIR);

        assertThat(outcome.unadmitted()).isEmpty();
        assertThat(outcome.clean()).isTrue();
    }

    @Test
    void an_entry_no_difference_matches_fails() {
        List<Allowed> allowed = List.of(extraAllowed(),
            new Allowed("item_field_list", "column gone", BIGINT, ABSENT, "source", "reason"));

        Outcome outcome = StoreParity.compare(extraColumn(), catalog("dispatch",
            Map.of("field_list", table())), allowed, ONE_PAIR);

        assertThat(outcome.unmatched()).extracting(Allowed::subject).containsExactly("column gone");
        assertThat(outcome.clean()).isFalse();
    }

    /**
     * The red probe of the values of an entry: the same subject with another
     * worklist value than the entry names is not admitted, and the entry is
     * left unmatched.
     */
    @Test
    void an_admitted_subject_with_another_worklist_value_is_not_admitted() {
        Allowed path = admitted("item_act", "column path");
        StoreCatalog worklist = catalog("worklist", Map.of("item_act", table(
            "column path", path.worklistValue().replace("type=text", "type=character varying"))));
        StoreCatalog dispatch = catalog("dispatch", Map.of("act", table(
            "column path", path.dispatchValue())));

        Outcome outcome = StoreParity.compare(worklist, dispatch, List.of(path),
            Map.of("item_act", "act"));

        assertThat(outcome.unadmitted()).extracting(Difference::subject)
            .containsExactly("column path");
        assertThat(outcome.unmatched()).containsExactly(path);
    }

    /** The red probe of a grant: one privilege more than the entry names is not admitted. */
    @Test
    void an_admitted_grant_with_one_privilege_more_is_not_admitted() {
        Allowed grant = admitted("item_type", "grant column created_at");
        StoreCatalog worklist = catalog("worklist", Map.of("item_type", table(
            "grant column created_at", "INSERT," + grant.worklistValue())));
        StoreCatalog dispatch = catalog("dispatch", Map.of("selector", table()));

        Outcome outcome = StoreParity.compare(worklist, dispatch, List.of(grant),
            Map.of("item_type", "selector"));

        assertThat(outcome.unadmitted()).containsExactly(new Difference("item_type", "selector",
            "grant column created_at", "INSERT,UPDATE", ABSENT));
    }

    /** The red probe of a key: the columns of an admitted key in another order are not admitted. */
    @Test
    void an_admitted_key_with_its_columns_in_another_order_is_not_admitted() {
        Allowed key = admitted("item_type_act", "constraint fk_definition_act_definition_version");
        String swapped = foreignKey("tenant_id, scope_id, definition_version_id, item_type_id",
            "definition_version", "tenant_id, scope_id, id, item_type_id");
        StoreCatalog worklist = catalog("worklist", Map.of("item_type_act", table(
            "constraint fk_item_type_act_type_schema_version",
            swapped.replace("dispatch.definition_version", "worklist.type_schema_version"))));
        StoreCatalog dispatch = catalog("dispatch", Map.of("definition_act", table(
            "constraint fk_definition_act_definition_version", key.dispatchValue())));

        Outcome outcome = StoreParity.compare(worklist, dispatch, List.of(key),
            Map.of("item_type_act", "definition_act"));

        assertThat(outcome.unadmitted()).containsExactly(new Difference("item_type_act",
            "definition_act", "constraint fk_definition_act_definition_version", swapped,
            key.dispatchValue()));
    }

    @Test
    void a_compared_table_missing_from_its_line_fails_loud() {
        StoreCatalog empty = catalog("worklist", Map.of());
        assertThatThrownBy(() -> StoreParity.differences(empty, catalog("dispatch", Map.of())))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("item_type | selector");
    }

    /**
     * The red probe of the subjects: two subjects of one worklist table that
     * translate to one name would hide one behind the other, and fail loud.
     */
    @Test
    void two_subjects_translating_to_one_name_fail_loud() {
        String check = "check: CHECK ((length(btrim(name)) > 0))";
        StoreCatalog worklist = catalog("worklist", Map.of("item_type", table(
            "constraint ck_item_type_name", check,
            "constraint ck_selector_name", check)));
        StoreCatalog dispatch = catalog("dispatch", Map.of("selector", table()));
        Map<String, String> pair = Map.of("item_type", "selector");

        assertThatThrownBy(() -> StoreParity.differences(worklist, dispatch, pair))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("constraint ck_item_type_name")
            .hasMessageContaining("constraint ck_selector_name");
    }

    /**
     * The red probe of the relations: a worklist relation without a pair that
     * bears the name of a compared dispatch table is not taken for it.
     */
    @Test
    void an_unpaired_relation_named_like_a_counterpart_is_a_difference() {
        StoreCatalog worklist = catalog("worklist", Map.of("item_field_list", table(
            "constraint fk_item_field_list_selector",
            "foreign key: FOREIGN KEY (tenant_id, pk) REFERENCES worklist.selector(tenant_id, pk)")));
        StoreCatalog dispatch = catalog("dispatch", Map.of("field_list", table(
            "constraint fk_field_list_selector",
            "foreign key: FOREIGN KEY (tenant_id, pk) REFERENCES dispatch.selector(tenant_id, pk)")));

        assertThat(StoreParity.differences(worklist, dispatch, ONE_PAIR))
            .extracting(Difference::worklistValue)
            .containsExactly("foreign key: FOREIGN KEY (tenant_id, pk) "
                + "REFERENCES worklist.selector(tenant_id, pk)");
    }

    @Test
    void no_two_relations_translate_to_one_name() {
        assertThat(StoreParity.translateRelation("selector"))
            .isNotEqualTo(StoreParity.translateRelation("item_type"));
    }

    @Test
    void the_longest_entry_of_the_translation_wins() {
        assertThat(StoreParity.translateSubject("constraint uq_item_field_list_element_list_id"))
            .isEqualTo("constraint uq_field_list_element_list_id");
    }

    @Test
    void a_formed_name_has_its_whole_parts_translated() {
        assertThat(StoreParity.translateSubject("index uq_type_schema_version_active"))
            .isEqualTo("index uq_definition_version_active");
        assertThat(StoreParity.translateSubject("trigger item_type_act_is_immutable"))
            .as("a trigger is named from its table like an index")
            .isEqualTo("trigger definition_act_is_immutable");
    }

    @Test
    void a_column_keeps_its_name() {
        assertThat(StoreParity.translateSubject("column item_type_id"))
            .as("a column keeps its name").isEqualTo("column item_type_id");
    }

    @Test
    void a_paired_relation_takes_the_name_of_its_counterpart() {
        assertThat(StoreParity.translateValue("REFERENCES worklist.item_type(tenant_id, id)"))
            .isEqualTo("REFERENCES dispatch.selector(tenant_id, id)");
    }

    @Test
    void an_unpaired_relation_takes_only_the_dispatch_schema() {
        assertThat(StoreParity.translateValue("(item_type_id) worklist.item(id)"))
            .isEqualTo("(item_type_id) dispatch.item(id)");
    }

    // ------------------------------------------------------------------

    private static StoreCatalog extraColumn() {
        return catalog("worklist", Map.of("item_field_list", table("column extra", BIGINT)));
    }

    private static Allowed extraAllowed() {
        return new Allowed("item_field_list", "column extra", BIGINT, ABSENT, "source", "reason");
    }

    /** The entry of the real list for a table and subject. */
    private static Allowed admitted(String worklistTable, String subject) {
        return StoreLineParityIT.ALLOWED.stream()
            .filter(a -> a.worklistTable().equals(worklistTable) && a.subject().equals(subject))
            .findFirst().orElseThrow();
    }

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
