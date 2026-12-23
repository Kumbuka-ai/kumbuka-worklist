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
import io.quarkus.arc.Arc;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The lock of {@code define} and {@code activate} on the row of their item
 * type (REA-0026 D12, applied to the versions of a type; after the lock of
 * {@code define} and {@code activate} on the row of the selector in the
 * dispatch service at 5d46ad4): the two calls of one type are serialized, so
 * that two versions written at once take consecutive numbers, without a gap
 * and without a double, and two activations at once leave exactly one version
 * in force, the one activated last.
 *
 * <p>Two transactions meet in each case, as in {@link ConcurrentWriteIT}: the
 * first is held open in the test thread while the second runs on a thread of
 * its own, and the first commits only once the database reports the second
 * waiting on a lock the first holds ({@link LockWaits}).
 *
 * <p>The red state of the case of two defines is the service without the
 * lock: the second define reads the versions of the type as they stood before
 * the first, takes the number the first took, and waits on the unique index of
 * the store only to fail when the first commits.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class SchemaVersionLockIT {

    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);
    private static final String TYPE = "locked";

    @Inject ItemTypeService types;
    @Inject EntityManager em;

    private UUID scope;

    @BeforeEach
    void aScopeWithTheTypeDeclared() {
        scope = UUID.randomUUID();
        types.declare(scope, TYPE, Acting.managingSchemas());
    }

    @Test
    void two_defines_of_one_type_at_once_take_consecutive_numbers() throws Exception {
        Overlap overlap = overlap(() -> number(types.define(scope, TYPE, version(),
                Set.of(), Acting.managingSchemas()).answer()),
            () -> number(types.define(scope, TYPE, version(), Set.of(), Acting.managingSchemas()).answer()));

        assertThat(overlap.waited())
            .as("the second define waited on the lock the first held")
            .isTrue();
        assertThat(overlap.second())
            .as("RED STATE, observed: without the lock the second define takes the number the "
                + "first took and fails on the unique index; with it, it is taken")
            .isInstanceOf(Integer.class);
        assertThat(List.of(overlap.first(), overlap.second()))
            .as("the two defines took consecutive numbers, without a gap and without a double")
            .containsExactly(1, 2);
        assertThat(versions()).as("two drafts stand, numbered 1 and 2")
            .containsExactly("1 draft", "2 draft");
    }

    /**
     * Every committed call on the schema of a type appends one act at the next
     * place of the acts of the type (REA-0019 D12), under the lock of the row
     * of the type: two defines at once append two acts at consecutive places,
     * after the declaration's, and neither fails.
     */
    @Test
    void two_defines_of_one_type_at_once_append_acts_at_consecutive_places() throws Exception {
        Overlap overlap = overlap(
            () -> number(types.define(scope, TYPE, version(), Set.of(), Acting.managingSchemas()).answer()),
            () -> number(types.define(scope, TYPE, version(), Set.of(), Acting.managingSchemas()).answer()));

        assertThat(overlap.waited())
            .as("the second define waited on the lock the first held")
            .isTrue();
        assertThat(overlap.second())
            .as("the second define is taken, not refused on the place of its act")
            .isInstanceOf(Integer.class);
        assertThat(acts()).as("the declaration first, then one act per define, in the order "
                + "they were taken, without a gap and without a double")
            .containsExactly("1 declare -", "2 define 1", "3 define 2");
    }

    @Test
    void two_activations_at_once_leave_exactly_one_version_in_force() throws Exception {
        types.define(scope, TYPE, version(), Set.of(), Acting.managingSchemas());
        types.define(scope, TYPE, version(), Set.of(), Acting.managingSchemas());

        Overlap overlap = overlap(() -> number(types.activate(scope, TYPE, 1, true,
                Acting.managingSchemas()).answer()),
            () -> number(types.activate(scope, TYPE, 2, true, Acting.managingSchemas()).answer()));

        assertThat(overlap.waited())
            .as("the second activation waited on the lock the first held")
            .isTrue();
        assertThat(List.of(overlap.first(), overlap.second()))
            .as("both activations are taken, one after the other")
            .containsExactly(1, 2);
        assertThat(versions()).as("the version activated last is in force, the other retired")
            .containsExactly("1 retired", "2 active");
    }

    /**
     * A define and an activation of one type at once are serialized on the
     * row of the type alone: the define writes a new version, which the
     * activation, waiting on no row of a version, would otherwise never meet.
     * The activation therefore waits only while the lock of the type is
     * taken, and this case turns red at its first assertion when that lock is
     * removed, whatever the lock of the versions does.
     */
    @Test
    void a_define_and_an_activation_of_one_type_at_once_wait_on_the_row_of_the_type()
            throws Exception {
        types.define(scope, TYPE, version(), Set.of(), Acting.managingSchemas());

        Overlap overlap = overlap(() -> number(types.define(scope, TYPE, version(),
                Set.of(), Acting.managingSchemas()).answer()),
            () -> number(types.activate(scope, TYPE, 1, true, Acting.managingSchemas()).answer()));

        assertThat(overlap.waited())
            .as("RED STATE, observed: without the lock of the type the activation locks the "
                + "versions it sees, none of which the define holds, and never waits; with it, "
                + "the activation waited on the row of the type the define held")
            .isTrue();
        assertThat(List.of(overlap.first(), overlap.second()))
            .as("the define took number 2, the activation put number 1 in force")
            .containsExactly(2, 1);
        assertThat(versions()).as("version 1 in force, the version defined at once a draft")
            .containsExactly("1 active", "2 draft");
    }

    /**
     * The lock asks the runtime role for UPDATE of one column of the type,
     * {@code created_at}; the service holds no other and never writes it: the
     * row of the type stands as declared after a define and an activation.
     */
    @Test
    void the_lock_needs_update_of_one_column_of_a_type_and_the_service_writes_none()
            throws SQLException {
        String declared = typeRow();
        types.define(scope, TYPE, version(), Set.of(), Acting.managingSchemas());
        types.activate(scope, TYPE, 1, true, Acting.managingSchemas());
        assertThat(typeRow()).as("the row of the type is unchanged by define and activate")
            .isEqualTo(declared);
        try (Connection c = Db.asService()) {
            List<String> updatable = new ArrayList<>();
            try (PreparedStatement st = c.prepareStatement("SELECT a.attname "
                    + "FROM pg_catalog.pg_attribute a "
                    + "WHERE a.attrelid = 'worklist.item_type'::regclass AND a.attnum > 0 "
                    + "AND NOT a.attisdropped "
                    + "AND has_column_privilege(current_user, a.attrelid, a.attnum, 'UPDATE') "
                    + "ORDER BY a.attnum");
                 ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    updatable.add(rs.getString(1));
                }
            }
            c.rollback();
            assertThat(updatable).as("the runtime role may update created_at of a type alone")
                .containsExactly("created_at");
        }
    }

    // -----------------------------------------------------------------------

    /** The row of the type as text, as the runtime role reads it. */
    private String typeRow() throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement("SELECT to_jsonb(t)::text "
                    + "FROM worklist.item_type t WHERE t.scope_id = ? AND t.name = ?")) {
                st.setObject(1, scope);
                st.setString(2, TYPE);
                try (ResultSet rs = st.executeQuery()) {
                    assertThat(rs.next()).as("the type is declared").isTrue();
                    String row = rs.getString(1);
                    c.rollback();
                    return row;
                }
            }
        }
    }

    /** What two overlapping calls answered, and whether the second waited on the first. */
    private record Overlap(Object first, Object second, boolean waited) {
    }

    /**
     * Runs {@code first} in a transaction held open until {@code second}, on
     * a thread of its own, is seen waiting on it or has ended; then commits.
     * The second answers what it returned or the exception it raised.
     */
    private Overlap overlap(Callable<Object> first, Callable<Object> second) throws Exception {
        ExecutorService thread = Executors.newSingleThreadExecutor();
        try {
            Object answered;
            Future<Object> running;
            boolean waited;
            QuarkusTransaction.begin();
            try {
                answered = first.call();
                int holder = LockWaits.sessionOf(em);
                running = thread.submit(() -> onItsOwnThread(second));
                waited = LockWaits.waitsOn(holder, running);
            } finally {
                QuarkusTransaction.commit();
            }
            return new Overlap(answered, running.get(30, TimeUnit.SECONDS), waited);
        } finally {
            thread.shutdownNow();
        }
    }

    /** Runs one call with a request context of its own; a raised exception is its answer. */
    private static Object onItsOwnThread(Callable<Object> call) {
        var request = Arc.container().requestContext();
        request.activate();
        try {
            return call.call();
        } catch (Exception raised) {
            return raised;
        } finally {
            request.terminate();
        }
    }

    private static Object number(Map<String, Object> answer) {
        return ((Number) answer.get("version")).intValue();
    }

    /** The smallest version: one optional text. */
    private static Map<String, Object> version() {
        return Schemas.version(Schemas.optional("note", "text"));
    }

    /**
     * The acts on the schema of the type, each as {@code sequence kind version},
     * the version by its number and {@code -} where the act names none, as the
     * runtime role reads them.
     */
    private List<String> acts() throws SQLException {
        List<String> acts = new ArrayList<>();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement("SELECT a.sequence, a.kind, "
                    + "coalesce(v.version::text, '-') FROM worklist.item_type_act a "
                    + "JOIN worklist.item_type t ON t.id = a.item_type_id "
                    + "LEFT JOIN worklist.type_schema_version v ON v.id = a.definition_version_id "
                    + "WHERE a.scope_id = ? AND t.name = ? ORDER BY a.sequence")) {
                st.setObject(1, scope);
                st.setString(2, TYPE);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        acts.add(rs.getInt(1) + " " + rs.getString(2) + " " + rs.getString(3));
                    }
                }
            }
            c.rollback();
        }
        return acts;
    }

    /** The versions of the type, each as {@code number state}, as the runtime role reads them. */
    private List<String> versions() throws SQLException {
        List<String> versions = new ArrayList<>();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement("SELECT v.version, v.state "
                    + "FROM worklist.type_schema_version v "
                    + "JOIN worklist.item_type t ON t.id = v.item_type_id "
                    + "WHERE v.scope_id = ? AND t.name = ? ORDER BY v.version")) {
                st.setObject(1, scope);
                st.setString(2, TYPE);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        versions.add(rs.getInt(1) + " " + rs.getString(2));
                    }
                }
            }
            c.rollback();
        }
        return versions;
    }
}
