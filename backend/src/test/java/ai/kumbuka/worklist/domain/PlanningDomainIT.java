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
 * The guarantees of the planning layer, each with the state it would be in if
 * the guarantee were absent, observed in the same run.
 *
 * <h2>Every probe carries its red half AND its legitimate half</h2>
 *
 * A gate that refused everything would satisfy each green assertion below
 * while expressing nothing — which is why the dispatch for this work asks for
 * both halves by name. So each case here does two things: it establishes what
 * an absent mechanism would have left behind and asserts that it did NOT
 * happen, and it performs the neighbouring act that MUST go through.
 *
 * <p>The traces are what is asserted, because a trace is what an absent
 * mechanism actually looks like. A conflict check that was skipped leaves the
 * losing writer's row behind; a cardinality check that was skipped leaves a
 * membership behind; a derivation shortened to "has a membership" answers a
 * closed iteration's item as planned.
 *
 * <h2>A scope per method</h2>
 *
 * The suite shares one database and most of what is asserted below is a count
 * within a scope — open iterations, memberships of an iteration, planned
 * items. A fixed scope would make each case depend on which ran before it,
 * and the failure would read as a broken limit rather than as a shared
 * fixture.
 *
 * <h2>One fixture writes the milestone column over JDBC on purpose</h2>
 *
 * {@link #onPath} writes the item's milestone column directly rather than
 * through {@code item.update}. The item verb assigns the axis and runs the
 * existence check, but the planning cases here read it as a precondition —
 * driving assignment through the item verb here would re-run the same guard
 * the item probes already cover.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class PlanningDomainIT {

    @Inject ItemService items;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject MilestoneService milestones;
    @Inject IterationService iterations;
    @Inject MembershipService memberships;
    @Inject ScopeSettingService settings;

    private UUID scope;
    private Long actionableStatus;
    private Long restingStatus;
    private Long closedStatus;

    @BeforeEach
    void aScopeOfItsOwn() {
        scope = UUID.randomUUID();
        actionableStatus = vocabulary.declareStatus(scope, "open", 1,
            true, false, false, false).pk;
        restingStatus = vocabulary.declareStatus(scope, "on hold", 2,
            false, false, false, false).pk;
        closedStatus = vocabulary.declareStatus(scope, "done", 3,
            false, false, true, true).pk;
        settings.create(scope, Map.of());
    }

    // ==================================================================
    // Probe 1 — the conflict token of the AGGREGATE.
    // ==================================================================

    /**
     * A write on a membership presents the ITERATION's token and rotates it.
     *
     * <p>The membership owns no token: it is addressed at its own address and
     * belongs to the iteration's aggregate. So the second write below is
     * refused not because the membership moved but because the iteration did
     * — which is the whole point of locking per aggregate, and is what makes
     * a reorder of twelve rows present one token instead of twelve.
     */
    @Test
    void a_write_on_a_membership_presents_the_iterations_token_and_rotates_it() {
        UUID iteration = iterationId(created("first", 1));
        UUID one = onPath(item("planned one"));
        UUID two = onPath(item("planned two"));

        String beforeAnyPlan = token(iteration);
        Map<String, Object> planned = memberships.plan(scope, iteration, one, beforeAnyPlan).answer();

        assertThat(planned.get("conflict_token"))
            .as("the answer carries the ITERATION's token, because that is the aggregate "
                + "a caller has to present next time")
            .isEqualTo(token(iteration))
            .isNotEqualTo(beforeAnyPlan);

        WorklistException refusal = refusalFrom(() ->
            memberships.plan(scope, iteration, two, beforeAnyPlan));

        assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.CONFLICT_TOKEN_STALE);
        assertThat(refusal.offenders())
            .as("the refusal carries the CURRENT token, so a caller can re-read, "
                + "re-apply and retry without a round trip whose only purpose is to find "
                + "out what it should have sent")
            .containsExactly("conflict_token");
        assertThat(refusal.currentToken()).as("and the current token travels as state")
            .contains(token(iteration));

        // What the absent rotation would have left behind: the second item in
        // the iteration, planned under a token that was already spent.
        assertThat(memberships.query(scope))
            .as("RED STATE, by its trace: with the rotation removed from the membership "
                + "write path, the second plan would have gone through on the stale token "
                + "and this would hold two items")
            .containsExactly(one);

        // And the legitimate neighbour: the same write, on the current token,
        // must go through.
        memberships.plan(scope, iteration, two, token(iteration));
        assertThat(memberships.query(scope))
            .as("a plan carrying the token it just read is the normal case and must be "
                + "admitted — a check that refused it would satisfy the assertion above "
                + "by refusing everything")
            .containsExactlyInAnyOrder(one, two);
    }

    /**
     * A write that changes nothing writes nothing: no timestamp, no rotated
     * token, no statement.
     *
     * <p>The same rule the item domain measured, and it holds on the
     * aggregate's token here. Without it a caller who re-sent a read answer
     * would invalidate every other reader's view of the iteration for a call
     * that moved no row.
     */
    @Test
    void a_membership_write_that_changes_nothing_leaves_the_token_where_it_is() {
        UUID iteration = iterationId(created("second", 1));
        UUID item = onPath(item("unchanged"));
        memberships.plan(scope, iteration, item, token(iteration));

        String settled = token(iteration);
        Map<String, Object> answer = memberships.update(scope, iteration, item, Map.of(
            "membership_status", "todo",
            "conflict_token", settled)).answer();

        assertThat(answer.get("membership_status")).isEqualTo("todo");
        assertThat(token(iteration))
            .as("RED STATE, by its trace: without the comparison, this write would have "
                + "rotated the aggregate's token and every other reader of the iteration "
                + "would be refused on their next write — for a call that changed nothing")
            .isEqualTo(settled);

        // The legitimate neighbour: a write that DOES change something must
        // rotate it, or the check above would be satisfied by never rotating.
        memberships.update(scope, iteration, item, Map.of(
            "membership_status", "active",
            "conflict_token", settled));
        assertThat(token(iteration))
            .as("an effective change rotates the token, or the next writer cannot tell "
                + "that the aggregate moved")
            .isNotEqualTo(settled);
    }

    // ==================================================================
    // Probe 2 — `planned` is derived, and from BOTH halves.
    // ==================================================================

    /**
     * An item is planned when it has a live membership of an OPEN iteration —
     * and both halves are load-bearing.
     *
     * <p>The membership survives the close of its iteration, which is what
     * makes a closed iteration a record of what was worked rather than a gap.
     * A derivation shortened to "has a membership" would therefore answer this
     * item as planned forever, which is the orphan class the predecessor
     * carried under a different name.
     */
    @Test
    void an_item_in_a_closed_iteration_is_not_planned_and_still_has_its_membership()
            throws SQLException {
        UUID iteration = iterationId(created("third", 1));
        UUID item = onPath(item("worked and finished"));
        memberships.plan(scope, iteration, item, token(iteration));

        assertThat(memberships.query(scope))
            .as("an item in an open iteration on a live membership is planned — the "
                + "legitimate half, without which the derivation could answer nothing "
                + "and pass every case below")
            .containsExactly(item);

        memberships.update(scope, iteration, item, Map.of(
            "membership_status", "done",
            "conflict_token", token(iteration)));
        iterations.close(scope, iteration, "test outcome", token(iteration));

        assertThat(memberships.query(scope))
            .as("closed iteration, terminal membership: not planned")
            .isEmpty();

        assertThat(membershipRowsOf(iteration))
            .as("RED STATE, by its trace: the membership row is STILL THERE. A derivation "
                + "shortened to 'has a membership' would read this row and answer the "
                + "item as planned — which is exactly the state this assertion proves is "
                + "not being read")
            .isEqualTo(1);
    }

    /**
     * A live membership of an OPEN iteration is what counts, and a terminal
     * one in the same open iteration is not.
     *
     * <p>The other half of the derivation, isolated: here the iteration never
     * closes, so anything the case proves is about the membership's own
     * status alone.
     */
    @Test
    void a_terminal_membership_of_an_open_iteration_is_not_planned() {
        UUID iteration = iterationId(created("fourth", 1));
        UUID dropped = onPath(item("dropped"));
        UUID standing = onPath(item("standing"));
        memberships.plan(scope, iteration, dropped, token(iteration));
        memberships.plan(scope, iteration, standing, token(iteration));

        memberships.update(scope, iteration, dropped, Map.of(
            "membership_status", "dropped",
            "conflict_token", token(iteration)));

        assertThat(memberships.query(scope))
            .as("RED STATE, by its trace: both items are members of this open iteration, "
                + "and a derivation that read membership alone would answer both. Only "
                + "the live one is planned")
            .containsExactly(standing);
    }

    // ==================================================================
    // Probe 3 — the platform constants of planning (REA-0011 D9).
    // ==================================================================

    /**
     * The hundred-and-first OPEN iteration of a scope is refused with the
     * cardinality code; a closed iteration does not count (D9, D8).
     *
     * <p>The numbers are written here from D9 and from nowhere in the code.
     * The scope's settings carry no number: the scope was opened with none.
     * No write below the constant carries a warning (TAR-0002 B11: the
     * constants surface only as a refusal).
     */
    @Test
    void the_hundred_and_first_open_iteration_is_refused_and_a_closed_one_does_not_count() {
        UUID closed = iterationId(created("closed before the count", 0));
        iterations.close(scope, closed, "closed outcome", token(closed));

        for (int i = 1; i <= 100; i++) {
            Map<String, Object> admitted = created("open " + i, i);
            assertThat(warningsOf(admitted))
                .as("open iteration %s: admitted, and without a warning", i)
                .isEmpty();
        }

        WorklistException refusal = refusalFrom(() -> created("one too many", 101));
        assertThat(refusal.reason())
            .as("the hundred-and-first open iteration, with one closed one beside the hundred")
            .isEqualTo(WorklistException.Reason.CARDINALITY_EXCEEDED);
        assertThat(refusal.offenders())
            .as("the constant travels in no refusal member (DEC-0043 R18)")
            .isEmpty();

        assertThat(Pages.all(scope, Selector.ITERATION, iterations::query))
            .as("RED STATE, by its trace: with the check removed the refused iteration "
                + "would be here beside the hundred open ones and the closed one")
            .hasSize(101);
    }

    /**
     * The thousand-and-first membership of an iteration is refused with the
     * same code; a dropped membership does not count (D9, D8).
     *
     * <p>A thousand items are planned, the next is refused, one membership is
     * dropped through {@code unplan}, and then the refused item goes through:
     * the dropped row still stands in the store, and it is not counted.
     */
    @Test
    void the_thousand_and_first_membership_is_refused_and_a_dropped_one_does_not_count()
            throws SQLException {
        UUID iteration = iterationId(created("a thousand", 1));
        List<UUID> planned = new java.util.ArrayList<>();
        String current = token(iteration);
        for (int i = 1; i <= 1000; i++) {
            UUID item = item("member " + i);
            Map<String, Object> answer = memberships.plan(scope, iteration, item, current)
                .answer();
            assertThat(warningsOf(answer))
                .as("membership %s: admitted, and without a warning", i)
                .isEmpty();
            current = (String) answer.get("conflict_token");
            planned.add(item);
        }

        UUID beyond = item("one too many");
        String atTheBound = current;
        WorklistException refusal = refusalFrom(() ->
            memberships.plan(scope, iteration, beyond, atTheBound));
        assertThat(refusal.reason())
            .isEqualTo(WorklistException.Reason.CARDINALITY_EXCEEDED);
        assertThat(membershipRowsOf(iteration))
            .as("RED STATE, by its trace: with the check removed a thousand-and-first row "
                + "would stand")
            .isEqualTo(1000);

        memberships.unplan(scope, iteration, planned.get(0), token(iteration));
        memberships.plan(scope, iteration, beyond, token(iteration));
        assertThat(membershipRowsOf(iteration))
            .as("the dropped row stands in the store beside a thousand counted ones")
            .isEqualTo(1001);

        UUID oneMore = item("one too many again");
        assertThat(refusalFrom(() ->
                memberships.plan(scope, iteration, oneMore, token(iteration))).reason())
            .as("and with a thousand counted again, the next is refused again")
            .isEqualTo(WorklistException.Reason.CARDINALITY_EXCEEDED);
    }

    // ==================================================================
    // Probe 4 — at most one active membership, and the service's demotion.
    // ==================================================================

    /**
     * Activating a second membership demotes the first, in one write.
     *
     * <p>The invariant itself belongs to the partial unique index and is
     * proved against the index, by raw SQL, in {@code SchemaConstraintIT}.
     * What is proved HERE is the other half: that the service expresses the
     * intention in one write rather than refusing it, so that an operator
     * does not have to perform two writes to say one thing.
     *
     * <p>Both halves are needed and neither substitutes for the other. A
     * service that refused would satisfy the index; an index that admitted
     * two would leave the service's demotion doing the work alone.
     */
    @Test
    void activating_a_second_membership_demotes_the_first_in_one_write() {
        UUID iteration = iterationId(created("sixth", 1));
        UUID first = onPath(item("worked first"));
        UUID second = onPath(item("worked next"));
        memberships.plan(scope, iteration, first, token(iteration));
        memberships.plan(scope, iteration, second, token(iteration));

        memberships.update(scope, iteration, first, Map.of(
            "membership_status", "active", "conflict_token", token(iteration)));
        memberships.update(scope, iteration, second, Map.of(
            "membership_status", "active", "conflict_token", token(iteration)));

        assertThat(memberships.read(scope, iteration, second).get("membership_status"))
            .isEqualTo("active");
        assertThat(memberships.read(scope, iteration, first).get("membership_status"))
            .as("the first was demoted in the same write, and NOT refused: a refusal "
                + "would make the operator perform two writes to express one intention")
            .isEqualTo("todo");
    }

    // ==================================================================
    // Probe 5 — what may enter an iteration at all.
    // ==================================================================

    /**
     * Planning sets no condition on an item but its phase, open or in
     * progress (TAR-0002 B9, REA-0011 Annex A1): an open item without a
     * milestone, an item whose status is not actionable, and an item whose
     * milestone is off the product path all enter an open iteration. A closed
     * item is refused as before, and a draft as well, each naming the address
     * only.
     */
    @Test
    void an_item_enters_an_iteration_in_the_phases_open_and_in_progress_only() {
        UUID iteration = iterationId(created("seventh", 1));

        UUID noMilestone = item("open, without a milestone");
        memberships.plan(scope, iteration, noMilestone, token(iteration));

        UUID resting = item("on hold, not actionable, without a milestone", restingStatus);
        memberships.plan(scope, iteration, resting, token(iteration));

        UUID offPath = withMilestone(item("off the path"), marker(Milestone.OFF_PATH));
        memberships.plan(scope, iteration, offPath, token(iteration));

        assertThat(memberships.query(scope))
            .as("RED STATE, by its trace: with the old precondition restored the item "
                + "without a milestone and the item that is not actionable would be "
                + "refused, and neither would be planned")
            .containsExactlyInAnyOrder(noMilestone, resting, offPath);

        UUID closed = onPath(item("finished", closedStatus));
        WorklistException refusal = refusalFrom(() ->
            memberships.plan(scope, iteration, closed, token(iteration)));
        assertThat(refusal.reason())
            .as("a closed item is refused with the code it was refused with before")
            .isEqualTo(WorklistException.Reason.ITEM_UNPLANNABLE);
        assertThat(refusal.offenders())
            .as("the refusal names the address, never the status it found: a status name "
                + "is the tenant's vocabulary (DEC-0043 R18)")
            .containsExactly("address");
        assertThat(memberships.query(scope)).doesNotContain(closed);

        UUID draft = draft("a draft, never submitted");
        WorklistException draftRefusal = refusalFrom(() ->
            memberships.plan(scope, iteration, draft, token(iteration)));
        assertThat(draftRefusal.reason())
            .as("a draft is refused with the code a closed item is refused with")
            .isEqualTo(WorklistException.Reason.ITEM_UNPLANNABLE);
        assertThat(draftRefusal.offenders()).containsExactly("address");
        assertThat(memberships.query(scope))
            .as("the items planned before stay planned, and the draft is none of them")
            .isNotEmpty()
            .doesNotContain(draft);
    }

    // ==================================================================
    // Probe 6 — the reorder: many rows, one token.
    // ==================================================================

    /**
     * <strong>A reorder writes twelve rows and presents ONE token.</strong>
     *
     * <p>This is the ratification of this session made observable. The
     * membership rows carry no token of their own precisely so that this is
     * expressible; had they one, the caller below would have had to present
     * twelve, and the aggregate would be the row again.
     *
     * <p>Twelve rather than two, and the number is not decoration: the point
     * is that the count of tokens does not follow the count of rows, and two
     * of each would leave that indistinguishable from one token per row.
     */
    @Test
    void a_reorder_writes_every_membership_and_presents_one_token() {
        UUID iteration = iterationId(created("the reorder", 1));
        List<UUID> planned = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) {
            UUID item = onPath(item("row " + i));
            memberships.plan(scope, iteration, item, token(iteration));
            planned.add(item);
        }

        List<UUID> reversed = new java.util.ArrayList<>(planned);
        java.util.Collections.reverse(reversed);

        // The wire form of the order is a list of canonical item addresses;
        // convert once for both writes and both expectations.
        List<String> reversedAddresses = reversed.stream()
            .map(this::addressOfItem).toList();

        // ONE token, for twelve rows.
        Map<String, Object> answer = iterations.update(scope, iteration, Map.of(
            "order", reversedAddresses,
            "conflict_token", token(iteration))).answer();

        assertThat(answer.get("order"))
            .as("the sequence is now the one that was given, and it took one token to "
                + "say so — twelve rows moved under the iteration's single aggregate "
                + "token")
            .isEqualTo(reversedAddresses);
        assertThat(memberships.read(scope, iteration, reversed.get(0)).get("position"))
            .as("position is derived from the order and never given")
            .isEqualTo(0);

        // The no-op half: sending the sequence back as it now stands moves
        // nothing, so no reader of this iteration is invalidated for free.
        String settled = token(iteration);
        iterations.update(scope, iteration, Map.of(
            "order", reversedAddresses,
            "conflict_token", settled));
        assertThat(token(iteration))
            .as("RED STATE, by its trace: without the comparison a re-sent sequence would "
                + "rotate the token and refuse every other reader's next write")
            .isEqualTo(settled);
    }

    /**
     * A reorder names exactly the members, and neither plans nor unplans.
     *
     * <p>An item left out would otherwise leave a membership at a position
     * the sequence no longer mentions, and an item added would be a plan
     * performed by a verb that says it is reordering.
     */
    @Test
    void a_reorder_that_names_a_stranger_is_refused_and_names_it() {
        UUID iteration = iterationId(created("strict order", 1));
        UUID member = onPath(item("a member"));
        UUID stranger = onPath(item("not a member"));
        memberships.plan(scope, iteration, member, token(iteration));

        String strangerAddress = addressOfItem(stranger);
        WorklistException refusal = refusalFrom(() ->
            iterations.update(scope, iteration, Map.of(
                "order", List.of(addressOfItem(member), strangerAddress),
                "conflict_token", token(iteration))));

        assertThat(refusal.reason())
            .isEqualTo(WorklistException.Reason.MEMBERSHIP_UNKNOWN);
        assertThat(refusal.offenders()).containsExactly("fields.order");

        // The legitimate neighbour: the sequence that names exactly the
        // members must go through, or the check would refuse every reorder.
        iterations.update(scope, iteration, Map.of(
            "order", List.of(addressOfItem(member)),
            "conflict_token", token(iteration)));
    }

    // ==================================================================
    // Probe 7 — leaving, promoting, and the goal axis.
    // ==================================================================

    /**
     * Unplanning takes an item out of the pool of planned ones and leaves the
     * record of it having been there.
     *
     * <p>The row is not deleted — this schema grants DELETE nowhere — so what
     * has to be observed is both halves: the derivation stops counting it,
     * and the row is still in the store.
     */
    @Test
    void unplanning_removes_the_item_from_planned_and_keeps_its_row()
            throws SQLException {
        UUID iteration = iterationId(created("leaving", 1));
        UUID leaving = onPath(item("taken out"));
        UUID staying = onPath(item("still here"));
        memberships.plan(scope, iteration, leaving, token(iteration));
        memberships.plan(scope, iteration, staying, token(iteration));

        memberships.unplan(scope, iteration, leaving, token(iteration));

        assertThat(memberships.query(scope))
            .as("the item returned to the pool it came from")
            .containsExactly(staying);
        assertThat(membershipRowsOf(iteration))
            .as("RED STATE, by its trace: both rows are still in the store. A verb that "
                + "deleted would need a privilege this schema grants nowhere, and the "
                + "record of the item having been in this iteration would be gone")
            .isEqualTo(2);
        assertThat(memberships.read(scope, iteration, staying).get("position"))
            .as("the sequence closed up behind the row that left, so position stays dense")
            .isEqualTo(0);
    }

    /**
     * {@code advance} promotes the first open iteration and writes the
     * pointer on the SETTINGS, presenting their token.
     *
     * <p>The pointer lives there rather than as a flag on the iteration,
     * which would allow two current ones. So the aggregate being written is
     * the settings row, and that is the token the verb asks for — an
     * iteration is not modified by being pointed at.
     */
    @Test
    void advance_promotes_the_first_open_iteration_and_writes_the_pointer() {
        UUID first = iterationId(created("first", 1));
        UUID second = iterationId(created("second", 2));

        Map<String, Object> afterFirst = iterations.advance(scope, settingToken()).answer();
        assertThat(afterFirst.get("current_iteration")).isEqualTo(first);

        Map<String, Object> afterSecond = iterations.advance(scope, settingToken()).answer();
        assertThat(afterSecond.get("current_iteration"))
            .as("advancing again takes the next one in the axis's order, by rank")
            .isEqualTo(second);

        WorklistException stale = refusalFrom(() ->
            iterations.advance(scope, (String) afterFirst.get("conflict_token")));
        assertThat(stale.reason())
            .as("RED STATE, by its trace: the pointer is on the settings, so a stale "
                + "settings token is what has to be refused here — a verb that presented "
                + "an iteration's token would be writing one aggregate under another's "
                + "guard")
            .isEqualTo(WorklistException.Reason.CONFLICT_TOKEN_STALE);
    }

    /**
     * A scope holds one active milestone, and activating a second demotes the
     * first in one write.
     *
     * <p>The invariant is the partial unique index, proved against the index
     * in {@code SchemaConstraintIT}. What is proved here is that the service
     * expresses the intention in one write rather than refusing it.
     */
    @Test
    void activating_a_milestone_demotes_the_one_that_was_active() {
        UUID first = (UUID) milestones.create(scope, Map.of("title", "first goal")).answer().get("id");
        UUID second = (UUID) milestones.create(scope, Map.of("title", "second goal")).answer().get("id");

        milestones.update(scope, first, Map.of("status", Milestone.ACTIVE,
            "conflict_token", milestoneToken(first)));
        milestones.update(scope, second, Map.of("status", Milestone.ACTIVE,
            "conflict_token", milestoneToken(second)));

        assertThat(milestones.read(scope, second).get("status")).isEqualTo(Milestone.ACTIVE);
        assertThat(milestones.read(scope, first).get("status"))
            .as("demoted in the same write, and not refused — a refusal would make the "
                + "operator perform two writes to express one intention")
            .isEqualTo(Milestone.PLANNED);
    }

    /**
     * A marker carries neither a vision nor a mission, and the refusal is
     * this service's rather than the database's.
     *
     * <p>The check constraint stays and is the mechanism. What is asserted
     * here is that the caller meets a typed refusal first — a constraint
     * violation arrives at flush, under JTA, outside the typed refusal model,
     * which is how a refusal becomes a 500.
     */
    @Test
    void a_marker_carrying_a_goal_is_refused_before_the_constraint_sees_it() {
        WorklistException refusal = refusalFrom(() -> milestones.create(scope, Map.of(
            "title", "off the path", "kind", Milestone.OFF_PATH,
            "vision", "a north star a marker may not have")));

        assertThat(refusal.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(refusal.offenders()).containsExactly("fields.kind");

        // Both legitimate neighbours: a marker without a goal, and a real
        // milestone with one.
        milestones.create(scope, Map.of("title", "off the path", "kind", Milestone.OFF_PATH));
        milestones.create(scope, Map.of("title", "a real goal", "vision", "the north star"));
    }

    // ==================================================================
    // Probe 8 — the shape of the store the aggregate rule depends on.
    // ==================================================================

    /**
     * There is no conflict token on {@code iteration_membership}, and there
     * must not be.
     *
     * <p>Asserted against the catalog rather than against the entity: a
     * column the entity does not map is still a column, and the invariant is
     * about the STORE. A token here would invert the ratification — the
     * aggregate would be the row again, and a reorder would present twelve
     * tokens instead of the iteration's one.
     *
     * <p>The three that DO carry one are asserted in the same breath, so the
     * check cannot pass by finding no columns at all.
     */
    @Test
    void the_token_is_on_the_roots_and_never_on_the_membership() throws SQLException {
        try (Connection c = Db.asService()) {
            assertThat(PlanningFixture.hasConflictToken(c, "iteration_membership"))
                .as("RED STATE, observed: a token on the membership is the most tempting "
                    + "column in this migration and the one that would undo the "
                    + "aggregate rule. It must not be there")
                .isFalse();

            assertThat(List.of(
                    PlanningFixture.hasConflictToken(c, "item"),
                    PlanningFixture.hasConflictToken(c, "iteration"),
                    PlanningFixture.hasConflictToken(c, "milestone"),
                    PlanningFixture.hasConflictToken(c, "scope_setting")))
                .as("and the four roots must all carry one, or the assertion above would "
                    + "be passing on a catalog read that finds nothing anywhere")
                .containsExactly(true, true, true, true);
        }
    }

    /**
     * A number handed out on either planning axis is never handed out again.
     *
     * <p>The mark records what was ISSUED, which is not the same set as what
     * exists: a closed iteration stays in the table and the next number
     * counts past it. An allocator reading {@code max(number) + 1} would pass
     * this only because nothing here deletes — so the case closes an
     * iteration first, which is the state where a derived allocator and a
     * persisted mark still agree, and then checks that the mark kept
     * counting.
     */
    @Test
    void a_planning_number_is_never_handed_out_twice() {
        Map<String, Object> first = created("first", 1);
        UUID firstId = iterationId(first);
        memberships.plan(scope, firstId, onPath(item("in the first")), token(firstId));
        memberships.update(scope, firstId, memberships.query(scope).get(0), Map.of(
            "membership_status", "done", "conflict_token", token(firstId)));
        iterations.close(scope, firstId, "first outcome", token(firstId));

        Map<String, Object> second = created("second", 2);

        assertThat((Long) second.get("number"))
            .as("RED STATE, by its trace: the first iteration is CLOSED and its number is "
                + "still spent. An allocator that counted the live rows would hand this "
                + "number out again")
            .isEqualTo(2L);
        assertThat((Long) first.get("number")).isEqualTo(1L);
    }

    // ==================================================================
    // Fixtures.
    // ==================================================================

    /** An iteration of this scope, with a rank so the order is deterministic. */
    private Map<String, Object> created(String motto, int rank) {
        return iterations.create(scope, Map.of(
            "title", motto,
            "motto", motto,
            "description", "what " + motto + " contains",
            "rank", rank)).answer();
    }

    private static UUID iterationId(Map<String, Object> iteration) {
        return (UUID) iteration.get("id");
    }

    /** The iteration's current token, read the way a caller would. */
    private String token(UUID iterationId) {
        return (String) iterations.read(scope, iterationId).get("conflict_token");
    }

    private String settingToken() {
        return (String) settings.read(scope).get("conflict_token");
    }

    private String milestoneToken(UUID milestoneId) {
        return (String) milestones.read(scope, milestoneId).get("conflict_token");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> warningsOf(Map<String, Object> answer) {
        return (List<Object>) answer.get("warnings");
    }

    private UUID item(String title) {
        return item(title, actionableStatus);
    }

    /**
     * An item in the status given: submitted, so that it stands in the phase
     * open, and closed into the status where the status is bound to the phase
     * closed (REA-0011 D11, D12).
     */
    private UUID item(String title, Long statusId) {
        // The item view, declared before anything is created under it: an item
        // acquires its address at creation, so the view it is addressed under
        // has to exist by then. Declaring is idempotent.
        selectors.open(scope, Selector.ITEM);
        ItemStatus status = vocabulary.requireStatus(scope, statusId);
        if (status.closed) {
            return ItemLifecycle.closed(items, scope, Map.of("title", title), status.name);
        }
        return ItemLifecycle.open(items, scope, Map.of("title", title, "status", status.name));
    }

    /** A draft, never submitted. */
    private UUID draft(String title) {
        selectors.open(scope, Selector.ITEM);
        return ItemLifecycle.draft(items, scope, Map.of("title", title, "status", "open"));
    }

    /** A milestone of the given kind. Markers carry neither vision nor mission. */
    private UUID marker(String kind) {
        return (UUID) milestones.create(scope, Map.of(
            "title", kind + " position", "kind", kind)).answer().get("id");
    }

    /** An item carrying a real goal. */
    private UUID onPath(UUID itemId) {
        return withMilestone(itemId, (UUID) milestones.create(scope, Map.of(
            "title", "a goal", "vision", "the north star in a sentence")).answer().get("id"));
    }

    /**
     * An item pointed at the given milestone.
     *
     * <p>The pointing itself is {@link PlanningFixture}, which names why it
     * has to go around the service: no verb assigns this field.
     */
    private UUID withMilestone(UUID itemId, UUID milestoneId) {
        return PlanningFixture.pointAtMilestone(itemId, milestoneId);
    }

    private static int membershipRowsOf(UUID iterationId) throws SQLException {
        return PlanningFixture.membershipRowsOf(iterationId);
    }

    /** The canonical address of an item as the wire form of an order entry. */
    private String addressOfItem(UUID itemId) {
        Map<String, Object> read = items.read(scope, itemId);
        Object number = read.get("number");
        Object slug = read.get("scope");
        String scopeSlug = String.valueOf(slug == null ? scope : slug);
        return "worklist://" + scopeSlug + "/item/" + number;
    }

    private static WorklistException refusalFrom(ThrowingCallable call) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown)
            .as("the call must be refused, and refused with this service's typed refusal "
                + "rather than with whatever the database or the ORM raised")
            .isInstanceOf(WorklistException.class);
        return (WorklistException) thrown;
    }
}
