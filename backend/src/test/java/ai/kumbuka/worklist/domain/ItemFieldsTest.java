/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The value handling under the field naming, without a database.
 *
 * <p>Everything here decides whether two values are the same value, and that
 * one question carries two guarantees: that a write changing nothing writes
 * nothing, and that a read answer sent straight back is accepted rather than
 * discarded. It is worth testing on its own, at unit speed, rather than only
 * through the store — a failure here should say which conversion is wrong,
 * not that an update behaved oddly.
 */
class ItemFieldsTest {

    // ------------------------------------------------------------------
    // The canonical naming.
    // ------------------------------------------------------------------

    @Test
    void an_unknown_name_is_refused_and_named() {
        WorklistException refusal = (WorklistException) catchThrowable(() ->
            Field.resolve(Addressed.ITEM, Map.of("Titel", "the predecessor's spelling")));

        assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.ARGUMENT_UNKNOWN);
        assertThat(refusal.offenders()).isEmpty();
        assertThat(refusal.accepts()).contains("fields.title").doesNotContain("Titel");
    }

    /**
     * Case matters, and deliberately.
     *
     * <p>Accepting {@code Title} for {@code title} would reintroduce the
     * two-spellings defect in a friendlier costume: both would work, callers
     * would settle on different ones, and the day one stopped being accepted
     * would be a mystery.
     */
    @Test
    void the_name_is_matched_case_sensitively() {
        assertThat(Field.byCanonicalName(Addressed.ITEM, "title")).contains(Field.TITLE);
        assertThat(Field.byCanonicalName(Addressed.ITEM, "Title")).isEmpty();
    }

    @Test
    void the_settable_names_are_the_ones_a_caller_may_change() {
        assertThat(Field.settableNames(Addressed.ITEM))
            .contains("title", "description", "status", "milestone", "type", "values",
                "references", "relations", "contributor", "parent", "priority", "severity",
                "due_date")
            .doesNotContain("id", "number", "selector", "created_at",
                "conflict_token", "tags", "creator", "close_date", "schema_version",
                "attributes");
    }

    /**
     * A control field of a scope's item type is not a field of its own, and
     * that is the change the whole schema mechanism rests on.
     *
     * <p>{@code cluster} and {@code size} were entries in this enum, so a
     * further axis was a code change. They travel inside {@code values} now,
     * under the name the version of the item's type declares them with, and a
     * further one of them is a new version of a schema. {@code priority} is a
     * field since the property core (DEC-0037 C3), with the standard's value
     * set; a control field of that name stays inside {@code values}. The
     * attributes of wave B are no field any more.
     */
    @Test
    void a_control_field_is_not_a_field_of_its_own() {
        assertThat(Field.byCanonicalName(Addressed.ITEM, "cluster")).isEmpty();
        assertThat(Field.byCanonicalName(Addressed.ITEM, "size")).isEmpty();
        assertThat(Field.byCanonicalName(Addressed.ITEM, "component")).isEmpty();
        assertThat(Field.byCanonicalName(Addressed.ITEM, "values")).contains(Field.VALUES);
        assertThat(Field.byCanonicalName(Addressed.ITEM, "attributes")).isEmpty();
    }

    // ------------------------------------------------------------------
    // Text.
    // ------------------------------------------------------------------

    @Test
    void blank_text_is_the_same_absence_as_null() {
        assertThat(ItemFields.text(Field.DESCRIPTION, null)).isEmpty();
        assertThat(ItemFields.text(Field.DESCRIPTION, "   ")).isEmpty();
        assertThat(ItemFields.text(Field.DESCRIPTION, " on file ")).contains("on file");
    }

    /**
     * A scalar field stays strict about its type, unlike a list element.
     *
     * <p>A caller echoing a list back may hold its elements as uuids or as
     * the strings they became in transit, so those are rendered. A number
     * where a title belongs is a real mistake and is refused.
     */
    @Test
    void a_scalar_field_refuses_a_value_that_is_not_text() {
        WorklistException refusal = (WorklistException) catchThrowable(() ->
            ItemFields.text(Field.TITLE, 42));

        assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(refusal.offenders()).containsExactly("fields.title");
    }

    // ------------------------------------------------------------------
    // The set-valued fields.
    // ------------------------------------------------------------------

    /**
     * Sorted, distinct, and blank-free — which is what makes re-sending a
     * read answer in another order NOT a change.
     */
    @Test
    void tokens_are_normalised_to_a_sorted_distinct_set() {
        assertThat(ItemFields.tokens(Field.DEFAULT_COLUMNS, List.of("b", "a", "a", " ")))
            .containsExactly("a", "b");
        assertThat(ItemFields.tokens(Field.DEFAULT_COLUMNS, new String[] {"b", "a"}))
            .as("an array and a list are the same value — a caller that read the answer "
                + "out of the entity has one, out of a payload the other")
            .containsExactly("a", "b");
        assertThat(ItemFields.tokens(Field.DEFAULT_COLUMNS, null)).isEmpty();
    }

    @Test
    void a_set_field_refuses_a_value_that_is_not_a_collection() {
        WorklistException refusal = (WorklistException) catchThrowable(() ->
            ItemFields.tokens(Field.RELATIONS, "not a list"));

        assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(refusal.offenders()).containsExactly("fields.relations");
    }

    /**
     * The control fields a write names are a map, free of absences.
     *
     * <p>A field present with a null value is a field the write does not name
     * (C7.4) and is dropped: a value is never removed by an update, and a
     * written value changes only by a later act (REA-0019 D8). A value that is
     * no object is refused naming {@code fields.values}.
     */
    @Test
    void values_are_a_map_without_absences() {
        Map<String, Object> given = new java.util.LinkedHashMap<>();
        given.put("size", "L");
        given.put("cluster", "CORE");
        given.put("priority", null);

        assertThat(ItemFields.values(given))
            .containsExactly(Map.entry("size", "L"), Map.entry("cluster", "CORE"));
        assertThat(ItemFields.values(null)).isEmpty();

        WorklistException refusal = (WorklistException) catchThrowable(() ->
            ItemFields.values(List.of("not a map")));
        assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(refusal.offenders()).containsExactly("fields.values");
    }

    /**
     * The reference list keeps its order and normalises each entry.
     *
     * <p>The order is the reader's and is part of the value, so it is NOT
     * sorted away — unlike the relation set, where the order carries nothing.
     * That asymmetry is the whole difference between a list and a set, and
     * getting it the wrong way round would either lose the reader's order or
     * report a reordering as a change.
     */
    @Test
    void references_keep_their_order_and_a_blank_label_is_an_absent_one() {
        List<Map<String, Object>> normalised = ItemFields.references(List.of(
            Map.of("label", " the design ", "target", " docs/a.md "),
            Map.of("label", "   ", "target", "docs/b.md")));

        assertThat(normalised).hasSize(2);
        assertThat(normalised.get(0))
            .containsEntry("label", "the design")
            .containsEntry("target", "docs/a.md");
        assertThat(normalised.get(1).get("label"))
            .as("a blank label is the same absence as no label — two entries differing "
                + "only in which spelling of nothing they carry would compare unequal")
            .isNull();

        WorklistException refusal = (WorklistException) catchThrowable(() ->
            ItemFields.references(List.of(Map.of("label", "no target"))));
        assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(refusal.offenders()).containsExactly("fields.references");
    }

    /**
     * The relation set is sorted, distinct, and typed on both halves.
     *
     * <p>The type is the display name a scope declared it under, the item is
     * the canonical address {@code worklist://<scope>/item/<number>}. Sorted
     * because it is a set: a caller re-sending a read answer would otherwise
     * present the same edges in another order and the comparison would
     * report a change nobody made.
     */
    @Test
    void relations_are_normalised_to_a_sorted_distinct_set_of_typed_edges() {
        String type = "blocks";
        String one = "worklist://kumbuka/item/10";
        String two = "worklist://kumbuka/item/20";

        List<Map<String, Object>> normalised = ItemFields.relations(List.of(
            Map.of("type", type, "item", two),
            Map.of("type", type, "item", one),
            Map.of("type", type, "item", two)));

        assertThat(normalised)
            .as("sorted by target address then type name, distinct in the value's own form")
            .containsExactly(
                Map.of("type", type, "item", one),
                Map.of("type", type, "item", two));

        WorklistException typeless = (WorklistException) catchThrowable(() ->
            ItemFields.relations(List.of(Map.of("item", one))));
        assertThat(typeless.reason())
            .as("an edge without a type is the predecessor's untyped one, and every "
                + "machine reader of it has to guess whether it blocks")
            .isEqualTo(WorklistException.Reason.INVALID_VALUE);

        WorklistException uuidTyped = (WorklistException) catchThrowable(() ->
            ItemFields.relations(List.of(Map.of(
                "type", UUID.randomUUID().toString(), "item", one))));
        assertThat(uuidTyped.reason())
            .as("a uuid where a name is expected is a form refusal named on the field")
            .isEqualTo(WorklistException.Reason.INVALID_VALUE);

        WorklistException uuidItem = (WorklistException) catchThrowable(() ->
            ItemFields.relations(List.of(Map.of(
                "type", type, "item", UUID.randomUUID().toString()))));
        assertThat(uuidItem.reason())
            .as("and a uuid where an address is expected is the same refusal — the "
                + "reader sees the address form, so the writer sends it back")
            .isEqualTo(WorklistException.Reason.INVALID_VALUE);
    }

    /**
     * An item type travels by its name, not by an identity (ADR-0042 stage
     * R3): a uuid where the type's name is expected is a form refusal, as it is
     * for a status, a workstream or a relation type.
     */
    @Test
    void a_uuid_where_an_item_type_name_is_expected_is_refused_and_a_name_passes() {
        WorklistException refusal = (WorklistException) catchThrowable(() ->
            ItemFields.refuseUuidShape(Field.TYPE.path(),
                "00000000-0000-0000-0000-00000000000a"));

        assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(refusal.offenders())
            .as("the refusal names the argument the value arrived on, and never the value")
            .containsExactly("fields.type");
        assertThat(refusal.getMessage()).doesNotContain("00000000-0000-0000-0000-00000000000a");
        assertThat(catchThrowable(() ->
            ItemFields.refuseUuidShape(Field.TYPE.path(), "task")))
            .as("and a name is not a uuid, so it passes")
            .isNull();
    }

    // ------------------------------------------------------------------
    // The property core (DEC-0037 C3, TAR-0002 Annex A2).
    // ------------------------------------------------------------------

    /**
     * {@code priority} takes the four values of the standard and nothing else;
     * the empty absence clears it. The set is written here from the node, not
     * read from the class under test.
     */
    @Test
    void priority_takes_the_four_values_of_the_standard_and_refuses_any_other() {
        for (String value : List.of("high", "medium", "low", "unassigned")) {
            assertThat(ItemFields.oneOf(Field.PRIORITY, ItemFields.PRIORITIES, value))
                .contains(value);
        }
        assertThat(ItemFields.oneOf(Field.PRIORITY, ItemFields.PRIORITIES, " ")).isEmpty();

        for (String outside : List.of("P1", "urgent", "High", "blocker")) {
            WorklistException refusal = (WorklistException) catchThrowable(() ->
                ItemFields.oneOf(Field.PRIORITY, ItemFields.PRIORITIES, outside));
            assertThat(refusal.reason())
                .as("'%s' lies outside the value set of priority", outside)
                .isEqualTo(WorklistException.Reason.INVALID_VALUE);
            assertThat(refusal.offenders()).containsExactly("fields.priority");
        }
    }

    /** {@code severity} takes the six values of the standard and nothing else. */
    @Test
    void severity_takes_the_six_values_of_the_standard_and_refuses_any_other() {
        for (String value : List.of("blocker", "critical", "major", "normal", "minor",
                "unassigned")) {
            assertThat(ItemFields.oneOf(Field.SEVERITY, ItemFields.SEVERITIES, value))
                .contains(value);
        }

        for (String outside : List.of("high", "trivial", "Major")) {
            WorklistException refusal = (WorklistException) catchThrowable(() ->
                ItemFields.oneOf(Field.SEVERITY, ItemFields.SEVERITIES, outside));
            assertThat(refusal.reason())
                .as("'%s' lies outside the value set of severity", outside)
                .isEqualTo(WorklistException.Reason.INVALID_VALUE);
            assertThat(refusal.offenders()).containsExactly("fields.severity");
        }
    }

    /**
     * The contributors keep the caller's order, drop a repeat and refuse an
     * entry that is no identity.
     */
    @Test
    void contributors_keep_their_order_and_refuse_an_entry_that_is_no_identity() {
        assertThat(ItemFields.contributors(List.of("agent-b", " person-a ", "agent-b")))
            .containsExactly("agent-b", "person-a");
        assertThat(ItemFields.contributors(null)).isEmpty();
        assertThat(ItemFields.contributors(List.of())).isEmpty();

        for (Object malformed : List.<Object>of(List.of("  "), List.of(7), "person-a",
                List.of("x".repeat(256)))) {
            WorklistException refusal = (WorklistException) catchThrowable(() ->
                ItemFields.contributors(malformed));
            assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
            assertThat(refusal.offenders()).containsExactly("fields.contributor");
        }

        List<String> many = new java.util.ArrayList<>();
        for (int i = 0; i < 51; i++) {
            many.add("identity-" + i);
        }
        assertThat(((WorklistException) catchThrowable(() -> ItemFields.contributors(many)))
            .reason())
            .as("fifty contributors at most")
            .isEqualTo(WorklistException.Reason.INVALID_VALUE);
    }

    /** {@code creator} and {@code close_date} are the service's; the caller sets the rest. */
    @Test
    void creator_and_close_date_are_carried_and_read_only() {
        for (String name : List.of("creator", "close_date")) {
            assertThat(Field.byCanonicalName(Addressed.ITEM, name)).isPresent();
            assertThat(Field.byCanonicalName(Addressed.ITEM, name).orElseThrow()
                .settableOn(Addressed.ITEM))
                .as("%s is set by the service (TAR-0002 B4)", name)
                .isFalse();
        }
    }

    // ------------------------------------------------------------------
    // The comparison the read-only fields are checked with.
    // ------------------------------------------------------------------

    @Test
    void a_read_only_value_compares_equal_across_its_renderings() {
        UUID id = UUID.randomUUID();
        Instant when = Instant.parse("2026-09-01T12:00:00Z");

        assertThat(ItemFields.unchangedAsText(id, id.toString()))
            .as("a caller echoing a read answer may have carried the uuid through as a "
                + "string, and treating that as a change would make every honest round "
                + "trip a refusal")
            .isTrue();
        assertThat(ItemFields.unchangedAsText(when, when.toString())).isTrue();
        assertThat(ItemFields.unchangedAsText(null, null)).isTrue();
        assertThat(ItemFields.unchangedAsText(id, UUID.randomUUID().toString())).isFalse();
        assertThat(ItemFields.unchangedAsText(null, "something")).isFalse();
    }

    /**
     * The predicates are an object of the read answer, set by the service
     * from the status: read-only, and an echo with its members in another
     * order is still the value held (REA-0011 S3).
     */
    @Test
    void the_predicates_are_read_only_and_compare_as_an_object() {
        assertThat(Field.byCanonicalName(Addressed.ITEM, "predicates"))
            .contains(Field.PREDICATES);
        assertThat(Field.PREDICATES.settableOn(Addressed.ITEM))
            .as("a predicate holds because the status declares it (REA-0011 D1)")
            .isFalse();

        Map<String, Object> held = new java.util.LinkedHashMap<>();
        held.put("closed", false);
        held.put("actionable", true);
        held.put("in_progress", false);
        Map<String, Object> reordered = new java.util.LinkedHashMap<>();
        reordered.put("in_progress", false);
        reordered.put("closed", false);
        reordered.put("actionable", true);

        assertThat(ItemFields.unchangedAsText(held, reordered)).isTrue();
        assertThat(ItemFields.unchangedAsText(held, Map.of("closed", true, "actionable", true,
            "in_progress", false))).isFalse();
    }

    // ------------------------------------------------------------------
    // The two patterns, and the inputs that made them worth writing out.
    // ------------------------------------------------------------------

    @Test
    void the_selector_token_pattern_accepts_every_view_and_rejects_upper_case() {
        for (String view : Selector.VIEWS) {
            assertThat(Selector.TOKEN_PATTERN.matcher(view).matches())
                .as("'%s' is a view and the form has to admit it", view)
                .isTrue();
        }
        assertThat(Selector.TOKEN_PATTERN.matcher("a").matches()).isTrue();
        assertThat(Selector.TOKEN_PATTERN.matcher("d-gtm").matches()).isTrue();
        assertThat(Selector.TOKEN_PATTERN.matcher("chore09").matches()).isTrue();

        assertThat(Selector.TOKEN_PATTERN.matcher("FEAT").matches())
            .as("upper case is REJECTED and never folded. That is a decision taken with "
                + "the view model, not a discovery: ADR-0009 fixes the four address parts "
                + "and says nothing about the case of the selector, and the rest of the "
                + "address settles it the same way — the scope is a DNS label, and folding "
                + "would make two strings resolve to one selector")
            .isFalse();
        assertThat(Selector.TOKEN_PATTERN.matcher("Item").matches())
            .as("which is what makes this the interesting case rather than the shouted "
                + "one: 'Item' is what a caller types by habit, and it must not quietly "
                + "become 'item'")
            .isFalse();

        assertThat(Selector.TOKEN_PATTERN.matcher("1item").matches())
            .as("a leading digit — the number is the other half of the address")
            .isFalse();
        assertThat(Selector.TOKEN_PATTERN.matcher("item-").matches()).isFalse();
        assertThat(Selector.TOKEN_PATTERN.matcher("d--gtm").matches()).isFalse();
        assertThat(Selector.TOKEN_PATTERN.matcher("").matches()).isFalse();
        assertThat(Selector.TOKEN_PATTERN.matcher("item 51").matches()).isFalse();
    }

    /**
     * The form admits more than the views, and the views are decided elsewhere.
     *
     * <p>Form and vocabulary are two stages of the ratified check order: a
     * malformed token is decidable without knowing any scope, and which tokens
     * this platform admits is a different statement in a different place. If the
     * pattern were narrowed to the four literals, a token outside them would be
     * a grammar error rather than the typed refusal {@code VIEW_UNKNOWN} — and
     * the red probe on the view check would have nothing left to observe.
     */
    @Test
    void the_form_is_wider_than_the_vocabulary_and_that_is_the_two_stages() {
        assertThat(Selector.TOKEN_PATTERN.matcher("sprint").matches())
            .as("well formed, and not a view. The form says nothing about whether this "
                + "service holds such a thing")
            .isTrue();
        assertThat(Selector.VIEWS)
            .as("and the vocabulary is what refuses it, by name")
            .doesNotContain("sprint");
    }

    /**
     * The pattern decides a long non-match in one pass.
     *
     * <p>Written the obvious way — {@code [A-Za-z0-9]*(-[A-Za-z0-9]+)*} —
     * Java's engine recurses once per repetition of the outer group, and an
     * input with thousands of them overflows the stack rather than returning
     * false. The possessive form commits to what it consumes and never
     * revisits it.
     *
     * <p>The timeout is what makes this a gate rather than a remark: it is
     * enormously more than the pattern needs and enormously less than the
     * failure takes.
     */
    @Test
    void the_selector_token_pattern_decides_a_long_input_without_recursing() {
        String pathological = "a" + "-b".repeat(50_000) + "!";

        assertTimeoutPreemptively(java.time.Duration.ofSeconds(2), () ->
            assertThat(Selector.TOKEN_PATTERN.matcher(pathological).matches())
                .as("a long input that cannot match must be refused, quickly and without "
                    + "exhausting the stack")
                .isFalse());
    }

    /**
     * The name pattern of a control field accepts a token and rejects a
     * sentence.
     *
     * <p>This is what the whitespace check on a vocabulary token became. The
     * question is the same — is this a token somebody can address a field by
     * — and the answer is stricter, because a name appears in a machine answer
     * and in a caller's argument map rather than only in a display.
     *
     * <p>The pattern is bounded at sixty-three characters, and the timeout is
     * what makes that a gate rather than a remark: it is enormously more than
     * the pattern needs and enormously less than the failure takes.
     */
    @Test
    void the_control_field_name_pattern_accepts_a_name_and_decides_a_long_input_in_one_pass() {
        assertThat(ControlField.NAME_FORM.matcher("cluster").matches()).isTrue();
        assertThat(ControlField.NAME_FORM.matcher("story_points").matches()).isTrue();
        assertThat(ControlField.NAME_FORM.matcher("t2").matches()).isTrue();
        assertThat(ControlField.NAME_FORM.matcher("trailing_").matches())
            .as("the grammar of the store, ck_control_field_name, as the dispatch store holds it")
            .isTrue();

        assertThat(ControlField.NAME_FORM.matcher("two words").matches())
            .as("a name is a token -- it travels as a key of fields.values")
            .isFalse();
        assertThat(ControlField.NAME_FORM.matcher("Cluster").matches()).isFalse();
        assertThat(ControlField.NAME_FORM.matcher("1st").matches()).isFalse();
        assertThat(ControlField.NAME_FORM.matcher("").matches()).isFalse();
        assertThat(ControlField.NAME_FORM.matcher("a" + "b".repeat(63)).matches())
            .as("a name of more than sixty-three characters")
            .isFalse();

        String pathological = "a" + "_b".repeat(50_000) + "!";
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(2), () ->
            assertThat(ControlField.NAME_FORM.matcher(pathological).matches())
                .as("a long input that cannot match must be refused, quickly and without "
                    + "exhausting the stack")
                .isFalse());
    }

    // ------------------------------------------------------------------
    // The composite key.
    //
    // There is one. The reference entry used to carry a second, over its item
    // and its ordinal, and it is gone rather than skipped: an entry is
    // addressed by an identity of its own now, because a positional key and a
    // withdrawal status exclude each other. What replaced that key is a
    // partial unique index over the LIVING rows, which is a statement about
    // the database and is asserted where the database can answer it —
    // SchemaConstraintIT.
    // ------------------------------------------------------------------

    /**
     * The relation key's identity, which the persistence provider relies on
     * to tell one edge from another.
     *
     * <p>Worth its own case because nothing else exercises it directly: a
     * broken {@code equals} would show up as an edge that will not update, or
     * one that updates the wrong row, and neither failure would point here.
     *
     * <p><strong>The type is part of it</strong>, and that is the difference
     * from the untyped edge this replaces: without it, asserting a second kind
     * of relation between the same two items would overwrite the first.
     */
    @Test
    void the_relation_key_identifies_an_edge_by_both_ends_and_its_type() {
        UUID scope = UUID.randomUUID();
        Long from = 1L;
        Long to = 2L;
        Long type = 7L;

        ItemRelation.Key key = new ItemRelation.Key(scope, from, to, type);

        assertThat(key)
            .isEqualTo(new ItemRelation.Key(scope, from, to, type))
            .hasSameHashCodeAs(new ItemRelation.Key(scope, from, to, type))
            .isNotEqualTo(new ItemRelation.Key(scope, to, from, type))
            .as("direction is part of the identity: A blocks B is not B blocks A")
            .isNotEqualTo(new ItemRelation.Key(scope, from, 3L, type))
            .as("and so is the type: two items may carry two edges of different types")
            .isNotEqualTo(new ItemRelation.Key(scope, from, to, 8L))
            .as("and so is the scope: an item number names an item only within its scope")
            .isNotEqualTo(new ItemRelation.Key(UUID.randomUUID(), from, to, type))
            .isNotEqualTo(null)
            .isNotEqualTo("not a key");
        assertThat(key).isEqualTo(key);
        assertThat(new ItemRelation.Key()).isNotEqualTo(key);
    }

    // ------------------------------------------------------------------
    // The acceptance criteria (REA-0011 S12, D14).
    // ------------------------------------------------------------------

    /** The item the criteria below are written to, as its complete address. */
    private static final String ITEM_ADDRESS = "worklist://probe/item/7";

    @Test
    void criteria_are_a_settable_field_of_an_item_and_of_nothing_else() {
        assertThat(Field.byCanonicalName(Addressed.ITEM, "criteria")).isPresent();
        assertThat(Field.settableNames(Addressed.ITEM)).contains("criteria");
        assertThat(Field.byCanonicalName(Addressed.ITERATION, "criteria")).isEmpty();
        assertThat(Field.byCanonicalName(Addressed.MILESTONE, "criteria")).isEmpty();
    }

    @Test
    void a_criterion_entry_names_its_identifier_by_its_address_or_is_new() {
        List<ItemFields.CriterionEntry> entries = ItemFields.criteria(List.of(
            Map.of("address", "worklist://probe/item/7/criterion/3", "text", "  kept  "),
            Map.of("text", "a new one")), ITEM_ADDRESS);

        assertThat(entries).containsExactly(
            new ItemFields.CriterionEntry(3L, "kept"),
            new ItemFields.CriterionEntry(null, "a new one"));
    }

    @Test
    void a_criterion_entry_outside_its_form_is_refused_and_names_the_field() {
        List<Object> outside = List.of(
            List.of(Map.of("text", " ")),
            List.of(Map.of("address", "worklist://probe/item/7/criterion/1")),
            List.of(Map.of("text", "with a status", "status", "met")),
            List.of(Map.of("text", "of another item",
                "address", "worklist://probe/item/8/criterion/1")),
            List.of(Map.of("text", "of another scope",
                "address", "worklist://elsewhere/item/7/criterion/1")),
            List.of(Map.of("text", "zero", "address", "worklist://probe/item/7/criterion/0")),
            List.of(Map.of("text", "padded", "address", "worklist://probe/item/7/criterion/01")),
            List.of(Map.of("text", "word", "address", "worklist://probe/item/7/criterion/one")),
            List.of(Map.of("text", "a", "address", "worklist://probe/item/7/criterion/2"),
                Map.of("text", "b", "address", "worklist://probe/item/7/criterion/2")),
            List.of("a bare string"),
            "no list at all");

        for (Object value : outside) {
            Throwable thrown = catchThrowable(() -> ItemFields.criteria(value, ITEM_ADDRESS));
            assertThat(thrown).as("%s is outside the entry form", value)
                .isInstanceOf(WorklistException.class);
            WorklistException refusal = (WorklistException) thrown;
            assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
            assertThat(refusal.offenders()).containsExactly("fields.criteria");
        }
    }

    /**
     * The next identifier counts withdrawn criteria (D14: never reissued).
     * RED PROBE: an allocation over the living criteria alone answers 2 here.
     */
    @Test
    void the_next_identifier_follows_the_highest_ever_issued_withdrawn_ones_counted() {
        assertThat(ItemFields.nextCriterionNumber(List.of()))
            .as("the first criterion of an item is 1").isEqualTo(1L);
        assertThat(ItemFields.nextCriterionNumber(List.of(
                criterion(1, ItemCriterion.ASSERTED),
                criterion(2, ItemCriterion.WITHDRAWN),
                criterion(3, ItemCriterion.WITHDRAWN))))
            .as("2 and 3 were withdrawn and stay spent, so the next is 4")
            .isEqualTo(4L);
    }

    @Test
    void a_criterion_address_lies_beneath_its_item() {
        assertThat(ItemFields.criterionAddress(ITEM_ADDRESS, 12))
            .isEqualTo("worklist://probe/item/7/criterion/12");
    }

    private static ItemCriterion criterion(long number, String status) {
        ItemCriterion criterion = new ItemCriterion();
        criterion.number = number;
        criterion.status = status;
        criterion.text = "criterion " + number;
        return criterion;
    }

    // ------------------------------------------------------------------
    // The fulfilment ledger: the entries of a booking, and what a read
    // answers. The three statuses are written here from the order, never
    // read from the class under test.
    // ------------------------------------------------------------------

    @Test
    void the_ledger_is_a_read_only_field_of_an_item_and_of_nothing_else() {
        assertThat(Field.byCanonicalName(Addressed.ITEM, "fulfilment")).isPresent();
        assertThat(Field.settableNames(Addressed.ITEM))
            .as("the ledger stands beside the item and is written by book alone")
            .doesNotContain("fulfilment");
        assertThat(Field.byCanonicalName(Addressed.ITERATION, "fulfilment")).isEmpty();
        assertThat(Field.byCanonicalName(Addressed.MILESTONE, "fulfilment")).isEmpty();
    }

    @Test
    void a_booking_names_its_criteria_by_address_or_by_number_with_one_of_three_statuses() {
        List<ItemFields.BookingEntry> entries = ItemFields.booking(List.of(
            Map.of("criterion", "worklist://probe/item/7/criterion/1", "status", "met",
                "evidence", " a report "),
            Map.of("criterion", 2, "status", "not_met", "evidence", "a log"),
            Map.of("criterion", 3L, "status", "not_applicable", "evidence", "a note")),
            ITEM_ADDRESS);

        assertThat(entries).containsExactly(
            new ItemFields.BookingEntry(1, "met", "a report"),
            new ItemFields.BookingEntry(2, "not_met", "a log"),
            new ItemFields.BookingEntry(3, "not_applicable", "a note"));
    }

    /**
     * Every entry outside the form refuses the whole booking, naming
     * {@code entries}: an empty list, a criterion named twice, a status
     * outside the three, an evidence reference that is empty or absent, a
     * member the entry does not have, and a criterion that is no identifier
     * of this item.
     */
    @Test
    void a_booking_outside_its_form_is_refused_and_names_the_entries() {
        List<Object> outside = List.of(
            List.of(),
            List.of(Map.of("criterion", 1, "status", "met", "evidence", "a"),
                Map.of("criterion", "worklist://probe/item/7/criterion/1", "status", "met",
                    "evidence", "b")),
            List.of(Map.of("criterion", 1, "status", "done", "evidence", "a")),
            List.of(Map.of("criterion", 1, "status", "MET", "evidence", "a")),
            List.of(Map.of("criterion", 1, "evidence", "a")),
            List.of(Map.of("criterion", 1, "status", "met", "evidence", "  ")),
            List.of(Map.of("criterion", 1, "status", "met")),
            List.of(Map.of("criterion", 1, "status", "met", "evidence", 7)),
            List.of(Map.of("criterion", 1, "status", "met", "evidence", "a", "actor", "me")),
            List.of(Map.of("criterion", 0, "status", "met", "evidence", "a")),
            List.of(Map.of("criterion", "1", "status", "met", "evidence", "a")),
            List.of(Map.of("criterion", "worklist://probe/item/8/criterion/1", "status", "met",
                "evidence", "a")),
            List.of(Map.of("criterion", "worklist://probe/item/7/criterion/01", "status", "met",
                "evidence", "a")),
            List.of(Map.of("status", "met", "evidence", "a")),
            List.of("a bare string"),
            "no list at all");

        for (Object value : outside) {
            Throwable thrown = catchThrowable(() -> ItemFields.booking(value, ITEM_ADDRESS));
            assertThat(thrown).as("%s is outside the form of a booking", value)
                .isInstanceOf(WorklistException.class);
            WorklistException refusal = (WorklistException) thrown;
            assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
            assertThat(refusal.offenders()).containsExactly("entries");
        }
        assertThat(((WorklistException) catchThrowable(() ->
                ItemFields.booking(null, ITEM_ADDRESS))).offenders())
            .as("and an absent list as well")
            .containsExactly("entries");
    }

    /** An instance address is checked as a reference target is: text, not blank. */
    @Test
    void an_instance_address_is_text_that_is_not_blank_and_is_never_resolved() {
        assertThat(ItemFields.reference("instance", " https://instances.example/run/12 "))
            .isEqualTo("https://instances.example/run/12");
        assertThat(ItemFields.reference("instance", "anything a caller positions"))
            .as("the form is checked and the address is never followed")
            .isEqualTo("anything a caller positions");

        for (Object malformed : java.util.Arrays.asList("", "   ", 12, null)) {
            WorklistException refusal = (WorklistException) catchThrowable(() ->
                ItemFields.reference("instance", malformed));
            assertThat(refusal.reason()).as("'%s'", malformed)
                .isEqualTo(WorklistException.Reason.INVALID_VALUE);
            assertThat(refusal.offenders()).containsExactly("instance");
        }
    }

    /**
     * Per criterion and instance the latest entry holds: the later booking,
     * and of two of the same instant the one the store numbered higher.
     */
    @Test
    void the_latest_entry_per_criterion_and_instance_holds() {
        Instant t1 = Instant.parse("2026-11-20T10:00:00Z");
        Instant t2 = Instant.parse("2026-11-20T11:00:00Z");
        ItemFulfilment first = entry(1, 1, "instance-a", "not_met", t1);
        ItemFulfilment other = entry(2, 2, "instance-a", "met", t1);
        ItemFulfilment elsewhere = entry(3, 1, "instance-b", "met", t1);
        ItemFulfilment second = entry(4, 1, "instance-a", "met", t2);
        ItemFulfilment sameInstantLower = entry(5, 2, "instance-a", "not_met", t2);
        ItemFulfilment sameInstantHigher = entry(6, 2, "instance-a", "not_applicable", t2);

        assertThat(ItemFields.latest(List.of(first, other, elsewhere, second, sameInstantLower,
                sameInstantHigher)))
            .as("ordered by criterion and instance, each the latest of its pair")
            .containsExactly(second, elsewhere, sameInstantHigher);
        assertThat(ItemFields.latest(List.of())).isEmpty();
    }

    /** The mark is derived from the two times and false without a close date. */
    @Test
    void an_entry_is_marked_after_close_exactly_when_booked_after_the_close_date() {
        Instant closed = Instant.parse("2026-11-20T12:00:00Z");
        ItemFulfilment before = entry(1, 1, "i", "met", closed.minusSeconds(1));
        ItemFulfilment at = entry(2, 1, "i", "met", closed);
        ItemFulfilment after = entry(3, 1, "i", "met", closed.plusNanos(1_000));

        assertThat(ItemFields.afterClose(before, closed)).isFalse();
        assertThat(ItemFields.afterClose(at, closed)).as("at the instant is not after").isFalse();
        assertThat(ItemFields.afterClose(after, closed)).isTrue();
        assertThat(ItemFields.afterClose(after, null))
            .as("an item without a close date marks no entry")
            .isFalse();
    }

    // ------------------------------------------------------------------
    // Cancelled references (REA-0011 D15): matched by content, never by place
    // ------------------------------------------------------------------

    /**
     * K4 in the small: of three references, the one in the middle is left
     * out. It alone is cancelled, and the other two are kept as the rows they
     * are -- neither takes the middle one's place or content.
     */
    @Test
    void a_reference_left_out_of_the_middle_is_cancelled_alone_and_overwrites_nothing() {
        List<Map<String, Object>> living = ItemFields.references(List.of(
            Map.of("label", "a", "target", "docs/a.md"),
            Map.of("label", "b", "target", "docs/b.md"),
            Map.of("label", "c", "target", "docs/c.md")));
        List<Map<String, Object>> wanted = ItemFields.references(List.of(
            Map.of("label", "a", "target", "docs/a.md"),
            Map.of("label", "c", "target", "docs/c.md")));

        ItemFields.ReferencePlan plan = ItemFields.referencePlan(living, wanted);

        assertThat(plan.cancelled()).as("the middle entry, and only it").containsExactly(1);
        assertThat(plan.kept())
            .as("position 0 is the first row, position 1 the third row -- matched by content")
            .containsExactly(0, 2);
        assertThat(plan.appendsOnly()).isFalse();
    }

    /** A changed label is the old entry cancelled and a new one, never an overwrite. */
    @Test
    void a_changed_entry_is_a_cancelled_one_and_a_new_one() {
        List<Map<String, Object>> living = ItemFields.references(List.of(
            Map.of("label", "a", "target", "docs/a.md")));
        List<Map<String, Object>> wanted = ItemFields.references(List.of(
            Map.of("label", "a, renamed", "target", "docs/a.md")));

        ItemFields.ReferencePlan plan = ItemFields.referencePlan(living, wanted);

        assertThat(plan.kept()).containsExactly(-1);
        assertThat(plan.cancelled()).containsExactly(0);
    }

    /**
     * What an item in progress takes: every living entry where it stands,
     * new ones behind them, and the unchanged echo. A reorder moves a living
     * entry and is no append.
     */
    @Test
    void appending_keeps_every_living_entry_where_it_stands() {
        List<Map<String, Object>> living = ItemFields.references(List.of(
            Map.of("label", "a", "target", "docs/a.md"),
            Map.of("target", "docs/b.md")));
        Map<String, Object> added = Map.of("target", "docs/c.md");

        assertThat(ItemFields.referencePlan(living, living).appendsOnly())
            .as("the unchanged echo").isTrue();
        assertThat(ItemFields.referencePlan(living, living).kept()).containsExactly(0, 1);

        List<Map<String, Object>> appended = ItemFields.references(List.of(
            living.get(0), living.get(1), added));
        ItemFields.ReferencePlan append = ItemFields.referencePlan(living, appended);
        assertThat(append.appendsOnly()).as("one entry behind the two").isTrue();
        assertThat(append.kept()).containsExactly(0, 1, -1);

        List<Map<String, Object>> reordered = ItemFields.references(List.of(
            living.get(1), living.get(0)));
        assertThat(ItemFields.referencePlan(living, reordered).appendsOnly())
            .as("a reorder moves an active entry").isFalse();

        List<Map<String, Object>> inFront = ItemFields.references(List.of(
            added, living.get(0), living.get(1)));
        assertThat(ItemFields.referencePlan(living, inFront).appendsOnly())
            .as("an entry put in front moves the active ones").isFalse();
    }

    /** Two entries of one content are two rows, matched one each, in order. */
    @Test
    void entries_of_one_content_are_matched_one_each() {
        Map<String, Object> same = Map.of("target", "docs/a.md");
        List<Map<String, Object>> living = ItemFields.references(List.of(same, same));
        List<Map<String, Object>> wanted = ItemFields.references(List.of(same));

        ItemFields.ReferencePlan plan = ItemFields.referencePlan(living, wanted);

        assertThat(plan.kept()).containsExactly(0);
        assertThat(plan.cancelled()).containsExactly(1);
    }

    /** The counts and the cancelled lists are carried by an item and never set. */
    @Test
    void the_cancelled_edges_are_read_only_fields_of_an_item() {
        for (String name : List.of("cancelled_references_count", "cancelled_relations_count",
                "cancelled_references", "cancelled_relations")) {
            Field field = Field.byCanonicalName(Addressed.ITEM, name).orElseThrow();
            assertThat(field.settableOn(Addressed.ITEM)).as(name).isFalse();
            assertThat(Field.byCanonicalName(Addressed.MILESTONE, name)).as(name).isEmpty();
        }
    }

    // ------------------------------------------------------------------
    // The due date: a calendar day of the form YYYY-MM-DD.
    // ------------------------------------------------------------------

    @Test
    void a_due_date_is_read_as_the_calendar_day_it_names() {
        assertThat(ItemFields.dueDate(Field.DUE_DATE, "2026-12-31"))
            .contains(LocalDate.of(2026, 12, 31));
        assertThat(ItemFields.dueDate(Field.DUE_DATE, "2028-02-29"))
            .as("a leap day of a leap year")
            .contains(LocalDate.of(2028, 2, 29));
        assertThat(ItemFields.dueDate(Field.DUE_DATE, "0001-01-01"))
            .as("the first day the store holds")
            .contains(LocalDate.of(1, 1, 1));
        assertThat(ItemFields.dueDate(Field.DUE_DATE, "2026-12-31").map(LocalDate::toString))
            .as("and answered in the form it was written in")
            .contains("2026-12-31");
    }

    /** The empty string removes a due date, as it removes a priority. */
    @Test
    void an_empty_due_date_is_the_absence_that_removes_it() {
        assertThat(ItemFields.dueDate(Field.DUE_DATE, "")).isEmpty();
        assertThat(ItemFields.dueDate(Field.DUE_DATE, "   ")).as("blank").isEmpty();
        assertThat(ItemFields.oneOf(Field.PRIORITY, ItemFields.PRIORITIES, ""))
            .as("the same absence a priority takes")
            .isEmpty();
        assertThat(ItemFields.oneOf(Field.PRIORITY, ItemFields.PRIORITIES, "   "))
            .as("blank, for a priority as well")
            .isEmpty();
    }

    @Test
    void a_due_date_of_another_form_is_refused_naming_the_field() {
        for (Object wrong : List.of("2026-02-30", "2027-02-29", "2026-13-01", "2026-00-10",
                "2026-1-05", "26-01-05", "20260105", "2026/01/05", " 2026-01-05",
                "2026-01-05 ", "2026-01-05T00:00:00Z", "0000-01-01", "+2026-01-05",
                "２０２６-01-05", "tomorrow", 20260105, true, List.of("2026-01-05"))) {
            WorklistException refusal = (WorklistException) catchThrowable(() ->
                ItemFields.dueDate(Field.DUE_DATE, wrong));
            assertThat(refusal).as("%s", wrong).isNotNull();
            assertThat(refusal.reason()).as("%s", wrong)
                .isEqualTo(WorklistException.Reason.INVALID_VALUE);
            assertThat(refusal.offenders()).as("%s", wrong).containsExactly("fields.due_date");
        }
    }

    private static ItemFulfilment entry(long pk, long criterion, String instance, String status,
                                        Instant bookedAt) {
        ItemFulfilment entry = new ItemFulfilment();
        entry.pk = pk;
        entry.criterionNumber = criterion;
        entry.instance = instance;
        entry.status = status;
        entry.evidence = "evidence " + pk;
        entry.actor = "subject";
        entry.bookedAt = bookedAt;
        return entry;
    }

}
