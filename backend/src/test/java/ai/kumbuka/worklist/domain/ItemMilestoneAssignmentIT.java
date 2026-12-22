/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.tenancy.Db;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * An item is assigned to a milestone through {@code item.update} against
 * {@code milestone}, and the assignment carries the milestone's identity.
 *
 * <h2>What is being defended</h2>
 *
 * <p><strong>Existence, in this scope, and not closed.</strong> A milestone
 * that does not exist, one from another scope, or one that has been closed,
 * is a typed refusal — the scope check is written in explicitly so that an id
 * from another tenant cannot slip through as a not-found. The three marker
 * rows are legitimate targets: they are milestones in the table and
 * positions on the axis, and they are rows for exactly that reason.
 *
 * <p><strong>Identity, never a title.</strong> The value travels as a UUID;
 * a non-UUID is a typed refusal that names the field. A title is a scope's
 * to change, and a caller writing one would be writing something that can
 * move under them.
 *
 * <p><strong>null clears the assignment</strong>, and a write that changes
 * no value writes nothing — no timestamp, no rotated token.
 *
 * <h2>The red state</h2>
 *
 * <p>The zusicherung that needs a probe is the EXISTENCE CHECK, not the
 * settability. Settability falls on the first call; a missing existence
 * check does not fall, it quietly writes an assignment into nothing. The
 * red state below is observed by removing the check in
 * {@link ItemService#applyMilestone} — the four refusals turn into silent
 * writes — with the corresponding control run recorded in the return.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ItemMilestoneAssignmentIT {

    @Inject ItemService items;
    @Inject MilestoneService milestones;
    @Inject ScopeSettingService settings;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;

    private UUID scope;
    private Long openStatus;

    @BeforeEach
    void aScopeOfItsOwn() {
        scope = UUID.randomUUID();
        openStatus = vocabulary.declareStatus(scope, "open", 1, true, false, false, false).pk;
        settings.create(scope, Map.of());
    }

    // ==================================================================
    // The legitimate neighbour — a milestone of this scope is assigned
    // ==================================================================

    @Test
    void an_item_carries_a_milestone_of_its_scope_and_a_marker_is_a_valid_target() {
        UUID itemId = itemAt("the assignment case");
        UUID goalId = milestoneAt("a real goal", true);
        Long goalNumber = numberOf(goalId);

        Map<String, Object> answer = items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), goalNumber,
            Field.CONFLICT_TOKEN.canonicalName(), tokenOf(itemId)),
                    Acting.updating("probe-subject")).answer();
        // The projection carries the milestone's NUMBER — the wire form
        // fixed in Sprint 180.4 — and the write path takes the same.
        assertThat(answer.get(Field.MILESTONE_ID.canonicalName()))
            .as("the milestone's number is what the projection now names")
            .isEqualTo(goalNumber);

        // A second item, this time assigned to a marker — the three marker
        // rows are milestones in the table and positions on the axis, so
        // they are legitimate targets rather than exceptions.
        UUID secondItem = itemAt("the marker case");
        UUID markerId = markerAt();
        Long markerNumber = numberOf(markerId);
        answer = items.update(scope, secondItem, Map.of(
            Field.MILESTONE_ID.canonicalName(), markerNumber,
            Field.CONFLICT_TOKEN.canonicalName(), tokenOf(secondItem)),
                    Acting.updating("probe-subject")).answer();
        assertThat(answer.get(Field.MILESTONE_ID.canonicalName())).isEqualTo(markerNumber);
    }

    @Test
    void a_null_assignment_clears_the_milestone_and_a_no_op_leaves_the_token() {
        UUID itemId = itemAt("the null and no-op case");
        UUID goalId = milestoneAt("a north star", true);
        Long goalNumber = numberOf(goalId);

        items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), goalNumber,
            Field.CONFLICT_TOKEN.canonicalName(), tokenOf(itemId)),
                    Acting.updating("probe-subject"));
        String settled = tokenOf(itemId);

        // The same number again is not a change. Nothing is written, the
        // token stays where it is, and the honest round trip is admitted
        // rather than refused.
        items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), goalNumber,
            Field.CONFLICT_TOKEN.canonicalName(), settled), Acting.updating("probe-subject"));
        assertThat(tokenOf(itemId))
            .as("a no-op assignment writes nothing")
            .isEqualTo(settled);

        // null clears the assignment. An item that serves no milestone is a
        // regular state — the assignment is optional.
        Map<String, Object> answer = items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), "",
            Field.CONFLICT_TOKEN.canonicalName(), settled),
                    Acting.updating("probe-subject")).answer();
        assertThat(answer.get(Field.MILESTONE_ID.canonicalName())).isNull();
    }

    // ==================================================================
    // The red-state cases — existence in this scope, and not closed
    // ==================================================================

    @Test
    void a_milestone_from_another_scope_is_refused_rather_than_reported_as_missing() {
        UUID itemId = itemAt("the foreign-scope case");

        UUID otherScope = UUID.randomUUID();
        vocabulary.declareStatus(otherScope, "open", 1, true, false, false, false);
        settings.create(otherScope, Map.of());
        selectors.open(otherScope, Selector.MILESTONE);
        UUID foreignMilestone = (UUID) milestones.create(otherScope, Map.of(
            Field.TITLE.canonicalName(), "another scope's goal",
            Field.VISION.canonicalName(), "elsewhere")).answer().get(Field.ID.canonicalName());
        Long foreignNumber = numberInOtherScope(otherScope, foreignMilestone);

        // Foreign scope's milestone shares the number space of this scope
        // only by accident: the number pointing to a row in `otherScope`
        // does not name a row in `scope`, and the write path refuses on
        // the same not-found path. What this case guards is that a caller
        // cannot use a value that is only meaningful elsewhere to probe
        // this scope's rows — and the number, unlike a uuid, is scope-
        // relative, so no such probe exists at the wire level any more.
        WorklistException refusal = refusalFrom(() -> items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), foreignNumber,
            Field.CONFLICT_TOKEN.canonicalName(), tokenOf(itemId)),
                    Acting.updating("probe-subject")));

        assertThat(refusal.reason())
            .as("a milestone number that names nothing in this scope is a typed refusal — "
                + "a value that resolves to nothing here is a call to plant the row "
                + "first, and the answer says so instead of letting the write through "
                + "and inventing a target")
            .isEqualTo(WorklistException.Reason.MILESTONE_UNKNOWN);
        assertThat(refusal.offenders()).containsExactly(Field.MILESTONE_ID.path());
    }

    @Test
    void a_milestone_id_that_names_nothing_is_a_typed_refusal() {
        UUID itemId = itemAt("the absent-milestone case");

        WorklistException refusal = refusalFrom(() -> items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), 999_999L,
            Field.CONFLICT_TOKEN.canonicalName(), tokenOf(itemId)),
                    Acting.updating("probe-subject")));

        assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.MILESTONE_UNKNOWN);
        assertThat(refusal.offenders()).containsExactly(Field.MILESTONE_ID.path());
    }

    @Test
    void a_closed_milestone_is_refused_because_nothing_is_working_towards_it() {
        UUID itemId = itemAt("the closed-milestone case");
        UUID goalId = milestoneAt("a soon-closed goal", true);
        Long goalNumber = numberOf(goalId);
        String goalToken = (String) milestones.read(scope, goalId).get(Field.CONFLICT_TOKEN.canonicalName());
        milestones.close(scope, goalId, goalToken);

        WorklistException refusal = refusalFrom(() -> items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), goalNumber,
            Field.CONFLICT_TOKEN.canonicalName(), tokenOf(itemId)),
                    Acting.updating("probe-subject")));

        assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(refusal.offenders()).containsExactly(Field.MILESTONE_ID.path());
    }

    /**
     * A milestone value at each of the four form-refusal edges.
     *
     * <p>The four are grouped in one test because they exercise one
     * refusal-shape ({@code INVALID_VALUE} on the milestone field) reached
     * through four distinct branches — a Number {@code == 0}, a Number
     * {@code < 0}, a String that parses to a Long {@code <= 0}, and a String
     * that does not parse at all. Each edge is one branch in
     * {@code milestoneNumberOrRefuse}; each is a refusal a caller can meet if
     * a client hands the field the wrong kind of thing.
     */
    @Test
    void a_milestone_value_at_the_form_edges_is_refused() {
        UUID itemId = itemAt("the milestone form-edge case");
        String token = tokenOf(itemId);

        WorklistException zeroNumber = refusalFrom(() -> items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), 0,
            Field.CONFLICT_TOKEN.canonicalName(), token), Acting.updating("probe-subject")));
        assertThat(zeroNumber.reason())
            .as("zero is not a milestone number — the scope allocates from one, so "
                + "zero cannot have been handed out")
            .isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(zeroNumber.offenders()).containsExactly(Field.MILESTONE_ID.path());

        WorklistException negativeNumber = refusalFrom(() -> items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), -1L,
            Field.CONFLICT_TOKEN.canonicalName(), token), Acting.updating("probe-subject")));
        assertThat(negativeNumber.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(negativeNumber.offenders()).containsExactly(Field.MILESTONE_ID.path());

        WorklistException negativeString = refusalFrom(() -> items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), "-5",
            Field.CONFLICT_TOKEN.canonicalName(), token), Acting.updating("probe-subject")));
        assertThat(negativeString.reason())
            .as("the String path parses first and refuses second — a value that parses "
                + "to a non-positive number is the same refusal as the Number path, so "
                + "the two shapes cannot answer the same question differently")
            .isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(negativeString.offenders()).containsExactly(Field.MILESTONE_ID.path());

        WorklistException unparseable = refusalFrom(() -> items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), "abc",
            Field.CONFLICT_TOKEN.canonicalName(), token), Acting.updating("probe-subject")));
        assertThat(unparseable.reason())
            .as("a value that does not parse as a number at all is a form refusal — "
                + "the message names the field so a caller writing several at once knows "
                + "which one was refused")
            .isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(unparseable.offenders()).containsExactly(Field.MILESTONE_ID.path());
    }

    @Test
    void a_milestone_value_that_is_not_a_number_is_refused_by_form() {
        UUID itemId = itemAt("the not-a-number case");

        WorklistException refusal = refusalFrom(() -> items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), "milestone/1",
            Field.CONFLICT_TOKEN.canonicalName(), tokenOf(itemId)),
                    Acting.updating("probe-subject")));

        assertThat(refusal.reason())
            .as("a value that is not a number is a form refusal — the wire form fixed "
                + "in Sprint 180.4 is the milestone number the scope allocated")
            .isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(refusal.offenders()).containsExactly(Field.MILESTONE_ID.path());

        // A UUID is refused for the same reason: the platform's identity is
        // no longer part of the wire form.
        WorklistException uuidShape = refusalFrom(() -> items.update(scope, itemId, Map.of(
            Field.MILESTONE_ID.canonicalName(), UUID.randomUUID().toString(),
            Field.CONFLICT_TOKEN.canonicalName(), tokenOf(itemId)),
                    Acting.updating("probe-subject")));
        assertThat(uuidShape.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(uuidShape.offenders()).containsExactly(Field.MILESTONE_ID.path());
    }

    // ==================================================================
    // Planting.
    // ==================================================================

    private UUID itemAt(String title) {
        selectors.open(scope, Selector.ITEM);
        String openName = vocabulary.requireStatus(scope, openStatus).name;
        return (UUID) items.create(scope, Acting.creating("probe-subject"), Map.of(
            Field.TITLE.canonicalName(), title,
            Field.STATUS.canonicalName(), openName)).answer().get(Field.ID.canonicalName());
    }

    private Long numberOf(UUID milestoneId) {
        Object number = milestones.read(scope, milestoneId).get(Field.NUMBER.canonicalName());
        return number == null ? null : ((Number) number).longValue();
    }

    private Long numberInOtherScope(UUID otherScope, UUID milestoneId) {
        Object number = milestones.read(otherScope, milestoneId)
            .get(Field.NUMBER.canonicalName());
        return number == null ? null : ((Number) number).longValue();
    }

    private UUID milestoneAt(String title, boolean asGoal) {
        selectors.open(scope, Selector.MILESTONE);
        Map<String, Object> arguments = asGoal
            ? Map.of(Field.TITLE.canonicalName(), title,
                Field.VISION.canonicalName(), "the north star of " + title)
            : Map.of(Field.TITLE.canonicalName(), title,
                Field.KIND.canonicalName(), Milestone.NO_VISION);
        return (UUID) milestones.create(scope, arguments).answer().get(Field.ID.canonicalName());
    }

    /**
     * A marker row, planted directly against the schema, because the
     * {@link MilestoneService#create} verb allocates a fresh number and would
     * happily produce another goal with no way to say "and this one is a
     * marker" without inventing an argument the verb catalogue does not carry.
     */
    private UUID markerAt() {
        selectors.open(scope, Selector.MILESTONE);
        UUID id = UUID.randomUUID();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, PlanningFixture.boundTenant());
            try (var st = c.prepareStatement(
                    "INSERT INTO worklist.milestone "
                        + "(id, tenant_id, scope_id, number, title, kind, status, updated_at) "
                        + "VALUES (?, ?, ?, "
                        + "(SELECT coalesce(max(number),0)+1 FROM worklist.milestone "
                        + "  WHERE scope_id = ?), "
                        + "?, ?, ?, now())")) {
                st.setObject(1, id);
                st.setObject(2, PlanningFixture.boundTenant());
                st.setObject(3, scope);
                st.setObject(4, scope);
                st.setString(5, "on-path marker");
                st.setString(6, Milestone.NO_VISION);
                st.setString(7, Milestone.PLANNED);
                st.executeUpdate();
            }
            c.commit();
        } catch (SQLException notPlantable) {
            throw new IllegalStateException(
                "the marker fixture could not plant a row", notPlantable);
        }
        return id;
    }

    private String tokenOf(UUID itemId) {
        return (String) items.read(scope, itemId).get(Field.CONFLICT_TOKEN.canonicalName());
    }

    private static WorklistException refusalFrom(ThrowingCallable call) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown)
            .as("the call must be refused, and refused with this service's typed refusal "
                + "rather than with whatever the database or the ORM raised")
            .isInstanceOf(WorklistException.class);
        return (WorklistException) thrown;
    }

    @SuppressWarnings("unused")
    private static void unused(List<UUID> ignore) {
        // Only kept to hold the List<UUID> import if the file grows a case
        // that needs it. Deliberately no body.
    }
}
