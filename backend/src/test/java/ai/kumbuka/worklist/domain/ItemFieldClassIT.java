/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.ThrowingSupplier;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The phase decides what may be written, and the addendum arrives
 * (REA-0011 S10, D13, Annex A1 and A2), against the running database under
 * the service's own role.
 *
 * <p>Each case names the acceptance criterion of the order it covers. The
 * expectations are written here from Annex A2 and A1: which field is content,
 * classification or planning, which calls each phase opens. Nothing is read
 * from {@link FieldClass} or {@link OpenCallService} to form an expectation.
 *
 * <p>Every case works in a scope of its own, with a status of each of the
 * phases open, in progress and closed, two item types each with a version in
 * force that declares the control field {@code effort}, a second workstream, a
 * milestone and the priority in use.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ItemFieldClassIT {

    private static final String AUTHOR = "subject-of-the-author";
    private static final String OPEN = "open";
    private static final String DOING = "doing";
    private static final String DONE = "done";
    private static final String OTHER_WORKSTREAM = "backend";
    private static final String BUG = "bug";
    private static final String EFFORT = "effort";
    private static final String ESTIMATE = "estimate";

    @Inject ItemService items;
    @Inject AddendumService addenda;
    @Inject OpenCallService openCalls;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;
    @Inject MilestoneService milestones;
    @Inject ItemTypeService itemTypes;

    private UUID scope;
    private long milestone;

    @BeforeEach
    void aScopeOfItsOwn() {
        scope = UUID.randomUUID();
        for (String view : Selector.VIEWS) {
            selectors.open(scope, view);
        }
        vocabulary.declareStatus(scope, OPEN, 1, true, false, false, false);
        vocabulary.declareStatus(scope, DOING, 2, true, true, false, false);
        vocabulary.declareStatus(scope, DONE, 3, false, false, true, true);
        // The two item types of the scope, each with a version in force that
        // declares one control field, the effort.
        Schemas.inForce(itemTypes, scope, ItemLifecycle.TYPE,
            Schemas.version(Schemas.optional(EFFORT, "text")));
        Schemas.inForce(itemTypes, scope, BUG, Schemas.version(Schemas.optional(EFFORT, "text")));
        vocabulary.declareUsage(scope, ScopeUsage.Property.PRIORITY);
        workstreams.requireDefault(scope);
        workstreams.declare(scope, OTHER_WORKSTREAM, "the backend stream");
        milestone = ((Number) milestones.create(scope, Map.of(
                Field.TITLE.canonicalName(), "the first goal",
                Field.VISION.canonicalName(), "the north star of the first goal"))
            .answer().get(Field.NUMBER.canonicalName())).longValue();
    }

    // ====================================================================
    // K1: content is written in a draft alone
    // ====================================================================

    @Test
    void k1_title_description_and_criteria_are_taken_in_a_draft() {
        UUID item = draft();

        Map<String, Object> answer = update(item, Map.of(
            "title", "a better title",
            "description", "what it is and why it matters",
            "criteria", List.of(Map.of("text", "it holds"))));

        assertThat(answer.get("title")).isEqualTo("a better title");
        assertThat(answer.get("description")).isEqualTo("what it is and why it matters");
        assertThat(criteriaTexts(answer)).containsExactly("it holds");
    }

    @Test
    void k1_a_change_of_content_on_an_open_item_is_refused_by_state_and_names_the_addendum() {
        UUID item = open();
        for (Map<String, Object> change : contentChanges()) {
            Map<String, Object> before = items.read(scope, item);
            assertThat(refusal(() -> update(item, change)).reason())
                .as("open: %s is content, frozen at submit", change.keySet())
                .isEqualTo(WorklistException.Reason.TRANSITION_REFUSED);
            assertThat(items.read(scope, item)).as("and nothing is written").isEqualTo(before);
        }
        assertThat(openVerbs(item))
            .as("the refusal by state names the open calls, and addendum is among them")
            .contains("addendum");
    }

    @Test
    void k1_a_change_of_content_on_an_item_in_progress_is_refused_by_state_and_names_the_addendum() {
        UUID item = inProgress();
        for (Map<String, Object> change : contentChanges()) {
            Map<String, Object> before = items.read(scope, item);
            assertThat(refusal(() -> update(item, change)).reason())
                .as("in_progress: %s is content, frozen at submit", change.keySet())
                .isEqualTo(WorklistException.Reason.TRANSITION_REFUSED);
            assertThat(items.read(scope, item)).as("and nothing is written").isEqualTo(before);
        }
        assertThat(openVerbs(item)).contains("addendum");
    }

    // ====================================================================
    // K2: classification is written in a draft and an open item
    // ====================================================================

    @Test
    void k2_type_and_workstream_are_taken_on_an_open_item() {
        UUID item = open();

        Map<String, Object> answer = update(item, Map.of(
            "workstream", OTHER_WORKSTREAM,
            "type", BUG));

        assertThat(answer.get("workstream")).isEqualTo(OTHER_WORKSTREAM);
        assertThat(answer.get("type")).isEqualTo(BUG);
    }

    @Test
    void k2_a_change_of_type_or_workstream_on_an_item_in_progress_is_refused() {
        UUID item = inProgress();
        Map<String, Object> before = items.read(scope, item);

        assertThat(refusal(() -> update(item, Map.of("workstream", OTHER_WORKSTREAM))).reason())
            .as("the workstream is classification, frozen at start")
            .isEqualTo(WorklistException.Reason.TRANSITION_REFUSED);
        assertThat(refusal(() -> update(item, Map.of("type", BUG))).reason())
            .as("and so is the item type")
            .isEqualTo(WorklistException.Reason.TRANSITION_REFUSED);
        assertThat(refusal(() -> update(item, Map.of("type", BUG,
                "values", Map.of(EFFORT, "small")))).reason())
            .as("a change of the type that names control fields beside it is refused too")
            .isEqualTo(WorklistException.Reason.TRANSITION_REFUSED);
        assertThat(items.read(scope, item)).as("nothing is written").isEqualTo(before);
    }

    @Test
    void k2_a_control_field_is_taken_on_an_item_in_progress_beside_its_type() {
        UUID item = inProgress();

        Map<String, Object> answer = update(item, Map.of("values", Map.of(EFFORT, "small")));

        assertThat(answer.get("type"))
            .as("the type stays as it was")
            .isEqualTo(ItemLifecycle.TYPE);
        assertThat(values(answer))
            .as("and the control field is planning, written by an act (REA-0026 D12)")
            .containsEntry(EFFORT, "small");
    }

    /**
     * A value compared in the form the store holds, never as text: an item in
     * progress whose number field holds 5 is refused the text "5" -- a value
     * of another type than its field's -- and takes the read answer back,
     * which carries 5, as no change.
     *
     * <p>RED PROBE: with the values compared as text again
     * ({@code ItemFields.unchangedAsText} over the answered values), "5"
     * passes as an echo and nothing refuses it, and the first assertion here
     * fails on a refusal expected and none thrown.
     */
    @Test
    void k2_a_value_respelled_in_another_json_type_on_an_item_in_progress_is_refused() {
        UUID numbered = UUID.randomUUID();
        for (String view : Selector.VIEWS) {
            selectors.open(numbered, view);
        }
        vocabulary.declareStatus(numbered, OPEN, 1, true, false, false, false);
        vocabulary.declareStatus(numbered, DOING, 2, true, true, false, false);
        workstreams.requireDefault(numbered);
        Schemas.inForce(itemTypes, numbered, ItemLifecycle.TYPE,
            Schemas.version(Schemas.optional(ESTIMATE, "number")));
        UUID item = ItemLifecycle.draft(items, numbered, Map.of(
            Field.TITLE.canonicalName(), "estimated by a number",
            Field.STATUS.canonicalName(), OPEN,
            Field.TYPE.canonicalName(), ItemLifecycle.TYPE,
            Field.VALUES.canonicalName(), Map.of(ESTIMATE, 5)));
        ItemLifecycle.submit(items, numbered, item);
        ItemLifecycle.start(items, numbered, item, DOING);
        Map<String, Object> before = items.read(numbered, item);

        assertThat(refusal(() -> updateIn(numbered, item,
                Map.of("values", Map.of(ESTIMATE, "5")))).reason())
            .as("the text \"5\" is no value of a number field (DEC-0060 C5)")
            .isEqualTo(WorklistException.Reason.CONTRACT_FIELD_MISTYPED);
        Map<String, Object> after = items.read(numbered, item);
        assertThat(after).as("nothing is written").isEqualTo(before);
        assertThat(values(after).get(ESTIMATE))
            .as("the value is still the number 5")
            .isInstanceOf(Number.class)
            .satisfies(value -> assertThat(((Number) value).intValue()).isEqualTo(5));

        Written<Map<String, Object>, Item> echoed = items.update(numbered, item, after,
                Acting.updating(ItemLifecycle.CALLER));
        assertThat(echoed.stored())
            .as("the read answer sent back, carrying the number 5, is no change (K8)")
            .isNull();
    }

    // ====================================================================
    // K3: planning is written in the phases open and in_progress
    // ====================================================================

    @Test
    void k3_planning_fields_are_taken_on_an_open_item() {
        assertPlanningTaken(open());
    }

    @Test
    void k3_planning_fields_are_taken_on_an_item_in_progress() {
        assertPlanningTaken(inProgress());
    }

    private void assertPlanningTaken(UUID item) {
        ItemLifecycle.typed(items, scope, item);

        Map<String, Object> answer = update(item, Map.of(
            "priority", "high",
            "milestone", milestone,
            "contributor", List.of("subject-of-a-contributor"),
            "values", Map.of(EFFORT, "large")));

        assertThat(answer.get("priority")).isEqualTo("high");
        assertThat(((Number) answer.get("milestone")).longValue()).isEqualTo(milestone);
        assertThat(answer.get("contributor")).isEqualTo(List.of("subject-of-a-contributor"));
        assertThat(values(answer)).containsEntry(EFFORT, "large");
    }

    // ====================================================================
    // K4: a closed item takes no write, the addendum included
    // ====================================================================

    @Test
    void k4_every_write_to_a_closed_item_is_refused_the_addendum_included() {
        UUID item = open();
        ItemLifecycle.close(items, scope, item, DONE);
        Map<String, Object> before = items.read(scope, item);

        for (Map<String, Object> change : List.<Map<String, Object>>of(
                Map.of("title", "a late title"),
                Map.of("workstream", OTHER_WORKSTREAM),
                Map.of("priority", "low"),
                Map.of("milestone", milestone))) {
            assertThat(refusal(() -> update(item, change)).reason())
                .as("closed: %s", change.keySet())
                .isEqualTo(WorklistException.Reason.TRANSITION_REFUSED);
        }
        assertThat(refusal(() -> addenda.addendum(scope, item, "too late", AUTHOR)).reason())
            .as("and an addendum")
            .isEqualTo(WorklistException.Reason.TRANSITION_REFUSED);
        assertThat(items.read(scope, item)).as("nothing is written").isEqualTo(before);
    }

    // ====================================================================
    // K5: the addendum
    // ====================================================================

    @Test
    void k5_an_addendum_on_an_open_item_reads_back_with_text_author_and_time() {
        UUID item = open();
        Map<String, Object> before = items.read(scope, item);

        Map<String, Object> answer = addenda.addendum(scope, item, "  the first correction  ",
            AUTHOR).answer();

        List<Map<String, Object>> written = addendaOf(items.read(scope, item));
        assertThat(written).hasSize(1);
        assertThat(written.get(0))
            .containsEntry("text", "the first correction")
            .containsEntry("author", AUTHOR)
            .doesNotContainKey("delegated_identity");
        assertThat(written.get(0).get("written_at")).isNotNull();
        assertThat(addendaOf(answer)).as("the answer is the item with its addenda")
            .isEqualTo(written);
        assertThat(answer.get("conflict_token"))
            .as("an addendum stands beside the item: its token stays")
            .isEqualTo(before.get("conflict_token"));
        assertThat(answer.get("changed_at"))
            .as("and so does its change time")
            .isEqualTo(before.get("changed_at"));
    }

    @Test
    void k5_a_second_addendum_leaves_the_first_as_it_was_and_follows_it() {
        UUID item = inProgress();
        addenda.addendum(scope, item, "the first", AUTHOR);
        Map<String, Object> first = addendaOf(items.read(scope, item)).get(0);

        addenda.addendum(scope, item, "the second", "subject-of-another-author");

        List<Map<String, Object>> written = addendaOf(items.read(scope, item));
        assertThat(written).as("in the order they were written").hasSize(2);
        assertThat(written.get(0)).as("the first is unchanged").isEqualTo(first);
        assertThat(written.get(1))
            .containsEntry("text", "the second")
            .containsEntry("author", "subject-of-another-author");
    }

    @Test
    void k5_an_addendum_in_a_draft_is_refused_by_state_and_writes_nothing() {
        UUID item = draft();
        Map<String, Object> before = items.read(scope, item);

        assertThat(refusal(() -> addenda.addendum(scope, item, "early", AUTHOR)).reason())
            .as("a draft is edited, not annotated (Annex A1)")
            .isEqualTo(WorklistException.Reason.TRANSITION_REFUSED);
        assertThat(items.read(scope, item)).isEqualTo(before);
        assertThat(addendaOf(before)).isEmpty();
    }

    @Test
    void k5_an_addendum_without_text_is_refused_naming_the_text() {
        UUID item = open();

        WorklistException refusal = refusal(() -> addenda.addendum(scope, item, "   ", AUTHOR));

        assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(refusal.offenders()).containsExactly("text");
        assertThat(addendaOf(items.read(scope, item))).isEmpty();
    }

    // ====================================================================
    // K7: each phase names exactly the calls of Annex A1, and each is taken
    // ====================================================================

    /**
     * Annex A1, {@code unrelate} narrowed away in progress (REA-0011 D15);
     * {@code plan} is absent because the scope holds no open iteration. From
     * the submit on the item holds the version of its type, which declares a
     * field, so {@code history} stands beside {@code read} (REA-0019 D7); the
     * draft holds no version and is named none.
     */
    @Test
    void k7_an_item_driven_through_every_phase_names_exactly_the_calls_of_annex_a1() {
        UUID item = draft();
        ItemLifecycle.typed(items, scope, item);
        assertThat(openVerbs(item)).as("draft").containsExactlyInAnyOrder(
            "read", "update", "relate", "unrelate", "tag_attach", "tag_detach",
            "submit", "discard");

        ItemLifecycle.submit(items, scope, item);
        assertThat(openVerbs(item)).as("open").containsExactlyInAnyOrder(
            "read", "history", "update", "relate", "unrelate", "tag_attach", "tag_detach",
            "addendum", "book", "start", "close");
        assertThat(addenda.addendum(scope, item, "named in open", AUTHOR).stored())
            .as("addendum named in open is taken").isNotNull();

        ItemLifecycle.start(items, scope, item, DOING);
        assertThat(openVerbs(item)).as("in_progress").containsExactlyInAnyOrder(
            "read", "history", "update", "relate", "tag_attach", "tag_detach",
            "addendum", "book", "return", "close");
        assertThat(addenda.addendum(scope, item, "named in progress", AUTHOR).stored())
            .as("addendum named in progress is taken").isNotNull();

        ItemLifecycle.close(items, scope, item, "finished", DONE);
        assertThat(openVerbs(item)).as("closed").containsExactly("read", "history");
        assertThat(addendaOf(items.read(scope, item)))
            .extracting(entry -> entry.get("text"))
            .containsExactly("named in open", "named in progress");
    }

    // ====================================================================
    // K8: the read answer goes back as it came
    // ====================================================================

    @Test
    void k8_the_read_answer_sent_back_unchanged_to_an_open_item_is_taken_and_writes_nothing() {
        UUID item = open();
        addenda.addendum(scope, item, "so the echo carries an addendum", AUTHOR);
        Map<String, Object> read = items.read(scope, item);

        Written<Map<String, Object>, Item> echoed = items.update(scope, item, read,
                Acting.updating(ItemLifecycle.CALLER));

        assertThat(echoed.stored()).as("no field differs, so nothing is stored").isNull();
        assertThat(echoed.answer().get("conflict_token")).isEqualTo(read.get("conflict_token"));
        assertThat(items.read(scope, item)).isEqualTo(read);
    }

    @Test
    void k8_the_read_answer_sent_back_unchanged_to_an_item_in_progress_is_taken() {
        UUID item = inProgress();
        Map<String, Object> read = items.read(scope, item);

        assertThat(items.update(scope, item, read,
                Acting.updating(ItemLifecycle.CALLER)).stored()).isNull();
    }

    // ====================================================================
    // Fixtures
    // ====================================================================

    /** One change of each content field, each with a value the item does not hold. */
    private static List<Map<String, Object>> contentChanges() {
        return List.of(
            Map.of("title", "a title changed after submit"),
            Map.of("description", "a description changed after submit"),
            Map.of("criteria", List.of(Map.of("text", "a criterion added after submit"))));
    }

    private Map<String, Object> fields() {
        return Map.of(
            Field.TITLE.canonicalName(), "an item through its phases",
            Field.STATUS.canonicalName(), OPEN,
            Field.DESCRIPTION.canonicalName(), "as written at the start",
            Field.CRITERIA.canonicalName(), List.of(Map.of("text", "as agreed at the start")));
    }

    private UUID draft() {
        return ItemLifecycle.draft(items, scope, fields());
    }

    private UUID open() {
        return ItemLifecycle.open(items, scope, fields());
    }

    /** An item in progress, typed {@code task} while it was open. */
    private UUID inProgress() {
        return ItemLifecycle.inProgress(items, scope, fields(), DOING);
    }

    /** An update with the item's current token. */
    private Map<String, Object> update(UUID item, Map<String, ?> change) {
        return updateIn(scope, item, change);
    }

    /** An update of an item of the scope named, with the item's current token. */
    private Map<String, Object> updateIn(UUID inScope, UUID item, Map<String, ?> change) {
        Map<String, Object> fields = new LinkedHashMap<>(change);
        fields.put(Field.CONFLICT_TOKEN.canonicalName(),
            ItemLifecycle.tokenOf(items, inScope, item));
        return items.update(inScope, item, fields, Acting.updating(ItemLifecycle.CALLER)).answer();
    }

    private List<String> openVerbs(UUID item) {
        long number = ((Number) items.read(scope, item).get(Field.NUMBER.canonicalName()))
            .longValue();
        return openCalls.forItem(scope, number).calls().stream()
            .map(call -> call.verb().name().toLowerCase(Locale.ROOT))
            .toList();
    }

    private static WorklistException refusal(ThrowingSupplier<?> call) {
        Throwable thrown = catchThrowable(call::get);
        assertThat(thrown).isInstanceOf(WorklistException.class);
        return (WorklistException) thrown;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> values(Map<String, Object> answer) {
        return (Map<String, Object>) answer.get("values");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> addendaOf(Map<String, Object> answer) {
        return (List<Map<String, Object>>) answer.get("addenda");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> criteriaTexts(Map<String, Object> answer) {
        return ((List<Map<String, Object>>) answer.get("criteria")).stream()
            .map(entry -> entry.get("text")).toList();
    }
}
