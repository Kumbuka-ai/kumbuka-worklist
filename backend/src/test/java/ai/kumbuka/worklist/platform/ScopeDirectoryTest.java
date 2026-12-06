/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.platform;

import ai.kumbuka.worklist.domain.WorklistException;
import ai.kumbuka.worklist.repository.ScopeAccessRepository;
import ai.kumbuka.worklist.repository.ScopeAccessRepository.ScopeAccessRow;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the directory decides on the rows of the read contract, over rows
 * staged in memory: the scope set of the facts of a call, and the object rules
 * of a scope -- its kind and its lock -- with the write right deciding
 * nothing. The same statements against the real view under the service's role
 * and grant are {@code ScopeDirectoryIT}'s.
 */
class ScopeDirectoryTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-00000000e001");
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-00000000e011");
    private static final UUID PRIVATE = UUID.fromString("00000000-0000-0000-0000-00000000e012");
    private static final UUID LOCKED = UUID.fromString("00000000-0000-0000-0000-00000000e013");
    private static final UUID GLOBAL = UUID.fromString("00000000-0000-0000-0000-00000000e014");

    /** A muted member's view: every project scope answers can_write false. */
    private static final List<ScopeAccessRow> ROWS = List.of(
        new ScopeAccessRow(PROJECT, TENANT, "a-project", false, "project", false, false),
        new ScopeAccessRow(PRIVATE, TENANT, "a-private", false, "private", false, true),
        new ScopeAccessRow(LOCKED, TENANT, "a-locked", false, "project", true, false),
        new ScopeAccessRow(GLOBAL, TENANT, "a-global", false, "global", false, false));

    @Test
    void the_scope_set_carries_id_and_slug_and_leaves_a_private_scope_out() {
        ScopeDirectory directory = over(ROWS, true);

        assertThat(directory.visibleScopes("a-subject"))
            .extracting(ScopeDirectory.ScopeAccess::scopeId, ScopeDirectory.ScopeAccess::slug)
            .as("every scope the view publishes but the private one, which this service "
                + "serves nothing in")
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple(PROJECT, "a-project"),
                org.assertj.core.groups.Tuple.tuple(LOCKED, "a-locked"),
                org.assertj.core.groups.Tuple.tuple(GLOBAL, "a-global"));
    }

    @Test
    void the_scope_set_is_read_only_under_a_bound_session() {
        ScopeDirectory directory = over(ROWS, false);

        assertThatThrownBy(() -> directory.visibleScopes("a-subject"))
            .isInstanceOfSatisfying(WorklistException.class, e -> assertThat(e.reason())
                .as("an unbound session is named, never read as an empty set")
                .isEqualTo(WorklistException.Reason.SESSION_NOT_BOUND));
    }

    @Test
    void the_write_right_of_the_view_decides_no_write() {
        ScopeDirectory.ScopeAccess access = over(ROWS, true)
            .resolve("a-subject", "a-project", ScopeDirectory.Access.WRITE);

        assertThat(access.canWrite()).as("the view's answer is carried").isFalse();
        assertThat(access.writable())
            .as("and the unlocked scope admits the write: whether the call may write is the "
                + "permission its door declares")
            .isTrue();
    }

    @Test
    void the_lock_refuses_a_write_and_admits_a_read() {
        ScopeDirectory directory = over(ROWS, true);

        assertThatThrownBy(() -> directory.resolve("a-subject", "a-locked",
            ScopeDirectory.Access.WRITE))
            .isInstanceOfSatisfying(WorklistException.class, e -> {
                assertThat(e.reason()).isEqualTo(WorklistException.Reason.SCOPE_LOCKED);
                assertThat(e.offenders()).containsExactly("scope");
            });
        assertThat(directory.resolve("a-subject", "a-locked", ScopeDirectory.Access.READ)
                .writable())
            .as("read, and named unwritable for the calls an answer offers")
            .isFalse();
    }

    @Test
    void a_private_scope_that_reaches_the_directory_is_refused_for_its_kind() {
        ScopeDirectory directory = over(ROWS, true);

        assertThatThrownBy(() -> directory.resolve("a-subject", "a-private",
            ScopeDirectory.Access.READ))
            .isInstanceOfSatisfying(WorklistException.class, e ->
                assertThat(e.reason()).isEqualTo(WorklistException.Reason.SCOPE_KIND_UNSUPPORTED));
    }

    @Test
    void a_slug_the_view_does_not_publish_is_unresolved() {
        assertThatThrownBy(() -> over(ROWS, true).resolve("a-subject", "elsewhere",
            ScopeDirectory.Access.READ))
            .isInstanceOfSatisfying(WorklistException.class, e ->
                assertThat(e.reason()).isEqualTo(WorklistException.Reason.SCOPE_UNRESOLVED));
    }

    /** A directory over rows held in memory, with the session bound or not. */
    private static ScopeDirectory over(List<ScopeAccessRow> rows, boolean bound) {
        ScopeDirectory directory = new ScopeDirectory();
        directory.scopes = new HeldRows(rows, bound);
        return directory;
    }

    /** The read contract as rows in memory: what the view would answer, and no database. */
    private static final class HeldRows extends ScopeAccessRepository {

        private final List<ScopeAccessRow> rows;
        private final boolean bound;

        HeldRows(List<ScopeAccessRow> rows, boolean bound) {
            this.rows = rows;
            this.bound = bound;
        }

        @Override
        public Optional<ScopeAccessRow> findBySlug(String slug) {
            return rows.stream().filter(row -> row.slug().equals(slug)).findFirst();
        }

        @Override
        public List<ScopeAccessRow> findAll() {
            return rows;
        }

        @Override
        public void bindSubject(String subject) {
            // The session settings are the database's; nothing to bind in memory.
        }

        @Override
        public Optional<Object> boundTenant() {
            return bound ? Optional.of(TENANT) : Optional.empty();
        }

        @Override
        public Optional<Object> boundSubject() {
            return bound ? Optional.of("a-subject") : Optional.empty();
        }
    }
}
