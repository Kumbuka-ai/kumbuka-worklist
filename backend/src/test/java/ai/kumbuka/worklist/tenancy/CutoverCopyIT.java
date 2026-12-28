/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import static ai.kumbuka.worklist.tenancy.CutoverStock.CUTOVER;
import static ai.kumbuka.worklist.tenancy.CutoverStock.LEGACY;
import static ai.kumbuka.worklist.tenancy.CutoverStock.NOT_REFUSED;
import static ai.kumbuka.worklist.tenancy.CutoverStock.OLD_SCHEMA;
import static ai.kumbuka.worklist.tenancy.CutoverStock.RENAME;
import static ai.kumbuka.worklist.tenancy.CutoverStock.REVERSE;
import static ai.kumbuka.worklist.tenancy.CutoverStock.SCOPE_A1;
import static ai.kumbuka.worklist.tenancy.CutoverStock.SCOPE_A2;
import static ai.kumbuka.worklist.tenancy.CutoverStock.SCOPE_A3;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_A;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The copy of the cut-over ({@code migration/cutover-copy.sql}) on the stock
 * of {@link CutoverStock}: the previous line at V35 with two tenants, renamed
 * by the rename script under the superuser of the container, the store line
 * V1 to V8 built beside it, and the copy run once with psql as the migrator
 * ({@code CREATEROLE}, neither {@code SUPERUSER} nor {@code BYPASSRLS}), with
 * row level security forced on both schemas.
 *
 * <ul>
 *   <li>R1: every old item has exactly one new one with the same tenant,
 *       scope, number, title, description, phase, status word, milestone,
 *       workstream, parent, creator, contributors, priority, severity, close
 *       date, created_at and changed_at.</li>
 *   <li>R2: every row of every other table both lines carry is carried column
 *       for column, its surrogate keys mapped to rows of the same name, and
 *       counted in the report; the spent idempotency keys are not carried.</li>
 *   <li>R3: per scope one item type per distinct value of type and the type
 *       item where an item carries none, a blank one or one over 200
 *       characters, and in the scope that holds no item; per type version 1,
 *       active, seed, with the declared attributes and the withdrawn one that
 *       holds a value as optional fields, without type, without the withdrawn
 *       one without a value and without the key outside the grammar; per type
 *       one act import naming version 1.</li>
 *   <li>R4: per item outside draft with a carried value one act import on the
 *       path import by the actor, without permission and authentication
 *       level, its values, lists and projections, closed items included; every
 *       item outside draft bound to version 1 of its type; the draft with its
 *       values in item_draft_fields and no act; the source types as A1.2 says.</li>
 *   <li>R5: every value the rules do not carry is absent from the store and
 *       stands in the report with its item address and the surrogate key of
 *       its definition; every withdrawn definition stands in the report; the
 *       report holds no attribute key, option name, value or title.</li>
 *   <li>R7, first half: a second run leaves the same rows, compared by content
 *       and by the rows their keys point at.</li>
 *   <li>The copy leaves worklist_legacy and worklist_cutover as it found
 *       them, so the way back stays as it was: after the schema worklist is
 *       dropped, the reverse of the rename restores the previous line, its
 *       catalogue and its rows (on a database of its own).</li>
 *   <li>The copy leaves no function or procedure behind, in any schema but the
 *       catalogue's own, and none with {@code SECURITY DEFINER}.</li>
 *   <li>R8: every table the copy writes carries tenant_id; a read of the new
 *       store under one tenant shows no row of the other; the migrator sees no
 *       row of the previous line without a bound tenant and still copied both
 *       tenants whole.</li>
 * </ul>
 *
 * <p>Every expected value is a literal written here from the order and the
 * stock (the values of the stock as {@link CutoverStock} plants them, the
 * counts as the order's rules make of them, the reasons and the sections of
 * the report as migration/README.md names them), or, where a case compares
 * before and after, the rows of the previous line the probe read itself. The
 * surrogate keys of the previous line that the report names are read from
 * the stock by their attribute key. Nothing is read from the script.
 */
class CutoverCopyIT {

    private static final String DATABASE = "copy_stock";
    private static final String ACTOR = "cutover-operator";

    private static MigrationHarness harness;
    private static String url;
    private static MigrationHarness.Psql firstRun;
    private static List<List<String>> report;
    private static List<String> functionsBefore;

    @BeforeAll
    static void copyTheStock() throws SQLException {
        harness = MigrationHarness.start();
        CutoverStock.createMigrator(harness);
        url = CutoverStock.legacyLine(harness, DATABASE, null);
        CutoverStock.stageAll(url);
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename ran")
                .isEqualTo(NOT_REFUSED);
        }
        CutoverStock.newLine(url);
        functionsBefore = functions();
        firstRun = CutoverStock.copy(harness, DATABASE, "ON_ERROR_STOP=1", "actor=" + ACTOR);
        report = CutoverStock.report(firstRun.stdout());
    }

    @AfterAll
    static void stop() {
        if (harness != null) {
            harness.close();
        }
    }

    // ------------------------------------------------------------------
    // R1
    // ------------------------------------------------------------------

    @Test
    void every_old_item_has_exactly_one_new_item_with_the_same_core() throws SQLException {
        assertThat(firstRun.exitCode()).as("the copy ran: " + firstRun.stderr()).isZero();
        String core = "SELECT i.tenant_id || ' ' || i.scope_id || ' ' || i.number || ' | ' "
            + "|| i.title || ' | ' || coalesce(i.description, '-') || ' | ' || i.phase || ' | ' "
            + "|| s.name || ' | ' || coalesce(i.milestone_number::text, '-') || ' | ' "
            + "|| i.workstream_number || ' | ' || coalesce(i.parent_number::text, '-') || ' | ' "
            + "|| coalesce(i.creator, '-') || ' | ' || coalesce(i.contributor::text, '-') || ' | ' "
            + "|| coalesce(i.priority, '-') || ' | ' || coalesce(i.severity, '-') || ' | ' "
            + "|| coalesce(i.close_date::text, '-') || ' | ' || i.created_at || ' | ' "
            + "|| i.changed_at FROM %s.item i JOIN %s.item_status s ON s.pk = i.status_pk "
            + "ORDER BY 1";
        for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
            List<String> old = rows(tenant, core.formatted(LEGACY, LEGACY));
            List<String> copied = rows(tenant, core.formatted(OLD_SCHEMA, OLD_SCHEMA));
            assertThat(old).as("the stock holds ten items in each of the two scopes with items")
                .hasSize(20);
            assertThat(copied).as("each old item of tenant " + tenant + " stands once in the new "
                + "store with the same core").isEqualTo(old);
            assertThat(rows(tenant, "SELECT count(*) FROM worklist.item GROUP BY scope_id, number "
                    + "HAVING count(*) <> 1"))
                .as("and no number twice").isEmpty();
        }
    }

    // ------------------------------------------------------------------
    // R2
    // ------------------------------------------------------------------

    @Test
    void every_row_of_every_table_both_lines_carry_is_carried_by_its_rule_and_counted()
            throws SQLException {
        Map<String, Long> perTenant = new LinkedHashMap<>();
        perTenant.put("item", 20L);
        perTenant.put("item_addendum", 4L);
        perTenant.put("item_criterion", 6L);
        perTenant.put("item_fulfilment", 6L);
        perTenant.put("item_reference", 4L);
        perTenant.put("item_relation", 6L);
        perTenant.put("item_status", 10L);
        perTenant.put("item_tag", 6L);
        perTenant.put("iteration", 4L);
        perTenant.put("iteration_membership", 8L);
        perTenant.put("milestone", 8L);
        perTenant.put("number_space", 8L);
        perTenant.put("relation_type", 8L);
        perTenant.put("scope_setting", 2L);
        perTenant.put("scope_usage", 6L);
        perTenant.put("selector", 10L);
        perTenant.put("view_preference", 2L);
        perTenant.put("workstream", 6L);

        for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
            for (Map.Entry<String, Long> table : perTenant.entrySet()) {
                List<String> old = carried(tenant, LEGACY, table.getKey());
                List<String> copied = carried(tenant, OLD_SCHEMA, table.getKey());
                assertThat(old).as(table.getKey() + " of " + tenant + " in the stock")
                    .hasSize(table.getValue().intValue());
                assertThat(copied).as(table.getKey() + " of " + tenant + " is carried column for "
                    + "column, its keys pointing at rows of the same name").isEqualTo(old);
                assertThat(entry(tenant, "table old", table.getKey()))
                    .as("the report counts the old rows of " + table.getKey())
                    .isEqualTo(table.getValue());
                assertThat(entry(tenant, "table new", table.getKey()))
                    .as("and the new ones").isEqualTo(table.getValue());
            }
            assertThat(entry(tenant, "table old", "idempotency_key"))
                .as("two spent keys in each scope with items").isEqualTo(4L);
            assertThat(entry(tenant, "table new", "idempotency_key"))
                .as("none carried (D9)").isZero();
            assertThat(rows(tenant, "SELECT count(*) FROM worklist.idempotency_key"))
                .as("the new ledger of the tenant is empty").containsExactly("0");
            assertThat(entry(tenant, "idempotency key younger than 24 hours", "idempotency_key"))
                .as("the key spent an hour before, in each scope with items, is counted")
                .isEqualTo(2L);
            assertThat(entry(tenant, "table old", "attribute_definition"))
                .as("twelve definitions in each scope with items, two in the third")
                .isEqualTo(26L);
            assertThat(entry(tenant, "table old", "attribute_option"))
                .as("five options in each scope with items, two in the third").isEqualTo(12L);
            assertThat(entry(tenant, "rule", "D9 idempotency key not carried")).isEqualTo(4L);
        }
        assertThat(entry("run", "table new", "item")).as("the run sums both tenants")
            .isEqualTo(40L);
        assertThat(entry("run", "tenants copied", "cutover_tenant")).isEqualTo(2L);
    }

    // ------------------------------------------------------------------
    // R3
    // ------------------------------------------------------------------

    @Test
    void the_attributes_become_item_types_with_one_seeded_version_and_an_import_act()
            throws SQLException {
        String fields = "blocker_ref:ref:one:optional:-, colour:choice:one:optional:colour, "
            + "due:date:one:optional:-, effort:number:one:optional:-, "
            + "labels:choice:many:optional:labels, legacy:text:one:optional:-, "
            + "notes:text:many:optional:-, summary:text:one:optional:-, "
            + "urgent:boolean:one:optional:-";
        assertThat(rows(TENANT_A, schemaOf(SCOPE_A1)))
            .as("scope a1: the types story and bug its values name and item for the items "
                + "without a type and with a blank or an overlong one; each version 1, active, "
                + "seed, with every declared attribute and the withdrawn one with a value, "
                + "without type, retired and the long key")
            .containsExactly(
                "bug v1 active seed | " + fields,
                "item v1 active seed | " + fields,
                "story v1 active seed | " + fields);
        assertThat(rows(TENANT_A, schemaOf(SCOPE_A3)))
            .as("scope a3 declares two attributes and holds no item: the type item")
            .containsExactly("item v1 active seed | size:choice:one:optional:size, "
                + "summary:text:one:optional:-");
        assertThat(rows(TENANT_A, "SELECT t.name || ' ' || e.name || ': ' || string_agg(ev.value "
                + "|| '@' || ev.ordinal, ', ' ORDER BY ev.ordinal) FROM worklist.enumeration e "
                + "JOIN worklist.type_schema_version v ON v.id = e.definition_version_id "
                + "JOIN worklist.item_type t ON t.id = v.item_type_id "
                + "JOIN worklist.enumeration_value ev ON ev.enumeration_id = e.id "
                + "WHERE e.scope_id = '" + SCOPE_A1 + "' GROUP BY t.name, e.name ORDER BY 1"))
            .as("the enumerations of a1: the withdrawn option green carried, the option of 201 "
                + "characters not")
            .containsExactly("bug colour: red@1, green@2", "bug labels: alpha@1, beta@2",
                "item colour: red@1, green@2", "item labels: alpha@1, beta@2",
                "story colour: red@1, green@2", "story labels: alpha@1, beta@2");
        assertThat(rows(TENANT_A, "SELECT t.name || ' ' || a.sequence || ' ' || a.kind || ' ' "
                + "|| a.actor_subject || ' ' || a.path || ' v' || v.version || ' ' "
                + "|| coalesce(a.permission, '-') || ' ' || coalesce(a.authentication_level, '-') "
                + "|| ' ' || coalesce(a.actor_owner_subject, '-') FROM worklist.item_type_act a "
                + "JOIN worklist.item_type t ON t.id = a.item_type_id "
                + "JOIN worklist.type_schema_version v ON v.id = a.definition_version_id "
                + "WHERE a.scope_id = '" + SCOPE_A1 + "' ORDER BY 1"))
            .as("per type one act import by the actor on the path import, naming version 1, "
                + "without permission and level")
            .containsExactly("bug 1 import cutover-operator import v1 - - -",
                "item 1 import cutover-operator import v1 - - -",
                "story 1 import cutover-operator import v1 - - -");
        assertThat(rows(TENANT_A, "SELECT i.number || ' ' || t.name || ' ' "
                + "|| coalesce('v' || v.version, 'unversioned') FROM worklist.item i "
                + "JOIN worklist.item_type t ON t.id = i.item_type_id "
                + "LEFT JOIN worklist.type_schema_version v ON v.id = i.type_schema_version_id "
                + "WHERE i.scope_id = '" + SCOPE_A1 + "' ORDER BY i.number"))
            .as("every item carries its type; the drafts no version, every other item version 1, "
                + "the closed ones included")
            .containsExactly("1 item unversioned", "2 item v1", "3 item v1", "4 item v1",
                "5 item v1", "6 item v1", "7 story unversioned", "8 bug v1", "9 item v1",
                "10 item v1");
        assertThat(entry(TENANT_A, "rule", "D5 item type")).as("three types in a1 and a2, one "
            + "in a3").isEqualTo(7L);
        assertThat(entry(TENANT_A, "table new", "type_schema_version")).isEqualTo(7L);
        assertThat(entry(TENANT_A, "table new", "item_type_act")).isEqualTo(7L);
        assertThat(entry(TENANT_A, "rule", "D12 type taken as item"))
            .as("the blank and the overlong type of a1 and a2").isEqualTo(4L);
    }

    // ------------------------------------------------------------------
    // R4
    // ------------------------------------------------------------------

    @Test
    void the_values_go_to_one_import_act_per_item_and_a_draft_keeps_them_in_its_workspace()
            throws SQLException {
        assertThat(rows(TENANT_A, "SELECT i.number || ' ' || a.kind || ' ' || a.path || ' ' "
                + "|| a.actor_subject || ' ' || coalesce(a.permission, '-') || ' ' "
                + "|| coalesce(a.authentication_level, '-') || ' ' "
                + "|| coalesce(a.actor_owner_subject, '-') FROM worklist.item_act a "
                + "JOIN worklist.item i ON i.id = a.item_id "
                + "WHERE a.scope_id = '" + SCOPE_A1 + "' ORDER BY i.number"))
            .as("one act import per item outside draft with a carried value, the closed item 8 "
                + "included; none for the drafts 1 and 7 and for 3, 4 and 5 without values")
            .containsExactly("2 import import cutover-operator - - -",
                "6 import import cutover-operator - - -",
                "8 import import cutover-operator - - -",
                "9 import import cutover-operator - - -",
                "10 import import cutover-operator - - -");
        assertThat(rows(TENANT_A, VALUES.formatted(SCOPE_A1)))
            .as("the carried values of a1 in the acts: multi_choice as choice many without the "
                + "duplicate, text_list as text many in its order, item_reference as ref")
            .containsExactly(
                "2 colour = red",
                "2 due = 2026-11-30",
                "2 effort = 3.5",
                "2 labels = [alpha, beta]",
                "2 notes = [first, second, first]",
                "2 summary = A summary of a1",
                "2 urgent = true",
                "6 legacy = a kept value",
                "8 blocker_ref = worklist://a1/item/2",
                "8 colour = green",
                "8 effort = 2",
                "8 labels = [alpha, beta]",
                "8 summary = A closed summary of a1",
                "9 urgent = false",
                "10 summary = An overlong summary of a1");
        assertThat(rows(TENANT_A, PROJECTED.formatted(SCOPE_A1)))
            .as("the projection of each value not marked many, with the number, type and field "
                + "of its item and the place of a choice")
            .containsExactly(
                "2 item colour = red #1",
                "2 item due = 2026-11-30",
                "2 item effort = 3.5",
                "2 item summary = A summary of a1",
                "2 item urgent = true",
                "6 item legacy = a kept value",
                "8 bug blocker_ref = worklist://a1/item/2",
                "8 bug colour = green #2",
                "8 bug effort = 2",
                "8 bug summary = A closed summary of a1",
                "9 item urgent = false",
                "10 item summary = An overlong summary of a1");
        assertThat(rows(TENANT_A, MEMBERS.formatted(SCOPE_A1)))
            .as("and of each element of a list")
            .containsExactly(
                "2 item labels 0 = alpha",
                "2 item labels 1 = beta",
                "2 item notes 0 = first",
                "2 item notes 1 = second",
                "2 item notes 2 = first",
                "8 bug labels 0 = alpha",
                "8 bug labels 1 = beta");
        assertThat(rows(TENANT_A, "SELECT i.number || ' ' || d.document::text "
                + "FROM worklist.item_draft_fields d JOIN worklist.item i ON i.id = d.item_id "
                + "WHERE d.scope_id = '" + SCOPE_A1 + "' ORDER BY i.number"))
            .as("the draft 7 keeps its values by field name in its workspace, without type")
            .containsExactly("7 {\"notes\": [\"draft note\"], \"colour\": \"red\", "
                + "\"labels\": [\"beta\"], \"summary\": \"A draft summary of a1\"}");
        assertThat(entry(TENANT_A, "rule", "D6 item act")).as("five acts in a1 and in a2")
            .isEqualTo(10L);
        assertThat(entry(TENANT_A, "rule", "D7 draft")).isEqualTo(2L);
        assertThat(entry(TENANT_A, "rule", "D8 closed with act")).isEqualTo(2L);
    }

    // ------------------------------------------------------------------
    // R5
    // ------------------------------------------------------------------

    @Test
    void every_value_not_carried_is_absent_and_reported_by_address_and_surrogate_key()
            throws SQLException {
        String a1 = "worklist://" + SCOPE_A1 + "/item/";
        long blocker = definition(SCOPE_A1, "blocker_ref");
        long labels = definition(SCOPE_A1, "labels");
        long colour = definition(SCOPE_A1, "colour");
        long type = definition(SCOPE_A1, "type");
        long longKey = definition(SCOPE_A1,
            "an_attribute_key_that_is_longer_than_the_sixty_three_characters_of_a_field");
        long legacy = definition(SCOPE_A1, "legacy");
        long retired = definition(SCOPE_A1, "retired");
        long green = option(colour, "green");
        long longOption = option(colour, "o".repeat(201));

        assertThat(entries(TENANT_A).stream()
                .filter(e -> e.get(2).startsWith("refused value ") && e.get(3).startsWith(a1))
                .map(e -> e.get(2) + " | " + e.get(3) + " | " + e.get(4)).sorted().toList())
            .as("each refused value of a1 by item address and the surrogate key of its old "
                + "definition")
            .containsExactly(
                "refused value duplicate | " + a1 + "8 definition " + labels + " | 1",
                "refused value key outside grammar | " + a1 + "8 definition " + longKey + " | 1",
                "refused value no definition | " + a1 + "8 definition none | 1",
                "refused value not an option | " + a1 + "10 definition " + colour + " | 1",
                "refused value option over 200 | " + a1 + "9 definition " + colour + " | 1",
                "refused value ref not an address | " + a1 + "2 definition " + blocker + " | 1",
                "refused value type blank | " + a1 + "9 definition " + type + " | 1",
                "refused value type over 200 | " + a1 + "10 definition " + type + " | 1");
        for (String reason : List.of("duplicate", "key outside grammar", "no definition",
                "not an option", "option over 200", "ref not an address", "type blank",
                "type over 200")) {
            assertThat(entry(TENANT_A, "refusals", reason))
                .as("the reason " + reason + " counted once in a1 and once in a2").isEqualTo(2L);
        }
        assertThat(entry(TENANT_A, "withdrawn definition carried", "definition " + legacy))
            .as("the withdrawn definition with a value, carried, with its one value")
            .isEqualTo(1L);
        assertThat(entry(TENANT_A, "withdrawn definition not carried", "definition " + retired))
            .as("the withdrawn definition without a value, not carried").isZero();
        assertThat(entry(TENANT_A, "definition not carried key outside grammar",
                "definition " + longKey)).isEqualTo(1L);
        assertThat(entry(TENANT_A, "withdrawn option carried",
                "definition " + colour + " option " + green)).isEqualTo(1L);
        assertThat(entry(TENANT_A, "option not carried option over 200",
                "definition " + colour + " option " + longOption)).isEqualTo(1L);

        assertThat(rows(TENANT_A, "SELECT count(*) FROM worklist.field_value WHERE text_value "
                + "IN ('a value under a long key', 'a value of no definition', 'item/4')"))
            .as("no refused value stands in the store").containsExactly("0");
        assertThat(rows(TENANT_A, "SELECT count(*) FROM worklist.enumeration_value "
                + "WHERE char_length(value) > 200"))
            .as("nor the option of 201 characters").containsExactly("0");
        assertThat(rows(TENANT_A, "SELECT count(*) FROM worklist.item_type "
                + "WHERE btrim(name) = '' OR char_length(name) > 200"))
            .as("nor a type of blanks or over 200 characters").containsExactly("0");
        assertThat(rows(TENANT_A, "SELECT count(*) FROM worklist.control_field "
                + "WHERE name IN ('type', 'retired') OR char_length(name) > 63"))
            .as("nor a field type, retired or the long key").containsExactly("0");

        List<String> words = new ArrayList<>();
        for (List<String> line : report) {
            for (String field : line) {
                words.addAll(List.of(field.split("[\\s/:]+")));
            }
        }
        String text = firstRun.stdout();
        for (String literal : List.of("A summary of a1", "A closed summary of a1",
                "A draft summary of a1", "An overlong summary of a1", "a kept value",
                "a value under a long key", "a value of no definition", "draft note",
                "An open item of a1", "A closed item with values of b2", "The goal of a1",
                "The first criterion of a1", "An addendum to the open item of a1",
                "an_attribute_key_that_is_longer_than_the_sixty_three_characters_of_a_field",
                "o".repeat(201), "t".repeat(201), "worklist://a1/item/2")) {
            assertThat(text).as("the report holds no title, text, value or key: " + literal)
                .doesNotContain(literal);
        }
        assertThat(words).as("nor any attribute key, option name or single-word value")
            .doesNotContain("summary", "effort", "due", "urgent", "colour", "labels",
                "blocker_ref", "notes", "legacy", "retired", "red", "green", "alpha", "beta",
                "small", "large", "first", "second", "story", "bug");
    }

    // ------------------------------------------------------------------
    // R7, first half
    // ------------------------------------------------------------------

    @Test
    void a_second_run_leaves_the_same_rows_by_content_and_mapping() throws SQLException {
        Map<String, List<String>> before = new TreeMap<>();
        for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
            before.putAll(CutoverContent.of(url, tenant));
        }
        MigrationHarness.Psql second = CutoverStock.copy(harness, DATABASE, "ON_ERROR_STOP=1",
            "actor=" + ACTOR);
        assertThat(second.exitCode()).as("the second run ran: " + second.stderr()).isZero();
        Map<String, List<String>> after = new TreeMap<>();
        for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
            after.putAll(CutoverContent.of(url, tenant));
        }
        assertThat(before.keySet()).as("the content covers every table of the store line")
            .hasSize(2 * 32);
        assertThat(after).as("the same rows, by content and by the rows their keys point at")
            .isEqualTo(before);
        assertThat(before.get("item@" + TENANT_A)).as("of a stock that is there").hasSize(20);
    }

    // ------------------------------------------------------------------
    // R8
    // ------------------------------------------------------------------

    @Test
    void the_copy_keeps_the_tenants_apart_and_reads_the_previous_line_only_under_a_bound_tenant()
            throws SQLException {
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            assertThat(CutoverStock.column(admin, "SELECT cl.relname FROM pg_class cl "
                    + "JOIN pg_namespace n ON n.oid = cl.relnamespace "
                    + "WHERE n.nspname = 'worklist' AND cl.relkind = 'r' "
                    + "AND cl.relname <> 'flyway_schema_history' AND NOT EXISTS ("
                    + "SELECT 1 FROM pg_attribute a WHERE a.attrelid = cl.oid "
                    + "AND a.attname = 'tenant_id' AND NOT a.attisdropped) ORDER BY 1"))
                .as("every table of the store line the copy writes carries tenant_id")
                .isEmpty();
            assertThat(CutoverStock.column(admin, "SELECT rolsuper || ' ' || rolbypassrls "
                    + "FROM pg_roles WHERE rolname = 'kumbuka_worklist_migrator'"))
                .as("the copy ran as a migrator that row level security binds")
                .containsExactly("false false");
            assertThat(CutoverStock.column(admin, "SELECT cl.relname FROM pg_class cl "
                    + "JOIN pg_namespace n ON n.oid = cl.relnamespace "
                    + "JOIN pg_attribute a ON a.attrelid = cl.oid AND a.attname = 'tenant_id' "
                    + "WHERE n.nspname IN ('worklist_legacy', 'worklist') AND cl.relkind = 'r' "
                    + "AND NOT (cl.relrowsecurity AND cl.relforcerowsecurity) ORDER BY 1"))
                .as("and every table with tenant_id in both schemas forces row level security")
                .isEmpty();
        }
        assertThat(CutoverStock.rowsOfOtherTenant(url, OLD_SCHEMA, TENANT_A, TENANT_B))
            .as("a read of the new store bound to A shows its rows and none of B")
            .isEqualTo(NEW_ROWS_PER_TENANT + " own, 0 other");
        assertThat(CutoverStock.rowsOfOtherTenant(url, OLD_SCHEMA, TENANT_B, TENANT_A))
            .as("and bound to B its rows and none of A")
            .isEqualTo(NEW_ROWS_PER_TENANT + " own, 0 other");
        try (Connection migrator = CutoverStock.asMigrator(url)) {
            CutoverStock.unbind(migrator);
            assertThat(CutoverStock.scalar(migrator, "SELECT (SELECT count(*) FROM "
                    + "worklist_legacy.item) + (SELECT count(*) FROM "
                    + "worklist_legacy.attribute_definition)"))
                .as("without a bound tenant the migrator sees no row of the previous line")
                .isEqualTo("0");
        }
        for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
            assertThat(rows(tenant, "SELECT count(*) FROM worklist.item"))
                .as("yet the copy carried every item of " + tenant).containsExactly("20");
        }
    }

    @Test
    void the_copy_leaves_no_function_or_procedure_behind() throws SQLException {
        assertThat(firstRun.exitCode()).as("the copy ran: " + firstRun.stderr()).isZero();
        assertThat(functions()).as("the functions and procedures of every schema outside the "
            + "catalogue are those before the copy").isEqualTo(functionsBefore);
        assertThat(functionsBefore).as("of which none is a security definer")
            .noneMatch(function -> function.endsWith(" definer"));
    }

    /** Every function and procedure outside pg_catalog and information_schema. */
    private static List<String> functions() throws SQLException {
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            return CutoverStock.column(admin, "SELECT n.nspname || '.' || p.proname || '(' "
                + "|| pg_get_function_identity_arguments(p.oid) || ') ' || p.prokind::text "
                + "|| CASE WHEN p.prosecdef THEN ' definer' ELSE ' invoker' END "
                + "FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace "
                + "WHERE n.nspname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1");
        }
    }

    // ------------------------------------------------------------------
    // The previous line and the mark after the copy
    // ------------------------------------------------------------------

    @Test
    void the_copy_leaves_the_previous_line_and_the_mark_as_it_found_them_and_the_way_back_open()
            throws SQLException {
        String wayBack = CutoverStock.legacyLine(harness, "copy_way_back", null);
        CutoverStock.stageAll(wayBack);
        List<String> catalogueBefore;
        try (Connection admin = CutoverStock.asAdmin(harness, wayBack)) {
            catalogueBefore = CutoverStock.catalogue(admin, OLD_SCHEMA);
        }
        Map<String, String> rowsBefore = CutoverStock.digests(wayBack, OLD_SCHEMA);
        List<String> legacyCatalogue;
        List<String> cutoverCatalogue;
        try (Connection admin = CutoverStock.asAdmin(harness, wayBack)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename ran")
                .isEqualTo(NOT_REFUSED);
            legacyCatalogue = CutoverStock.catalogue(admin, LEGACY);
            cutoverCatalogue = CutoverStock.catalogue(admin, CUTOVER);
        }
        Map<String, String> legacyRows = CutoverStock.digests(wayBack, LEGACY);
        Map<String, String> cutoverRows = CutoverStock.digests(wayBack, CUTOVER);
        CutoverStock.newLine(wayBack);

        MigrationHarness.Psql run = CutoverStock.copy(harness, "copy_way_back",
            "ON_ERROR_STOP=1", "actor=" + ACTOR);
        assertThat(run.exitCode()).as("the copy ran: " + run.stderr()).isZero();
        try (Connection admin = CutoverStock.asAdmin(harness, wayBack)) {
            assertThat(CutoverStock.catalogue(admin, LEGACY))
                .as("worklist_legacy keeps its catalogue").isEqualTo(legacyCatalogue);
            assertThat(CutoverStock.catalogue(admin, CUTOVER))
                .as("and worklist_cutover its own").isEqualTo(cutoverCatalogue);
        }
        assertThat(CutoverStock.digests(wayBack, LEGACY)).as("every row of the stock stays")
            .isEqualTo(legacyRows);
        assertThat(CutoverStock.digests(wayBack, CUTOVER))
            .as("and the mark and the tenants of the cut-over").isEqualTo(cutoverRows);

        try (Connection admin = CutoverStock.asAdmin(harness, wayBack)) {
            CutoverStock.exec(admin, "DROP SCHEMA worklist CASCADE");
            assertThat(CutoverStock.outcome(admin, REVERSE)).as("the way back runs after a copy")
                .isEqualTo(NOT_REFUSED);
            assertThat(CutoverStock.catalogue(admin, OLD_SCHEMA))
                .as("and restores the catalogue of the previous line").isEqualTo(catalogueBefore);
        }
        assertThat(CutoverStock.digests(wayBack, OLD_SCHEMA)).as("and its rows")
            .isEqualTo(rowsBefore);
    }

    /**
     * The rows of the new store per tenant after the copy: the 124 rows of
     * the tables both lines carry (the counts of R2); 7 item types, 7
     * versions and 7 acts on them; 13 enumerations (colour and labels per
     * type in a1 and a2, size in a3) with 26 values (two each); 56 control
     * fields (nine per type in a1 and a2, two in a3); 10 acts on items; 24
     * values not marked many and their 24 projections; 6 lists with 14
     * elements and their 14 projections; and 2 draft workspaces.
     */
    private static final int NEW_ROWS_PER_TENANT = 124 + 7 + 7 + 7 + 13 + 26 + 56 + 10 + 24 + 24
        + 6 + 14 + 14 + 2;

    // ------------------------------------------------------------------
    // Mechanics
    // ------------------------------------------------------------------

    /** The values of the acts of a scope, one line per item and field. */
    private static final String VALUES = """
        SELECT i.number || ' ' || f.name || ' = ' || v.shown FROM (
            SELECT a.item_id, fv.control_field_id,
                   coalesce(fv.boolean_value::text, fv.number_value::text, fv.date_value::text,
                            fv.text_value, ev.value) AS shown
              FROM worklist.field_value fv
              JOIN worklist.item_act a ON a.id = fv.act_id
              LEFT JOIN worklist.enumeration_value ev ON ev.id = fv.choice_value_id
            UNION ALL
            SELECT a.item_id, l.control_field_id,
                   '[' || string_agg(coalesce(e.boolean_value::text, e.number_value::text,
                            e.date_value::text, e.text_value, ev.value), ', '
                            ORDER BY e.ordinal) || ']'
              FROM worklist.item_field_list l
              JOIN worklist.item_act a ON a.id = l.act_id
              JOIN worklist.item_field_list_element e ON e.field_list_id = l.id
              LEFT JOIN worklist.enumeration_value ev ON ev.id = e.choice_value_id
             GROUP BY a.item_id, l.control_field_id) v
          JOIN worklist.item i ON i.id = v.item_id
          JOIN worklist.control_field f ON f.id = v.control_field_id
         WHERE i.scope_id = '%s'
         ORDER BY i.number, f.name
        """;

    /** The projections of the values not marked many of a scope. */
    private static final String PROJECTED = """
        SELECT p.item_number || ' ' || t.name || ' ' || p.field_name || ' = '
               || coalesce(p.boolean_value::text, p.number_value::text, p.date_value::text,
                           p.text_value, ev.value)
               || coalesce(' #' || p.choice_ordinal, '')
          FROM worklist.item_field_value p
          JOIN worklist.item i ON i.id = p.item_id AND i.number = p.item_number
                              AND i.item_type_id = p.item_type_id
          JOIN worklist.item_type t ON t.id = p.item_type_id
          JOIN worklist.field_value fv ON fv.id = p.field_value_id AND fv.act_id = p.act_id
          LEFT JOIN worklist.enumeration_value ev ON ev.id = p.choice_value_id
         WHERE p.scope_id = '%s'
         ORDER BY p.item_number, p.field_name
        """;

    /** The projections of the elements of the lists of a scope. */
    private static final String MEMBERS = """
        SELECT m.item_number || ' ' || t.name || ' ' || m.field_name || ' ' || m.ordinal || ' = '
               || coalesce(m.text_value, ev.value)
          FROM worklist.item_field_member m
          JOIN worklist.item i ON i.id = m.item_id AND i.number = m.item_number
                              AND i.item_type_id = m.item_type_id
          JOIN worklist.item_type t ON t.id = m.item_type_id
          JOIN worklist.item_field_list l ON l.id = m.field_list_id
          LEFT JOIN worklist.enumeration_value ev ON ev.id = m.choice_value_id
         WHERE m.scope_id = '%s'
         ORDER BY m.item_number, m.field_name, m.ordinal
        """;

    /**
     * The types of a scope with their version and its fields, one line per
     * type: name, version, state, seed, and per field name, type, many,
     * required and the name of its enumeration, in the order of the fields.
     */
    private static String schemaOf(UUID scope) {
        return "SELECT t.name || ' v' || v.version || ' ' || v.state || ' ' "
            + "|| CASE WHEN v.seed THEN 'seed' ELSE 'defined' END || ' | ' "
            + "|| string_agg(f.name || ':' || f.type || ':' "
            + "|| CASE WHEN f.many THEN 'many' ELSE 'one' END || ':' "
            + "|| CASE WHEN f.required THEN 'required' ELSE 'optional' END || ':' "
            + "|| coalesce(e.name, '-'), ', ' ORDER BY f.name) "
            + "FROM worklist.item_type t "
            + "JOIN worklist.type_schema_version v ON v.item_type_id = t.id "
            + "JOIN worklist.control_field f ON f.definition_version_id = v.id "
            + "LEFT JOIN worklist.enumeration e ON e.id = f.enumeration_id "
            + "WHERE t.scope_id = '" + scope + "' AND v.activated_at IS NOT NULL "
            + "AND f.parent_field_id IS NULL "
            + "GROUP BY t.name, v.version, v.state, v.seed ORDER BY 1";
    }

    /**
     * The rows of a table both lines carry, in a schema, read as the migrator
     * with the tenant bound: every column both lines carry but the surrogate
     * keys, and for each column that holds one the name of the row it points
     * at.
     */
    private static List<String> carried(UUID tenant, String schema, String table)
            throws SQLException {
        List<String> columns = shared(table);
        StringBuilder row = new StringBuilder("jsonb_build_object(");
        for (int i = 0; i < columns.size(); i++) {
            row.append(i == 0 ? "" : ", ").append("'").append(columns.get(i)).append("', t.")
                .append(columns.get(i));
        }
        for (Map.Entry<String, String> reference : REFERENCES.getOrDefault(table, Map.of())
                .entrySet()) {
            row.append(", '").append(reference.getKey()).append("', (")
                .append(reference.getValue().replace("%s", schema)).append(")");
        }
        row.append(")::text");
        return rows(tenant, "SELECT " + row + " FROM " + schema + "." + table + " t ORDER BY 1");
    }

    /** The surrogate keys of the tables both lines carry, and what each points at. */
    private static final Map<String, Map<String, String>> REFERENCES = Map.of(
        "number_space", Map.of("selector",
            "SELECT s.token FROM %s.selector s WHERE s.pk = t.selector_pk"),
        "relation_type", Map.of("target_status",
            "SELECT s.name FROM %s.item_status s WHERE s.pk = t.target_status_pk"),
        "item", Map.of("status",
            "SELECT s.name FROM %s.item_status s WHERE s.pk = t.status_pk"),
        "item_relation", Map.of("relation_type",
            "SELECT r.name FROM %s.relation_type r WHERE r.pk = t.relation_type_pk"));

    /** The surrogate key columns, compared through what they point at. */
    private static final Set<String> KEYS = Set.of("id", "pk", "selector_pk",
        "target_status_pk", "status_pk", "relation_type_pk");

    /** The columns a table carries in both schemas, but its surrogate keys. */
    private static List<String> shared(String table) throws SQLException {
        try (Connection admin = CutoverStock.asAdmin(harness, url)) {
            return CutoverStock.column(admin, "SELECT a.attname FROM pg_attribute a "
                    + "JOIN pg_class cl ON cl.oid = a.attrelid "
                    + "JOIN pg_namespace n ON n.oid = cl.relnamespace "
                    + "WHERE n.nspname = '" + LEGACY + "' AND cl.relname = '" + table + "' "
                    + "AND a.attnum > 0 AND NOT a.attisdropped AND a.attname IN ("
                    + "SELECT a2.attname FROM pg_attribute a2 "
                    + "JOIN pg_class c2 ON c2.oid = a2.attrelid "
                    + "JOIN pg_namespace n2 ON n2.oid = c2.relnamespace "
                    + "WHERE n2.nspname = 'worklist' AND c2.relname = '" + table + "' "
                    + "AND a2.attnum > 0 AND NOT a2.attisdropped) ORDER BY a.attname")
                .stream().filter(column -> !KEYS.contains(column)).toList();
        }
    }

    /** The surrogate key of a definition of the stock, by its attribute key. */
    private static long definition(UUID scope, String key) throws SQLException {
        try (Connection c = CutoverStock.asMigrator(url);
             PreparedStatement st = c.prepareStatement("SELECT pk FROM "
                 + "worklist_legacy.attribute_definition WHERE scope_id = ? AND key = ?")) {
            CutoverStock.bind(c, TENANT_A);
            st.setObject(1, scope);
            st.setString(2, key);
            try (ResultSet rs = st.executeQuery()) {
                assertThat(rs.next()).as("the stock declares " + key).isTrue();
                return rs.getLong(1);
            }
        }
    }

    /** The surrogate key of an option of the stock, by its definition and name. */
    private static long option(long definition, String name) throws SQLException {
        try (Connection c = CutoverStock.asMigrator(url);
             PreparedStatement st = c.prepareStatement("SELECT pk FROM "
                 + "worklist_legacy.attribute_option WHERE definition_pk = ? AND name = ?")) {
            CutoverStock.bind(c, TENANT_A);
            st.setLong(1, definition);
            st.setString(2, name);
            try (ResultSet rs = st.executeQuery()) {
                assertThat(rs.next()).as("the stock declares the option").isTrue();
                return rs.getLong(1);
            }
        }
    }

    /** The lines of the report of the first run for a tenant, or "run". */
    private static List<List<String>> entries(Object tenant) {
        return report.stream().filter(line -> line.get(1).equals(tenant.toString())).toList();
    }

    /** The count of one entry of the report of the first run; it must stand once. */
    private static Long entry(Object tenant, String section, String subject) {
        List<Long> counts = entries(tenant).stream()
            .filter(line -> line.get(2).equals(section) && line.get(3).equals(subject))
            .map(line -> Long.parseLong(line.get(4)))
            .toList();
        assertThat(counts).as("the report holds the entry " + section + " / " + subject
            + " for " + tenant + " once").hasSize(1);
        return counts.get(0);
    }

    /** The first column of a query, read as the migrator with the tenant bound. */
    private static List<String> rows(UUID tenant, String sql) throws SQLException {
        try (Connection c = CutoverStock.asMigrator(url)) {
            CutoverStock.bind(c, tenant);
            return CutoverStock.column(c, sql);
        }
    }
}
