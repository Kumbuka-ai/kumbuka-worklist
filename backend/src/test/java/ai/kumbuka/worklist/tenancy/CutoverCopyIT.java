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
import static ai.kumbuka.worklist.tenancy.CutoverStock.SCOPE_A4;
import static ai.kumbuka.worklist.tenancy.CutoverStock.SCOPE_B1;
import static ai.kumbuka.worklist.tenancy.CutoverStock.SCOPE_B3;
import static ai.kumbuka.worklist.tenancy.CutoverStock.SCOPE_B4;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_A;
import static ai.kumbuka.worklist.tenancy.CutoverStock.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The copy of the cut-over ({@code migration/cutover-copy.sql}) on the stock
 * of {@link CutoverStock}: the previous line at V35 with two tenants, renamed
 * by the rename script under the superuser of the container, the store line
 * V1 to V9 built beside it, and the copy run once with psql as the migrator
 * ({@code CREATEROLE}, neither {@code SUPERUSER} nor {@code BYPASSRLS}), with
 * row level security forced on both schemas, and with the file of the scope
 * names of the stock ({@link CutoverStock#scopes}).
 *
 * <ul>
 *   <li>R3 to R5 hold for tenant B as they hold for tenant A, each with
 *       literals of its own.</li>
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
 *   <li>R4: per item outside draft that holds a value of a carried
 *       definition in the stock one act import on the path import by the
 *       actor, without permission and authentication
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
 *   <li>R12, second half (D15): a reference item/&lt;n&gt; or &lt;n&gt; becomes
 *       worklist://&lt;name of the scope&gt;/item/&lt;n&gt;, by the name in the
 *       file of the scope names, in an act and in a draft, and is counted
 *       under D15; one that is an address already stays as it is; every other
 *       is not carried and reported; the report names no scope name.</li>
 *   <li>R14, second half (D16): the keys first seen less than 24 hours before
 *       the rename are counted, not those of the 24 hours before the copy; on
 *       a database of its own (see the case).</li>
 *   <li>R15 (D14): an empty multi-choice or text list is carried as the empty
 *       list, a list without element in the act and [] in the draft, and
 *       counted under D14 empty list.</li>
 *   <li>R16: a value of type that names an option the copy does not carry
 *       gives no type: it is reported and the item comes to the type
 *       item.</li>
 *   <li>R17 (D6, D8): an item outside draft whose values in the stock are all
 *       refused, open or closed, gets one act import, without a value, and
 *       is bound to version 1 of its type.</li>
 *   <li>The report opens with its head: when the run started, and its
 *       actor.</li>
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

    /** How far the probe moves the time of the rename back (R14). */
    private static final String RENAMED_EARLIER = "30 hours";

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
        firstRun = CutoverStock.copy(harness, DATABASE, "ON_ERROR_STOP=1", "actor=" + ACTOR,
            CutoverStock.scopes(harness));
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
            assertThat(old).as("the stock holds fourteen items in each of the two scopes with "
                + "items and four in the scope of a chosen type").hasSize(32);
            assertThat(copied).as("each old item of tenant " + tenant + " stands once in the new "
                + "store with the same core").isEqualTo(old);
            assertThat(rows(tenant, "SELECT count(*) FROM worklist.item GROUP BY scope_id, number "
                    + "HAVING count(*) <> 1"))
                .as("and no number twice").isEmpty();
            assertThat(rows(tenant, "SELECT count(*) FROM worklist.item "
                    + "WHERE due_date IS NOT NULL"))
                .as("and none carries a due date, not even one whose attribute due holds a day")
                .containsExactly("0");
        }
    }

    // ------------------------------------------------------------------
    // R2
    // ------------------------------------------------------------------

    @Test
    void every_row_of_every_table_both_lines_carry_is_carried_by_its_rule_and_counted()
            throws SQLException {
        Map<String, Long> perTenant = new LinkedHashMap<>();
        perTenant.put("item", 32L);
        perTenant.put("item_addendum", 4L);
        perTenant.put("item_criterion", 6L);
        perTenant.put("item_fulfilment", 6L);
        perTenant.put("item_reference", 4L);
        perTenant.put("item_relation", 6L);
        perTenant.put("item_status", 11L);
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
        perTenant.put("workstream", 7L);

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
                .as("twelve definitions in each scope with items, two in the third, one in the "
                    + "fourth").isEqualTo(27L);
            assertThat(entry(tenant, "table old", "attribute_option"))
                .as("five options in each scope with items, two in the third, five in the "
                    + "fourth").isEqualTo(17L);
            assertThat(entry(tenant, "rule", "D9 idempotency key not carried")).isEqualTo(4L);
        }
        assertThat(entry("run", "table new", "item")).as("the run sums both tenants")
            .isEqualTo(64L);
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
        assertThat(rows(TENANT_A, TYPE_ACTS.formatted(SCOPE_A1)))
            .as("per type one act import by the actor on the path import, naming version 1, "
                + "without permission and level")
            .containsExactly("bug 1 import cutover-operator import v1 - - -",
                "item 1 import cutover-operator import v1 - - -",
                "story 1 import cutover-operator import v1 - - -");
        assertThat(rows(TENANT_A, TYPED_ITEMS.formatted(SCOPE_A1)))
            .as("every item carries its type; the drafts no version, every other item version 1, "
                + "the closed ones included")
            .containsExactly("1 item unversioned", "2 item v1", "3 item v1", "4 item v1",
                "5 item v1", "6 item v1", "7 story unversioned", "8 bug v1", "9 item v1",
                "10 item v1", "11 item v1", "12 item v1", "13 item v1", "14 item unversioned");
        assertThat(entry(TENANT_A, "rule", "D5 item type")).as("three types in a1 and a2, one "
            + "in a3, two in a4").isEqualTo(9L);
        assertThat(entry(TENANT_A, "table new", "type_schema_version")).isEqualTo(9L);
        assertThat(entry(TENANT_A, "table new", "item_type_act")).isEqualTo(9L);
        assertThat(entry(TENANT_A, "rule", "D12 type taken as item"))
            .as("the blank and the overlong type of a1 and a2, and the three refused options of "
                + "a4").isEqualTo(7L);

        String fieldsOfB = "blocker_ref:ref:one:optional:-, colour:choice:one:optional:colour, "
            + "due:date:one:optional:-, effort:number:one:optional:-, "
            + "labels:choice:many:optional:labels, legacy:text:one:optional:-, "
            + "notes:text:many:optional:-, summary:text:one:optional:-, "
            + "urgent:boolean:one:optional:-";
        assertThat(rows(TENANT_B, schemaOf(SCOPE_B1)))
            .as("scope b1 of tenant B: the types story, bug and item, each version 1, active, "
                + "seed, with the same fields")
            .containsExactly(
                "bug v1 active seed | " + fieldsOfB,
                "item v1 active seed | " + fieldsOfB,
                "story v1 active seed | " + fieldsOfB);
        assertThat(rows(TENANT_B, schemaOf(SCOPE_B3)))
            .as("scope b3 declares two attributes and holds no item: the type item")
            .containsExactly("item v1 active seed | size:choice:one:optional:size, "
                + "summary:text:one:optional:-");
        assertThat(rows(TENANT_B, "SELECT t.name || ' ' || e.name || ': ' || string_agg(ev.value "
                + "|| '@' || ev.ordinal, ', ' ORDER BY ev.ordinal) FROM worklist.enumeration e "
                + "JOIN worklist.type_schema_version v ON v.id = e.definition_version_id "
                + "JOIN worklist.item_type t ON t.id = v.item_type_id "
                + "JOIN worklist.enumeration_value ev ON ev.enumeration_id = e.id "
                + "WHERE e.scope_id = '" + SCOPE_B1 + "' GROUP BY t.name, e.name ORDER BY 1"))
            .as("the enumerations of b1")
            .containsExactly("bug colour: red@1, green@2", "bug labels: alpha@1, beta@2",
                "item colour: red@1, green@2", "item labels: alpha@1, beta@2",
                "story colour: red@1, green@2", "story labels: alpha@1, beta@2");
        assertThat(rows(TENANT_B, TYPE_ACTS.formatted(SCOPE_B1)))
            .as("per type of b1 one act import naming version 1")
            .containsExactly("bug 1 import cutover-operator import v1 - - -",
                "item 1 import cutover-operator import v1 - - -",
                "story 1 import cutover-operator import v1 - - -");
        assertThat(rows(TENANT_B, TYPED_ITEMS.formatted(SCOPE_B1)))
            .as("every item of b1 carries its type, the drafts no version")
            .containsExactly("1 item unversioned", "2 item v1", "3 item v1", "4 item v1",
                "5 item v1", "6 item v1", "7 story unversioned", "8 bug v1", "9 item v1",
                "10 item v1", "11 item v1", "12 item v1", "13 item v1", "14 item unversioned");
        assertThat(entry(TENANT_B, "rule", "D5 item type")).as("the same nine types in B")
            .isEqualTo(9L);
        assertThat(entry(TENANT_B, "table new", "type_schema_version")).isEqualTo(9L);
        assertThat(entry(TENANT_B, "table new", "item_type_act")).isEqualTo(9L);
        assertThat(entry(TENANT_B, "rule", "D12 type taken as item")).isEqualTo(7L);
    }

    // ------------------------------------------------------------------
    // R4
    // ------------------------------------------------------------------

    @Test
    void the_values_go_to_one_import_act_per_item_and_a_draft_keeps_them_in_its_workspace()
            throws SQLException {
        assertThat(rows(TENANT_A, ITEM_ACTS.formatted(SCOPE_A1)))
            .as("one act import per item outside draft that holds a value of a carried "
                + "definition, the closed items 8 and 12 included; none for the drafts 1, 7 and "
                + "14 and for 3, 4 and 5 without values")
            .containsExactly("2 import import cutover-operator - - -",
                "6 import import cutover-operator - - -",
                "8 import import cutover-operator - - -",
                "9 import import cutover-operator - - -",
                "10 import import cutover-operator - - -",
                "11 import import cutover-operator - - -",
                "12 import import cutover-operator - - -",
                "13 import import cutover-operator - - -");
        assertThat(rows(TENANT_A, VALUES.formatted(SCOPE_A1)))
            .as("the carried values of a1 in the acts: multi_choice as choice many without the "
                + "duplicate, text_list as text many in its order, item_reference as ref")
            .containsExactly(
                "2 blocker_ref = worklist://scope-a1/item/4",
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
                "10 summary = An overlong summary of a1",
                "13 blocker_ref = worklist://scope-a1/item/5");
        assertThat(rows(TENANT_A, PROJECTED.formatted(SCOPE_A1)))
            .as("the projection of each value not marked many, with the number, type and field "
                + "of its item and the place of a choice")
            .containsExactly(
                "2 item blocker_ref = worklist://scope-a1/item/4",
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
                "10 item summary = An overlong summary of a1",
                "13 item blocker_ref = worklist://scope-a1/item/5");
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
        assertThat(rows(TENANT_A, DRAFTS.formatted(SCOPE_A1)))
            .as("the drafts 7 and 14 keep their values by field name in their workspace, "
                + "without type")
            .containsExactly("7 {\"notes\": [\"draft note\"], \"colour\": \"red\", "
                    + "\"labels\": [\"beta\"], \"summary\": \"A draft summary of a1\"}",
                "14 {\"notes\": [], \"blocker_ref\": \"worklist://scope-a1/item/6\"}");
        assertThat(entry(TENANT_A, "rule", "D6 item act")).as("eight acts in a1 and in a2")
            .isEqualTo(16L);
        assertThat(entry(TENANT_A, "rule", "D7 draft")).isEqualTo(4L);
        assertThat(entry(TENANT_A, "rule", "D8 closed with act")).isEqualTo(4L);

        assertThat(rows(TENANT_B, ITEM_ACTS.formatted(SCOPE_B1)))
            .as("in b1 of tenant B the same acts import, the closed items 8 and 12 included")
            .containsExactly("2 import import cutover-operator - - -",
                "6 import import cutover-operator - - -",
                "8 import import cutover-operator - - -",
                "9 import import cutover-operator - - -",
                "10 import import cutover-operator - - -",
                "11 import import cutover-operator - - -",
                "12 import import cutover-operator - - -",
                "13 import import cutover-operator - - -");
        assertThat(rows(TENANT_B, VALUES.formatted(SCOPE_B1)))
            .as("the carried values of b1 in the acts")
            .containsExactly(
                "2 blocker_ref = worklist://scope-b1/item/4",
                "2 colour = red",
                "2 due = 2026-11-30",
                "2 effort = 3.5",
                "2 labels = [alpha, beta]",
                "2 notes = [first, second, first]",
                "2 summary = A summary of b1",
                "2 urgent = true",
                "6 legacy = a kept value",
                "8 blocker_ref = worklist://b1/item/2",
                "8 colour = green",
                "8 effort = 2",
                "8 labels = [alpha, beta]",
                "8 summary = A closed summary of b1",
                "9 urgent = false",
                "10 summary = An overlong summary of b1",
                "13 blocker_ref = worklist://scope-b1/item/5");
        assertThat(rows(TENANT_B, PROJECTED.formatted(SCOPE_B1)))
            .as("their projections")
            .containsExactly(
                "2 item blocker_ref = worklist://scope-b1/item/4",
                "2 item colour = red #1",
                "2 item due = 2026-11-30",
                "2 item effort = 3.5",
                "2 item summary = A summary of b1",
                "2 item urgent = true",
                "6 item legacy = a kept value",
                "8 bug blocker_ref = worklist://b1/item/2",
                "8 bug colour = green #2",
                "8 bug effort = 2",
                "8 bug summary = A closed summary of b1",
                "9 item urgent = false",
                "10 item summary = An overlong summary of b1",
                "13 item blocker_ref = worklist://scope-b1/item/5");
        assertThat(rows(TENANT_B, MEMBERS.formatted(SCOPE_B1)))
            .as("and the elements of the lists of b1")
            .containsExactly(
                "2 item labels 0 = alpha",
                "2 item labels 1 = beta",
                "2 item notes 0 = first",
                "2 item notes 1 = second",
                "2 item notes 2 = first",
                "8 bug labels 0 = alpha",
                "8 bug labels 1 = beta");
        assertThat(rows(TENANT_B, DRAFTS.formatted(SCOPE_B1)))
            .as("the drafts 7 and 14 of b1 in their workspace")
            .containsExactly("7 {\"notes\": [\"draft note\"], \"colour\": \"red\", "
                    + "\"labels\": [\"beta\"], \"summary\": \"A draft summary of b1\"}",
                "14 {\"notes\": [], \"blocker_ref\": \"worklist://scope-b1/item/6\"}");
        assertThat(entry(TENANT_B, "rule", "D6 item act")).as("eight acts in b1 and in b2")
            .isEqualTo(16L);
        assertThat(entry(TENANT_B, "rule", "D7 draft")).isEqualTo(4L);
        assertThat(entry(TENANT_B, "rule", "D8 closed with act")).isEqualTo(4L);
    }

    // ------------------------------------------------------------------
    // R5
    // ------------------------------------------------------------------

    @Test
    void every_value_not_carried_is_absent_and_reported_by_address_and_surrogate_key()
            throws SQLException {
        String a1 = "worklist://" + SCOPE_A1 + "/item/";
        long blocker = definition(TENANT_A, SCOPE_A1, "blocker_ref");
        long labels = definition(TENANT_A, SCOPE_A1, "labels");
        long colour = definition(TENANT_A, SCOPE_A1, "colour");
        long effort = definition(TENANT_A, SCOPE_A1, "effort");
        long type = definition(TENANT_A, SCOPE_A1, "type");
        long longKey = definition(TENANT_A, SCOPE_A1,
            "an_attribute_key_that_is_longer_than_the_sixty_three_characters_of_a_field");
        long legacy = definition(TENANT_A, SCOPE_A1, "legacy");
        long retired = definition(TENANT_A, SCOPE_A1, "retired");
        long green = option(TENANT_A, colour, "green");
        long longOption = option(TENANT_A, colour, "o".repeat(201));

        assertThat(refusedValues(TENANT_A, a1))
            .as("each refused value of a1 by item address and the surrogate key of its old "
                + "definition")
            .containsExactly(
                "refused value duplicate | " + a1 + "8 definition " + labels + " | 1",
                "refused value key outside grammar | " + a1 + "8 definition " + longKey + " | 1",
                "refused value no definition | " + a1 + "8 definition none | 1",
                "refused value not an option | " + a1 + "10 definition " + colour + " | 1",
                "refused value not an option | " + a1 + "11 definition " + colour + " | 1",
                "refused value not of its type | " + a1 + "12 definition " + effort + " | 1",
                "refused value option over 200 | " + a1 + "9 definition " + colour + " | 1",
                "refused value ref not an address | " + a1 + "11 definition " + blocker + " | 1",
                "refused value ref not an address | " + a1 + "12 definition " + blocker + " | 1",
                "refused value type blank | " + a1 + "9 definition " + type + " | 1",
                "refused value type over 200 | " + a1 + "10 definition " + type + " | 1");
        Map<String, Long> reasons = new LinkedHashMap<>();
        reasons.put("duplicate", 2L);
        reasons.put("key outside grammar", 2L);
        reasons.put("no definition", 2L);
        reasons.put("not an option", 4L);
        reasons.put("not of its type", 2L);
        reasons.put("option over 200", 2L);
        reasons.put("ref not an address", 4L);
        reasons.put("type blank", 2L);
        reasons.put("type over 200", 2L);
        reasons.put("type option over 200", 1L);
        reasons.put("type option name repeated", 1L);
        reasons.put("type option of another scope", 1L);
        for (Map.Entry<String, Long> reason : reasons.entrySet()) {
            assertThat(entry(TENANT_A, "refusals", reason.getKey()))
                .as("the reason " + reason.getKey() + " counted over a1, a2 and a4")
                .isEqualTo(reason.getValue());
        }
        assertThat(entries(TENANT_A).stream().filter(e -> e.get(2).equals("refusals")))
            .as("and no other reason").hasSize(reasons.size());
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

        for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
            assertThat(rows(tenant, "SELECT count(*) FROM worklist.field_value WHERE text_value "
                    + "IN ('a value under a long key', 'a value of no definition', 'item/4', '5', "
                    + "'see item four', 'worklist://Not_A_Label/item/3')"))
                .as("no refused value stands in the store of " + tenant).containsExactly("0");
            assertThat(rows(tenant, "SELECT count(*) FROM worklist.enumeration_value "
                    + "WHERE char_length(value) > 200"))
                .as("nor the option of 201 characters").containsExactly("0");
            assertThat(rows(tenant, "SELECT count(*) FROM worklist.item_type "
                    + "WHERE btrim(name) = '' OR char_length(name) > 200"))
                .as("nor a type of blanks or over 200 characters").containsExactly("0");
            assertThat(rows(tenant, "SELECT count(*) FROM worklist.control_field "
                    + "WHERE name IN ('type', 'retired') OR char_length(name) > 63"))
                .as("nor a field type, retired or the long key").containsExactly("0");
        }

        String b1 = "worklist://" + SCOPE_B1 + "/item/";
        long blockerOfB = definition(TENANT_B, SCOPE_B1, "blocker_ref");
        long labelsOfB = definition(TENANT_B, SCOPE_B1, "labels");
        long colourOfB = definition(TENANT_B, SCOPE_B1, "colour");
        long effortOfB = definition(TENANT_B, SCOPE_B1, "effort");
        long typeOfB = definition(TENANT_B, SCOPE_B1, "type");
        long longKeyOfB = definition(TENANT_B, SCOPE_B1,
            "an_attribute_key_that_is_longer_than_the_sixty_three_characters_of_a_field");
        long legacyOfB = definition(TENANT_B, SCOPE_B1, "legacy");
        long retiredOfB = definition(TENANT_B, SCOPE_B1, "retired");
        long greenOfB = option(TENANT_B, colourOfB, "green");
        long longOptionOfB = option(TENANT_B, colourOfB, "o".repeat(201));
        assertThat(refusedValues(TENANT_B, b1))
            .as("each refused value of b1 of tenant B by item address and surrogate key")
            .containsExactly(
                "refused value duplicate | " + b1 + "8 definition " + labelsOfB + " | 1",
                "refused value key outside grammar | " + b1 + "8 definition " + longKeyOfB
                    + " | 1",
                "refused value no definition | " + b1 + "8 definition none | 1",
                "refused value not an option | " + b1 + "10 definition " + colourOfB + " | 1",
                "refused value not an option | " + b1 + "11 definition " + colourOfB + " | 1",
                "refused value not of its type | " + b1 + "12 definition " + effortOfB + " | 1",
                "refused value option over 200 | " + b1 + "9 definition " + colourOfB + " | 1",
                "refused value ref not an address | " + b1 + "11 definition " + blockerOfB
                    + " | 1",
                "refused value ref not an address | " + b1 + "12 definition " + blockerOfB
                    + " | 1",
                "refused value type blank | " + b1 + "9 definition " + typeOfB + " | 1",
                "refused value type over 200 | " + b1 + "10 definition " + typeOfB + " | 1");
        Map<String, Long> reasonsOfB = new LinkedHashMap<>();
        reasonsOfB.put("duplicate", 2L);
        reasonsOfB.put("key outside grammar", 2L);
        reasonsOfB.put("no definition", 2L);
        reasonsOfB.put("not an option", 4L);
        reasonsOfB.put("not of its type", 2L);
        reasonsOfB.put("option over 200", 2L);
        reasonsOfB.put("ref not an address", 4L);
        reasonsOfB.put("type blank", 2L);
        reasonsOfB.put("type over 200", 2L);
        reasonsOfB.put("type option over 200", 1L);
        reasonsOfB.put("type option name repeated", 1L);
        reasonsOfB.put("type option of another scope", 1L);
        for (Map.Entry<String, Long> reason : reasonsOfB.entrySet()) {
            assertThat(entry(TENANT_B, "refusals", reason.getKey()))
                .as("the reason " + reason.getKey() + " counted over b1, b2 and b4")
                .isEqualTo(reason.getValue());
        }
        assertThat(entries(TENANT_B).stream().filter(e -> e.get(2).equals("refusals")))
            .as("and no other reason in B").hasSize(reasonsOfB.size());
        assertThat(entry(TENANT_B, "withdrawn definition carried", "definition " + legacyOfB))
            .isEqualTo(1L);
        assertThat(entry(TENANT_B, "withdrawn definition not carried", "definition " + retiredOfB))
            .isZero();
        assertThat(entry(TENANT_B, "definition not carried key outside grammar",
                "definition " + longKeyOfB)).isEqualTo(1L);
        assertThat(entry(TENANT_B, "withdrawn option carried",
                "definition " + colourOfB + " option " + greenOfB)).isEqualTo(1L);
        assertThat(entry(TENANT_B, "option not carried option over 200",
                "definition " + colourOfB + " option " + longOptionOfB)).isEqualTo(1L);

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
                "o".repeat(201), "t".repeat(201), "p".repeat(201), "worklist://a1/item/2",
                "A summary of b1", "A closed summary of b1", "An open item of b1",
                "see item four", "Not_A_Label", "An item with refused values only",
                "An item of a chosen type of a4", "scope-a1", "scope-b1", "scope-a4")) {
            assertThat(text).as("the report holds no title, text, value, key or scope name: "
                + literal).doesNotContain(literal);
        }
        assertThat(words).as("nor any attribute key, option name or single-word value")
            .doesNotContain("summary", "effort", "due", "urgent", "colour", "labels",
                "blocker_ref", "notes", "legacy", "retired", "red", "green", "alpha", "beta",
                "small", "large", "first", "second", "story", "bug", "task", "epic", "spike");
    }

    /** The refused values of the report of a tenant whose address begins as given. */
    private static List<String> refusedValues(UUID tenant, String address) {
        return entries(tenant).stream()
            .filter(e -> e.get(2).startsWith("refused value ") && e.get(3).startsWith(address))
            .map(e -> e.get(2) + " | " + e.get(3) + " | " + e.get(4)).sorted().toList();
    }

    // ------------------------------------------------------------------
    // R12, second half
    // ------------------------------------------------------------------

    @Test
    void a_short_reference_becomes_the_address_in_the_scope_of_its_item_and_others_stay_or_are_reported()
            throws SQLException {
        assertThat(rows(TENANT_A, REFS.formatted(SCOPE_A1)))
            .as("in the acts of a1: item/4 and 5 become addresses by the name scope-a1, the "
                + "address of item 8 stays as it stands")
            .containsExactly("2 worklist://scope-a1/item/4", "8 worklist://a1/item/2",
                "13 worklist://scope-a1/item/5");
        assertThat(rows(TENANT_A, DRAFT_REFS.formatted(SCOPE_A1)))
            .as("and in the draft 14: item/6 becomes the address")
            .containsExactly("14 worklist://scope-a1/item/6");
        assertThat(rows(TENANT_B, REFS.formatted(SCOPE_B1)))
            .as("in the acts of b1 of tenant B, by the name scope-b1")
            .containsExactly("2 worklist://scope-b1/item/4", "8 worklist://b1/item/2",
                "13 worklist://scope-b1/item/5");
        assertThat(rows(TENANT_B, DRAFT_REFS.formatted(SCOPE_B1)))
            .as("and in its draft 14")
            .containsExactly("14 worklist://scope-b1/item/6");
        for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
            assertThat(entry(tenant, "rule", "D15"))
                .as("three references made whole in each scope with items of " + tenant)
                .isEqualTo(6L);
            assertThat(entry(tenant, "rule", "D14 item_reference"))
                .as("and four references carried there, the address of item 8 with them")
                .isEqualTo(8L);
            assertThat(entry(tenant, "refusals", "ref not an address"))
                .as("the reference in no form of an address and the one whose scope is no name, "
                    + "in each scope with items, are not carried").isEqualTo(4L);
        }
        assertThat(refusedValues(TENANT_A, "worklist://" + SCOPE_A1 + "/item/").stream()
                .filter(line -> line.startsWith("refused value ref not an address")).toList())
            .as("they stand in the report by item address and definition, items 11 and 12")
            .containsExactly(
                "refused value ref not an address | worklist://" + SCOPE_A1 + "/item/11 definition "
                    + definition(TENANT_A, SCOPE_A1, "blocker_ref") + " | 1",
                "refused value ref not an address | worklist://" + SCOPE_A1 + "/item/12 definition "
                    + definition(TENANT_A, SCOPE_A1, "blocker_ref") + " | 1");
        for (String name : List.of("scope-a1", "scope-a2", "scope-a3", "scope-a4", "scope-b1",
                "scope-b2", "scope-b3", "scope-b4")) {
            assertThat(firstRun.stdout()).as("the report names no scope by its name: " + name)
                .doesNotContain(name);
        }
    }

    // ------------------------------------------------------------------
    // R14, second half
    // ------------------------------------------------------------------

    /**
     * The count of the idempotency keys starts from the time of the rename
     * (D16), and a probe cannot wait the more than 24 hours that have to lie
     * between rename and copy for a key to be counted by the one and not by
     * the other. So the probe moves the time of the rename 30 hours back
     * instead, as the administrative role, the owner of the table, with the
     * trigger that keeps {@code renamed_at} switched off for that one update
     * and on again: the trigger binds every role, its owner included, and
     * switching it off takes its owner (or a superuser, which the probe does
     * not use). That the trigger refuses every change of
     * {@code renamed_at} is shown by {@code CutoverRenameIT}; here it is the
     * count. On a database of its own, so the moved time touches no other
     * case.
     */
    @Test
    void the_keys_younger_than_24_hours_are_counted_from_the_rename_not_from_the_copy()
            throws SQLException {
        String aged = CutoverStock.legacyLine(harness, "copy_aged_keys", null);
        CutoverStock.stageAll(aged);
        CutoverStock.stageAgedKeys(aged);
        try (Connection admin = CutoverStock.asAdmin(harness, aged)) {
            assertThat(CutoverStock.outcome(admin, RENAME)).as("the rename ran")
                .isEqualTo(NOT_REFUSED);
            CutoverStock.exec(admin, "ALTER TABLE worklist_cutover.cutover "
                + "DISABLE TRIGGER cutover_opens_once");
            CutoverStock.exec(admin, "UPDATE worklist_cutover.cutover "
                + "SET renamed_at = renamed_at - interval '" + RENAMED_EARLIER + "'");
            CutoverStock.exec(admin, "ALTER TABLE worklist_cutover.cutover "
                + "ENABLE TRIGGER cutover_opens_once");
        }
        CutoverStock.newLine(aged);
        MigrationHarness.Psql run = CutoverStock.copy(harness, "copy_aged_keys", "ON_ERROR_STOP=1",
            "actor=" + ACTOR, CutoverStock.scopes(harness));
        assertThat(run.exitCode()).as("the copy ran: " + run.stderr()).isZero();
        try (Connection migrator = CutoverStock.asMigrator(aged)) {
            assertThat(CutoverStock.scalar(migrator, "SELECT now() - renamed_at > interval '"
                    + RENAMED_EARLIER + "' FROM worklist_cutover.cutover"))
                .as("the rename lies more than 30 hours before the copy").isEqualTo("t");
        }
        List<List<String>> lines = CutoverStock.report(run.stdout());
        for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
            assertThat(lines.stream().filter(line -> line.get(1).equals(tenant.toString())
                        && line.get(2).equals("idempotency key younger than 24 hours"))
                    .map(line -> line.get(3) + " " + line.get(4)).toList())
                .as("counted for " + tenant + ": the keys spent an hour before they were written, "
                    + "in the two scopes with items, and the one of 40 hours, which lies less "
                    + "than 24 hours before the rename and more than 24 hours before the copy; "
                    + "not the one of 60 hours, nor the one of October")
                .containsExactly("idempotency_key 3");
            assertThat(lines.stream().filter(line -> line.get(1).equals(tenant.toString())
                        && line.get(2).equals("table old") && line.get(3).equals("idempotency_key"))
                    .map(line -> line.get(4)).toList())
                .as("of six spent keys of " + tenant).containsExactly("6");
        }
    }

    // ------------------------------------------------------------------
    // R15
    // ------------------------------------------------------------------

    @Test
    void an_empty_list_is_carried_as_the_empty_list_in_the_act_and_in_the_draft()
            throws SQLException {
        assertThat(rows(TENANT_A, EMPTY_LISTS.formatted(SCOPE_A1)))
            .as("item 13 of a1: its act writes the empty multi-choice and the empty text list, "
                + "each a list without element and without projection")
            .containsExactly("13 labels choice many elements 0 members 0",
                "13 notes text many elements 0 members 0");
        assertThat(rows(TENANT_A, DRAFT_NOTES.formatted(SCOPE_A1)))
            .as("the draft 14 of a1 keeps its empty text list as []")
            .containsExactly("14 []");
        assertThat(rows(TENANT_B, EMPTY_LISTS.formatted(SCOPE_B1)))
            .as("and so in b1 of tenant B")
            .containsExactly("13 labels choice many elements 0 members 0",
                "13 notes text many elements 0 members 0");
        assertThat(rows(TENANT_B, DRAFT_NOTES.formatted(SCOPE_B1)))
            .containsExactly("14 []");
        for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
            assertThat(entry(tenant, "rule", "D14 empty list"))
                .as("three empty lists in each scope with items of " + tenant).isEqualTo(6L);
        }
    }

    // ------------------------------------------------------------------
    // R16
    // ------------------------------------------------------------------

    @Test
    void a_type_that_names_a_refused_option_gives_no_type_and_is_reported() throws SQLException {
        String a4 = "worklist://" + SCOPE_A4 + "/item/";
        long type = definition(TENANT_A, SCOPE_A4, "type");
        assertThat(rows(TENANT_A, VERSIONS.formatted(SCOPE_A4)))
            .as("a4: the type task its carried option names, and item; no control field")
            .containsExactly("item v1 active seed fields 0", "task v1 active seed fields 0");
        assertThat(rows(TENANT_A, TYPED_ITEMS.formatted(SCOPE_A4)))
            .as("item 1 is a task; the items of the option over 200 characters, of epic, "
                + "repeated after trimming, and of spike, of another scope, are items")
            .containsExactly("1 task v1", "2 item v1", "3 item v1", "4 item v1");
        assertThat(refusedValues(TENANT_A, a4))
            .as("each of the three values of type is reported, with the reason of its option")
            .containsExactly(
                "refused value type option name repeated | " + a4 + "3 definition " + type + " | 1",
                "refused value type option of another scope | " + a4 + "4 definition " + type
                    + " | 1",
                "refused value type option over 200 | " + a4 + "2 definition " + type + " | 1");
        assertThat(rows(TENANT_A, ITEM_ACTS.formatted(SCOPE_A4)))
            .as("type is no field, so no item of a4 holds a carried value or gets an act")
            .isEmpty();

        String b4 = "worklist://" + SCOPE_B4 + "/item/";
        long typeOfB = definition(TENANT_B, SCOPE_B4, "type");
        assertThat(rows(TENANT_B, VERSIONS.formatted(SCOPE_B4)))
            .as("b4 of tenant B: task and item")
            .containsExactly("item v1 active seed fields 0", "task v1 active seed fields 0");
        assertThat(rows(TENANT_B, TYPED_ITEMS.formatted(SCOPE_B4)))
            .containsExactly("1 task v1", "2 item v1", "3 item v1", "4 item v1");
        assertThat(refusedValues(TENANT_B, b4))
            .containsExactly(
                "refused value type option name repeated | " + b4 + "3 definition " + typeOfB
                    + " | 1",
                "refused value type option of another scope | " + b4 + "4 definition " + typeOfB
                    + " | 1",
                "refused value type option over 200 | " + b4 + "2 definition " + typeOfB + " | 1");
        assertThat(rows(TENANT_B, ITEM_ACTS.formatted(SCOPE_B4))).isEmpty();
    }

    // ------------------------------------------------------------------
    // R17
    // ------------------------------------------------------------------

    @Test
    void an_item_whose_values_are_all_refused_gets_one_act_without_a_value() throws SQLException {
        assertThat(rows(TENANT_A, BARE_ACTS.formatted(SCOPE_A1)))
            .as("the open item 11 and the closed item 12 of a1: one act import each, bound to "
                + "version 1, without a value, a list or a projection")
            .containsExactly("11 open import import v1 values 0 lists 0 projections 0",
                "12 closed import import v1 values 0 lists 0 projections 0");
        assertThat(rows(TENANT_B, BARE_ACTS.formatted(SCOPE_B1)))
            .as("and so in b1 of tenant B")
            .containsExactly("11 open import import v1 values 0 lists 0 projections 0",
                "12 closed import import v1 values 0 lists 0 projections 0");
    }

    // ------------------------------------------------------------------
    // The head of the report
    // ------------------------------------------------------------------

    @Test
    void the_report_opens_with_the_start_of_the_run_and_its_actor() {
        assertThat(report.subList(0, 2).stream().map(line -> line.get(1) + " " + line.get(2) + " "
                + line.get(3)).toList())
            .as("the first two lines are the head of the run")
            .containsExactly("run head started", "run head actor");
        assertThat(report.get(0).get(4)).as("the start, in UTC")
            .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{6}Z");
        assertThat(report.get(1).get(4)).as("the actor as given").isEqualTo(ACTOR);
        assertThat(report.stream().filter(line -> line.get(2).equals("head")))
            .as("and the head holds nothing else").hasSize(2);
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
            "actor=" + ACTOR, CutoverStock.scopes(harness));
        assertThat(second.exitCode()).as("the second run ran: " + second.stderr()).isZero();
        Map<String, List<String>> after = new TreeMap<>();
        for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
            after.putAll(CutoverContent.of(url, tenant));
        }
        assertThat(before.keySet()).as("the content covers every table of the store line")
            .hasSize(2 * 32);
        assertThat(after).as("the same rows, by content and by the rows their keys point at")
            .isEqualTo(before);
        assertThat(before.get("item@" + TENANT_A)).as("of a stock that is there").hasSize(32);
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
                .as("yet the copy carried every item of " + tenant).containsExactly("32");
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
            "ON_ERROR_STOP=1", "actor=" + ACTOR, CutoverStock.scopes(harness));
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
     * The rows of the new store per tenant after the copy: the 138 rows of
     * the tables both lines carry (the counts of R2); 9 item types, 9
     * versions and 9 acts on them (three types in a1 and a2, item in a3, task
     * and item in a4); 13 enumerations (colour and labels per type in a1 and
     * a2, size in a3) with 26 values (two each); 56 control fields (nine per
     * type in a1 and a2, two in a3, none in a4); 16 acts on items (eight in
     * a1 and a2); 28 values not marked many and their 28 projections; 10
     * lists (labels and notes of item 2, labels of 8, the two empty ones of
     * 13, in a1 and a2) with 14 elements and their 14 projections; and 4
     * draft workspaces (7 and 14 in a1 and a2).
     */
    private static final int NEW_ROWS_PER_TENANT = 138 + 9 + 9 + 9 + 13 + 26 + 56 + 16 + 28 + 28
        + 10 + 14 + 14 + 4;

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

    /** The acts on the types of a scope: type, sequence, kind, actor, path, version, the rest. */
    private static final String TYPE_ACTS = """
        SELECT t.name || ' ' || a.sequence || ' ' || a.kind || ' ' || a.actor_subject || ' '
               || a.path || ' v' || v.version || ' ' || coalesce(a.permission, '-') || ' '
               || coalesce(a.authentication_level, '-') || ' '
               || coalesce(a.actor_owner_subject, '-')
          FROM worklist.item_type_act a
          JOIN worklist.item_type t ON t.id = a.item_type_id
          JOIN worklist.type_schema_version v ON v.id = a.definition_version_id
         WHERE a.scope_id = '%s'
         ORDER BY 1
        """;

    /** The items of a scope with their type and the version they are bound to. */
    private static final String TYPED_ITEMS = """
        SELECT i.number || ' ' || t.name || ' ' || coalesce('v' || v.version, 'unversioned')
          FROM worklist.item i
          JOIN worklist.item_type t ON t.id = i.item_type_id
          LEFT JOIN worklist.type_schema_version v ON v.id = i.type_schema_version_id
         WHERE i.scope_id = '%s'
         ORDER BY i.number
        """;

    /** The acts on the items of a scope: number, kind, path, actor and the empty rest. */
    private static final String ITEM_ACTS = """
        SELECT i.number || ' ' || a.kind || ' ' || a.path || ' ' || a.actor_subject || ' '
               || coalesce(a.permission, '-') || ' ' || coalesce(a.authentication_level, '-')
               || ' ' || coalesce(a.actor_owner_subject, '-')
          FROM worklist.item_act a
          JOIN worklist.item i ON i.id = a.item_id
         WHERE a.scope_id = '%s'
         ORDER BY i.number
        """;

    /** The draft workspaces of a scope, by item number. */
    private static final String DRAFTS = """
        SELECT i.number || ' ' || d.document::text
          FROM worklist.item_draft_fields d
          JOIN worklist.item i ON i.id = d.item_id
         WHERE d.scope_id = '%s'
         ORDER BY i.number
        """;

    /** The references in the acts of a scope, by item number. */
    private static final String REFS = """
        SELECT i.number || ' ' || fv.text_value
          FROM worklist.field_value fv
          JOIN worklist.item_act a ON a.id = fv.act_id
          JOIN worklist.item i ON i.id = a.item_id
         WHERE fv.scope_id = '%s' AND fv.value_type = 'ref'
         ORDER BY i.number
        """;

    /** The references in the draft workspaces of a scope. */
    private static final String DRAFT_REFS = """
        SELECT i.number || ' ' || (d.document ->> 'blocker_ref')
          FROM worklist.item_draft_fields d
          JOIN worklist.item i ON i.id = d.item_id
         WHERE d.scope_id = '%s' AND d.document ->> 'blocker_ref' IS NOT NULL
         ORDER BY i.number
        """;

    /** The text lists in the draft workspaces of a scope. */
    private static final String DRAFT_NOTES = """
        SELECT i.number || ' ' || (d.document -> 'notes')::text
          FROM worklist.item_draft_fields d
          JOIN worklist.item i ON i.id = d.item_id
         WHERE d.scope_id = '%s' AND jsonb_typeof(d.document -> 'notes') = 'array'
           AND jsonb_array_length(d.document -> 'notes') = 0
         ORDER BY i.number
        """;

    /** The lists of item 13 of a scope, with their elements and projections. */
    private static final String EMPTY_LISTS = """
        SELECT i.number || ' ' || f.name || ' ' || f.type || ' '
               || CASE WHEN f.many THEN 'many' ELSE 'one' END
               || ' elements ' || (SELECT count(*) FROM worklist.item_field_list_element e
                                    WHERE e.field_list_id = l.id)
               || ' members ' || (SELECT count(*) FROM worklist.item_field_member m
                                   WHERE m.field_list_id = l.id)
          FROM worklist.item_field_list l
          JOIN worklist.item_act a ON a.id = l.act_id
          JOIN worklist.item i ON i.id = a.item_id
          JOIN worklist.control_field f ON f.id = l.control_field_id
         WHERE l.scope_id = '%s' AND i.number = 13
         ORDER BY f.name
        """;

    /** The versions of the types of a scope, with the number of their fields. */
    private static final String VERSIONS = """
        SELECT t.name || ' v' || v.version || ' ' || v.state || ' '
               || CASE WHEN v.seed THEN 'seed' ELSE 'defined' END || ' fields '
               || (SELECT count(*) FROM worklist.control_field f
                    WHERE f.definition_version_id = v.id)
          FROM worklist.item_type t
          JOIN worklist.type_schema_version v ON v.item_type_id = t.id
         WHERE t.scope_id = '%s'
         ORDER BY 1
        """;

    /** The acts of items 11 and 12 of a scope, with what each writes. */
    private static final String BARE_ACTS = """
        SELECT i.number || ' ' || i.phase || ' ' || a.kind || ' ' || a.path || ' v' || v.version
               || ' values ' || (SELECT count(*) FROM worklist.field_value fv
                                  WHERE fv.act_id = a.id)
               || ' lists ' || (SELECT count(*) FROM worklist.item_field_list l
                                 WHERE l.act_id = a.id)
               || ' projections ' || ((SELECT count(*) FROM worklist.item_field_value p
                                        WHERE p.item_id = i.id)
                                      + (SELECT count(*) FROM worklist.item_field_member m
                                          WHERE m.item_id = i.id))
          FROM worklist.item i
          JOIN worklist.item_act a ON a.item_id = i.id
          JOIN worklist.type_schema_version v ON v.id = i.type_schema_version_id
         WHERE i.scope_id = '%s' AND i.number IN (11, 12)
         ORDER BY i.number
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
    private static long definition(UUID tenant, UUID scope, String key) throws SQLException {
        try (Connection c = CutoverStock.asMigrator(url);
             PreparedStatement st = c.prepareStatement("SELECT pk FROM "
                 + "worklist_legacy.attribute_definition WHERE scope_id = ? AND key = ?")) {
            CutoverStock.bind(c, tenant);
            st.setObject(1, scope);
            st.setString(2, key);
            try (ResultSet rs = st.executeQuery()) {
                assertThat(rs.next()).as("the stock declares " + key).isTrue();
                return rs.getLong(1);
            }
        }
    }

    /** The surrogate key of an option of the stock, by its definition and name. */
    private static long option(UUID tenant, long definition, String name) throws SQLException {
        try (Connection c = CutoverStock.asMigrator(url);
             PreparedStatement st = c.prepareStatement("SELECT pk FROM "
                 + "worklist_legacy.attribute_option WHERE definition_pk = ? AND name = ?")) {
            CutoverStock.bind(c, tenant);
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
