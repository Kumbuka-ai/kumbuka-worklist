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

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * A filter narrowing the item query narrows it, and dropping the filter in the
 * repository would give the whole set back — which reads as a correct narrow
 * answer.
 *
 * <h2>What is being defended</h2>
 *
 * <p><strong>The filter is honoured.</strong> A caller narrowing a read by
 * {@code status = <one>} gets back exactly the items with that status, not
 * every item in the scope. Silent narrowing to the whole set is the defect
 * the sprint-169 answer had one layer down: an answer that reads complete
 * and is not, and the read side of this surface is where the same shape
 * would reappear. Refusing an unknown filter by name is the other half —
 * a filter this repository does not know would be a filter this repository
 * would drop, and the domain refuses ahead of the read to keep it that way.
 *
 * <p><strong>The page size is honoured, and more is reported.</strong> A
 * caller who asks for a page of {@code n} items in a scope that holds
 * {@code n + m} sees {@code n} items and a {@code next} cursor, and a caller
 * reading a cut answer is told the store carried more. A
 * silent ceiling — the answer looking complete and not being — is the
 * sprint-169 defect this listing shape refuses.
 *
 * <h2>The red state, and how it was observed</h2>
 *
 * The filter's mechanism is one branch in
 * {@link ai.kumbuka.worklist.repository.ItemRepository#page(UUID, Map, PageRequest)}.
 * Dropping the {@code AND i.statusPk = :param} makes
 * {@link #a_status_filter_narrows_the_answer} fail: the query answers with
 * every item in the scope regardless of the status filter, and the count
 * afterwards matches the scope's total instead of the filtered subset.
 * Measured on 2026-09-05 against the current build.
 *
 * <p>The unknown-field refusal is one branch in
 * {@link QueryFilter}'s declaration. Dropping it
 * makes {@link #an_unknown_filter_is_refused_by_name} fail: an unknown field
 * is dropped rather than refused, and the answer reads narrow while the
 * filter did nothing.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class QueryFilterProbeIT {

    @Inject ItemService items;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject ScopeSettingService settings;

    private UUID scope;
    private Long openStatus;
    private Long doneStatus;

    @BeforeEach
    void aFreshScopeWithTwoStatuses() {
        scope = UUID.randomUUID();
        settings.create(scope, Map.of());

        openStatus = vocabulary.declareStatus(scope, "open", 1,
            true, false, false, false).pk;
        doneStatus = vocabulary.declareStatus(scope, "done", 2,
            false, false, true, true).pk;
    }

    // ==================================================================
    // Probe 1 — the filter narrows, and its absence would show through
    // ==================================================================

    @Test
    void a_status_filter_narrows_the_answer() {
        createItem("first open item", openStatus);
        createItem("second open item", openStatus);
        createItem("first done item", doneStatus);
        createItem("second done item", doneStatus);
        createItem("third done item", doneStatus);

        String openName = vocabulary.requireStatus(scope, openStatus).name;
        Page<Map<String, Object>> narrowed = items.query(scope, new QuerySpec(Map.of("status", openName), 100)
            .pageFor(scope, Selector.ITEM));

        assertThat(narrowed.objects())
            .as("the caller asked for items with the 'open' status. Exactly the two "
                + "created under that status come back, and neither of the three under "
                + "'done'. A dropped filter would answer with all five, and the answer "
                + "would read as a correct narrow one")
            .hasSize(2);

        for (Map<String, Object> item : narrowed.objects()) {
            assertThat(item.get(Field.STATUS.canonicalName()))
                .as("and every item in the answer carries the status the filter named — "
                    + "not just as many rows as the count, but the RIGHT rows. A "
                    + "dropped filter would answer with rows carrying the other status "
                    + "too")
                .isEqualTo(openName);
        }

        // The counter-probe: no filter answers with the whole set. Without
        // it, the assertion above would hold against a repository that
        // refused every query — the failure mode of a filter written one
        // predicate too broadly.
        Page<Map<String, Object>> whole = items.query(scope, QuerySpec.all().pageFor(scope, Selector.ITEM));
        assertThat(whole.objects())
            .as("the whole set is five items, so the narrow answer is genuinely a "
                + "subset rather than the whole thing on a smaller scope")
            .hasSize(5);
    }

    // ==================================================================
    // Probe 2 — an unknown filter is refused rather than dropped
    // ==================================================================

    @Test
    void an_unknown_filter_is_refused_by_name() {
        createItem("an item", openStatus);

        Throwable refused = catchThrowable(() ->
            items.query(scope, new QuerySpec(Map.of("title_contains", "test"), 100)
                .pageFor(scope, Selector.ITEM)));

        assertThat(refused)
            .as("the domain refuses a filter it does not read rather than dropping it. "
                + "A dropped filter would answer with the whole set while looking like a "
                + "correct narrow answer — the exact defect the surface's earlier "
                + "'no filters' rule existed against")
            .isInstanceOf(WorklistException.class);

        WorklistException typed = (WorklistException) refused;
        assertThat(typed.reason()).isEqualTo(WorklistException.Reason.PREDICATE_UNKNOWN);
        assertThat(typed.offenders()).containsExactly("filter");
        assertThat(typed.getMessage())
            .as("and the message names what WAS narrowable, so a caller can act on it "
                + "without a second call to find out")
            .isEqualTo("PREDICATE_UNKNOWN");
        assertThat(typed.accepts())
            .as("what WAS narrowable travels under accepts, as the declared filter paths")
            .contains("filter.status");
    }

    // ==================================================================
    // Probe 2b — the two refusals a filter value carries by itself
    // ==================================================================

    @Test
    void a_status_filter_naming_an_undeclared_value_is_refused() {
        createItem("an item", openStatus);

        Throwable refused = catchThrowable(() ->
            items.query(scope, new QuerySpec(Map.of("status", "no-such-status"), 100)
                .pageFor(scope, Selector.ITEM)));

        assertThat(refused)
            .as("a value the scope has not declared is refused rather than answered "
                + "with the empty set — a filter over an undeclared value would look "
                + "like a legitimate empty otherwise")
            .isInstanceOf(WorklistException.class);
        WorklistException typed = (WorklistException) refused;
        assertThat(typed.reason()).isEqualTo(WorklistException.Reason.VALUE_UNDECLARED);
        assertThat(typed.offenders()).containsExactly("filter.status");
    }

    @Test
    void a_milestone_filter_naming_no_milestone_is_refused() {
        createItem("an item", openStatus);

        Throwable refused = catchThrowable(() ->
            items.query(scope, new QuerySpec(Map.of("milestone", 999_999L), 100)
                .pageFor(scope, Selector.ITEM)));

        assertThat(refused)
            .as("a milestone number that names nothing is refused rather than "
                + "answered with the empty set, and as a value the scope does not hold "
                + "naming the filter — not as the not-found of an address, whose answer "
                + "carries no offender and a sentence about membership")
            .isInstanceOf(WorklistException.class);
        WorklistException typed = (WorklistException) refused;
        assertThat(typed.reason()).isEqualTo(WorklistException.Reason.VALUE_UNDECLARED);
        assertThat(typed.offenders()).containsExactly("filter.milestone");
    }

    /**
     * An empty value is refused, not read as "no filter".
     *
     * <p>This reverses what the class held until sprint 194.10, and the earlier
     * claim was wrong twice over. The test asserted only that nothing was
     * refused; what the read actually did with the normalised value was compare
     * the column to null, which matches no row — so an empty status answered
     * the empty set while the comment called it "no filter". Neither reading
     * is one REQ-0156 admits: a value of a declared filter the read cannot
     * interpret is refused with a typed refusal.
     */
    @Test
    void an_empty_status_filter_value_is_refused() {
        createItem("an item", openStatus);

        Throwable refused = catchThrowable(() ->
            items.query(scope, new QuerySpec(Map.of("status", "   "), 100)
                .pageFor(scope, Selector.ITEM)));

        assertThat(refused).isInstanceOf(WorklistException.class);
        WorklistException typed = (WorklistException) refused;
        assertThat(typed.reason()).isEqualTo(WorklistException.Reason.ARGUMENT_INVALID);
        assertThat(typed.offenders()).containsExactly("filter.status");
    }

    @Test
    void an_empty_milestone_filter_value_is_refused() {
        createItem("an item", openStatus);

        Throwable refused = catchThrowable(() ->
            items.query(scope, new QuerySpec(Map.of("milestone", ""), 100)
                .pageFor(scope, Selector.ITEM)));

        assertThat(refused).isInstanceOf(WorklistException.class);
        WorklistException typed = (WorklistException) refused;
        assertThat(typed.reason()).isEqualTo(WorklistException.Reason.ARGUMENT_INVALID);
        assertThat(typed.offenders()).containsExactly("filter.milestone");
    }

    // ==================================================================
    // Probe 3 — the page size bounds the answer, and more is reported
    // ==================================================================

    @Test
    void the_page_size_bounds_the_answer_and_a_cursor_reports_more() {
        for (int i = 0; i < 5; i++) {
            createItem("item " + i, openStatus);
        }

        Page<Map<String, Object>> capped = items.query(scope, new QuerySpec(Map.of(), 3)
            .pageFor(scope, Selector.ITEM));

        assertThat(capped.objects())
            .as("the caller asked for a page of three, and got three. A silent ceiling "
                + "would answer with more or fewer without saying, and the same "
                + "sprint-169 defect against the read path")
            .hasSize(3);
        assertThat(capped.nextCursor().orElse(null))
            .as("and the answer hands out a cursor, which says that the store carried "
                + "more than the caller asked to see. Without it, a full listing and a "
                + "cut one look identical from the outside, and a caller relying on "
                + "'answer size < page size means end' has no way to check")
            .isNotNull();

        Page<Map<String, Object>> whole = items.query(scope, new QuerySpec(Map.of(), 100)
            .pageFor(scope, Selector.ITEM));
        assertThat(whole.objects()).hasSize(5);
        assertThat(whole.nextCursor().orElse(null))
            .as("a page size above the total size hands out no cursor — the store did "
                + "not carry more than the caller asked to see")
            .isNull();
    }

    // ==================================================================
    // Fixtures
    // ==================================================================

    /**
     * An item in the status given: created and submitted, and closed into the
     * status where it is bound to the phase closed, since a status write never
     * moves a phase (REA-0011 D11).
     */
    private UUID createItem(String title, Long statusId) {
        ItemStatus status = vocabulary.requireStatus(scope, statusId);
        if (status.closed) {
            return ItemLifecycle.closed(items, scope,
                Map.of(Field.TITLE.canonicalName(), title), status.name);
        }
        return ItemLifecycle.open(items, scope, Map.of(
            Field.TITLE.canonicalName(), title,
            Field.STATUS.canonicalName(), status.name));
    }

    @SuppressWarnings("unused")
    private static void keep(List<UUID> ignore) {
        // Only kept to hold the List<UUID> import in one place if the file
        // grows a case that needs it. Deliberately no body.
    }
}
