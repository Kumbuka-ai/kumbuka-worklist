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
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The counter of a view, observed where it is missing or stands behind the
 * numbers already handed out: the store never hands out a number twice.
 *
 * <h2>Why the state is planted by hand</h2>
 *
 * Every fresh scope opened through the verb surface carries its scope-wide
 * counter -- {@code SelectorRegistry.open} opens it with the view, so a scope
 * born through this test never falls into either shape. The shapes are
 * therefore constructed under the migrator: the counter row is dropped from a
 * freshly opened scope, or put back at zero over numbers already in use.
 *
 * <h2>The two cases here</h2>
 *
 * <ol>
 *   <li>{@link #a_create_refuses_typed_when_the_counter_of_its_view_is_missing}
 *       -- without a counter row for the view, {@code allocate} refuses with
 *       {@code SELECTOR_UNDECLARED} and opens no counter on the fly; nothing
 *       is written.</li>
 *
 *   <li>{@link #a_counter_behind_the_highest_number_is_refused_by_the_unique_index}
 *       -- with the counter at zero over seven milestones numbered 1 to 7, the
 *       next {@code create} would take number 1 again; the unique index of the
 *       store refuses it, and the scope still holds the seven numbers, each
 *       once.</li>
 * </ol>
 *
 * <p>An earlier revision of this class also replayed, in SQL written in the
 * test, the backfill of the counters that a migration of the former line
 * carried, and held what that replay inserted. The store line from V1 carries
 * no such backfill and opens every counter with its view, so the replay and
 * the assertions on its result left with it.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class NumberSpaceCounterIT {

    @Inject SelectorRegistry selectors;
    @Inject ScopeSettingService settings;
    @Inject IterationService iterations;
    @Inject MilestoneService milestones;

    private UUID tenant;
    private UUID scope;

    @BeforeEach
    void aScopeOfItsOwn() {
        tenant = UUID.fromString(
            ConfigProvider.getConfig().getValue("worklist.tenant-id", String.class));
        scope = UUID.randomUUID();
        selectors.open(scope, Selector.ITEM);
        selectors.open(scope, Selector.MILESTONE);
        selectors.open(scope, Selector.ITERATION);
        settings.create(scope, Map.of());
    }

    @Test
    void a_create_refuses_typed_when_the_counter_of_its_view_is_missing() throws SQLException {
        // A declared view without its scope-wide number_space row.
        deleteNumberSpaceRows(Selector.ITERATION);

        WorklistException refusal = refusalFrom(() -> iterations.create(scope, Map.of(
            Field.TITLE.canonicalName(), "any title",
            Field.MOTTO.canonicalName(), "any motto",
            Field.DESCRIPTION.canonicalName(), "any description")));
        assertThat(refusal.reason())
            .as("without the counter of its view, allocate refuses typed with "
                + "SELECTOR_UNDECLARED rather than opening a counter on the fly")
            .isEqualTo(WorklistException.Reason.SELECTOR_UNDECLARED);
        assertThat(rowCount("iteration")).as("the refused create wrote no iteration")
            .isZero();
        assertThat(counterRows(Selector.ITERATION)).as("and opened no counter")
            .isZero();
    }

    @Test
    void a_counter_behind_the_highest_number_is_refused_by_the_unique_index()
            throws SQLException {
        // The scope carries seven milestones, numbered 1..7, planted directly.
        for (long number = 1; number <= 7; number++) {
            plantMilestoneAt(number);
        }

        // The counter put back at zero over them.
        deleteNumberSpaceRows(Selector.MILESTONE);
        insertMilestoneCounterAt(0);

        Throwable refused = catchThrowable(() -> milestones.create(scope, Map.of(
            Field.TITLE.canonicalName(), "trying to reuse a number",
            Field.KIND.canonicalName(), Milestone.GOAL)));
        assertThat(refused)
            .as("a counter behind the highest number would hand out number 1 again; the "
                + "create is refused")
            .isNotNull();
        assertThat(sqlStatesIn(refused))
            .as("and refused by the unique index of the store (23505, unique_violation): %s",
                refused)
            .contains("23505");
        assertThat(milestoneNumbers())
            .as("the scope holds the seven numbers, each once, and no number twice")
            .containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L);
    }

    // ==================================================================
    // Fixtures.
    // ==================================================================

    private void deleteNumberSpaceRows(String selectorToken) throws SQLException {
        try (Connection c = Db.asMigrator()) {
            Db.bindTenant(c, tenant);
            try (var st = c.prepareStatement("""
                    DELETE FROM worklist.number_space
                    WHERE selector_pk IN (
                        SELECT pk FROM worklist.selector
                        WHERE tenant_id = ? AND scope_id = ? AND token = ?)
                    """)) {
                st.setObject(1, tenant);
                st.setObject(2, scope);
                st.setString(3, selectorToken);
                st.executeUpdate();
            }
            c.commit();
        }
    }

    private void insertMilestoneCounterAt(long mark) throws SQLException {
        try (Connection c = Db.asMigrator()) {
            Db.bindTenant(c, tenant);
            try (var st = c.prepareStatement("""
                    INSERT INTO worklist.number_space
                        (tenant_id, scope_id, selector_pk, high_water_mark)
                    SELECT ?, ?, s.pk, ?
                    FROM worklist.selector s
                    WHERE s.tenant_id = ? AND s.scope_id = ? AND s.token = 'milestone'
                    """)) {
                st.setObject(1, tenant);
                st.setObject(2, scope);
                st.setLong(3, mark);
                st.setObject(4, tenant);
                st.setObject(5, scope);
                st.executeUpdate();
            }
            c.commit();
        }
    }

    private void plantMilestoneAt(long number) throws SQLException {
        try (Connection c = Db.asMigrator()) {
            Db.bindTenant(c, tenant);
            try (var st = c.prepareStatement("""
                    INSERT INTO worklist.milestone
                        (id, tenant_id, scope_id, number, title, kind, status, updated_at)
                    VALUES (gen_random_uuid(), ?, ?, ?, ?, 'milestone', 'planned', now())
                    """)) {
                st.setObject(1, tenant);
                st.setObject(2, scope);
                st.setLong(3, number);
                st.setString(4, "milestone " + number);
                st.executeUpdate();
            }
            c.commit();
        }
    }

    private long rowCount(String table) throws SQLException {
        try (Connection c = Db.asMigrator()) {
            Db.bindTenant(c, tenant);
            try (var st = c.prepareStatement("SELECT count(*) FROM worklist." + table
                    + " WHERE tenant_id = ? AND scope_id = ?")) {
                st.setObject(1, tenant);
                st.setObject(2, scope);
                try (var rs = st.executeQuery()) {
                    rs.next();
                    long count = rs.getLong(1);
                    c.rollback();
                    return count;
                }
            }
        }
    }

    private long counterRows(String selectorToken) throws SQLException {
        try (Connection c = Db.asMigrator()) {
            Db.bindTenant(c, tenant);
            try (var st = c.prepareStatement("""
                    SELECT count(*) FROM worklist.number_space n
                    JOIN worklist.selector s ON s.pk = n.selector_pk
                    WHERE n.tenant_id = ? AND n.scope_id = ? AND s.token = ?
                    """)) {
                st.setObject(1, tenant);
                st.setObject(2, scope);
                st.setString(3, selectorToken);
                try (var rs = st.executeQuery()) {
                    rs.next();
                    long count = rs.getLong(1);
                    c.rollback();
                    return count;
                }
            }
        }
    }

    private List<Long> milestoneNumbers() throws SQLException {
        List<Long> numbers = new ArrayList<>();
        try (Connection c = Db.asMigrator()) {
            Db.bindTenant(c, tenant);
            try (var st = c.prepareStatement("SELECT number FROM worklist.milestone "
                    + "WHERE tenant_id = ? AND scope_id = ? ORDER BY number")) {
                st.setObject(1, tenant);
                st.setObject(2, scope);
                try (var rs = st.executeQuery()) {
                    while (rs.next()) {
                        numbers.add(rs.getLong(1));
                    }
                }
            }
            c.rollback();
        }
        return numbers;
    }

    /** The SQL states along the cause chain of a failure, outermost first. */
    private static List<String> sqlStatesIn(Throwable failure) {
        List<String> states = new ArrayList<>();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                states.add(sql.getSQLState());
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return states;
    }

    private static WorklistException refusalFrom(ThrowingCallable call) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(WorklistException.class);
        return (WorklistException) thrown;
    }
}
