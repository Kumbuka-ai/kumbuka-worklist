/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.platform;

import ai.kumbuka.worklist.domain.WorklistException;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import ai.kumbuka.worklist.tenancy.TenantContext;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Resolving a scope against the platform's read contract — and, more
 * importantly, what happens when it cannot be resolved.
 *
 * <p>The interesting assertions here are the refusals. Under row-level
 * security an unbound session and an inaccessible scope produce the same
 * observable thing: zero rows. If the service returned an empty result for
 * both, the next person to see it would read "no such scope", and the
 * plausible repairs for that are to widen a privilege or to keep a local copy
 * of the directory — repairs to a symptom whose cause was a forgotten
 * binding, and each one a hole in the boundary the product sells.
 *
 * <p>So the two cases carry different typed reasons, and neither is ever an
 * empty return.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ScopeDirectoryIT {

    @Inject ScopeDirectory directory;
    @Inject TenantContext tenantContext;

    /**
     * The platform's grant, issued once the service's role exists. In a
     * deployment this is the platform's own migration; here it is a fixture,
     * for the same reason and in the same order.
     */
    @BeforeAll
    static void grantDirectoryAccess() {
        PlatformFixture.grantDirectoryAccess();
    }

    @Test
    void a_scope_the_subject_may_enter_resolves() {
        var access = directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
            SubstrateDatabaseResource.PROBE_SCOPE_SLUG, ScopeDirectory.Access.READ);

        assertThat(access.slug()).isEqualTo(SubstrateDatabaseResource.PROBE_SCOPE_SLUG);
        assertThat(access.scopeId())
            .isEqualTo(UUID.fromString(SubstrateDatabaseResource.SCOPE_ID));
        assertThat(access.archived())
            .as("archived is published rather than filtered, so a write into a retired "
                + "scope can be refused with a specific error instead of 'not found'")
            .isFalse();
    }

    @Test
    void a_scope_the_subject_may_not_enter_is_a_refusal_and_not_an_empty_result() {
        assertThatThrownBy(() -> directory.resolve("a-subject-who-is-not-a-member",
            SubstrateDatabaseResource.PROBE_SCOPE_SLUG, ScopeDirectory.Access.READ))
            .isInstanceOfSatisfying(WorklistException.class, e -> assertThat(e.reason())
                .as("the directory answers for the bound subject only, and its answer is "
                    + "the set of scopes a call may address — so a subject who is not a "
                    + "member gets a refusal, never an empty list to be worked around")
                .isEqualTo(WorklistException.Reason.SCOPE_UNRESOLVED));
    }

    @Test
    void a_scope_that_does_not_exist_is_a_refusal_too() {
        assertThatThrownBy(() -> directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
            "no-such-scope", ScopeDirectory.Access.READ))
            .isInstanceOfSatisfying(WorklistException.class, e ->
                assertThat(e.reason()).isEqualTo(WorklistException.Reason.SCOPE_UNRESOLVED));
    }

    /**
     * The fail-closed probe, both halves.
     *
     * <p>Resolving with no subject must fail with a reason that names the
     * binding — not with the same reason as an inaccessible scope, and not
     * with an empty result. Then the same call with the subject bound must
     * succeed, which is what shows the refusal was about the binding and not
     * about the scope.
     */
    @Test
    void resolving_without_a_bound_session_fails_loudly_and_names_the_binding() {
        assertThatThrownBy(() -> directory.resolve(null,
            SubstrateDatabaseResource.PROBE_SCOPE_SLUG, ScopeDirectory.Access.READ))
            .isInstanceOfSatisfying(WorklistException.class, e -> {
                assertThat(e.reason())
                    .as("an unbound session is a DIFFERENT refusal from an inaccessible "
                        + "scope. Collapsing them is what makes somebody widen a privilege "
                        + "to fix a forgotten set_config")
                    .isEqualTo(WorklistException.Reason.SESSION_NOT_BOUND);
                assertThat(e.getMessage()).isEqualTo("SESSION_NOT_BOUND");
            });

        assertThatThrownBy(() -> directory.resolve("  ",
            SubstrateDatabaseResource.PROBE_SCOPE_SLUG, ScopeDirectory.Access.READ))
            .isInstanceOfSatisfying(WorklistException.class, e ->
                assertThat(e.reason()).isEqualTo(WorklistException.Reason.SESSION_NOT_BOUND));

        // The other half: with the subject bound the same scope resolves. Without
        // this, the assertions above would hold just as well against a directory
        // that never resolves anything at all.
        assertThat(directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
                SubstrateDatabaseResource.PROBE_SCOPE_SLUG, ScopeDirectory.Access.READ).slug())
            .as("and with the session bound the very same call succeeds, which is what "
                + "makes the refusals above about the binding rather than about the view")
            .isEqualTo(SubstrateDatabaseResource.PROBE_SCOPE_SLUG);
    }

    /**
     * The tenant axis reaches the directory too: a subject that is a member
     * under one tenant does not resolve the scope while another tenant is
     * bound. The view keys on both settings, and this is the half that would
     * be missed by only ever testing the subject.
     */
    @Test
    void a_foreign_tenant_binding_does_not_resolve_the_scope() throws Exception {
        try (AutoCloseable ignored = tenantContext.bind(UUID.randomUUID())) {
            assertThatThrownBy(() -> directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
                SubstrateDatabaseResource.PROBE_SCOPE_SLUG, ScopeDirectory.Access.READ))
                .isInstanceOfSatisfying(WorklistException.class, e -> assertThat(e.reason())
                    .as("the directory keys on tenant AND subject; a valid subject under "
                        + "the wrong tenant must not reach the scope")
                    .isEqualTo(WorklistException.Reason.SCOPE_UNRESOLVED));
            assertThat(directory.visibleScopes(SubstrateDatabaseResource.PROBE_SUBJECT))
                .as("and the scope set of the facts of a call is empty under it")
                .isEmpty();
        }
    }

    // =======================================================================
    // The scope set of the facts of a call, and the object rules
    // =======================================================================

    /**
     * The scope set the permission check holds an addressed scope against:
     * the subject's scopes of this tenant, each with its id and slug, and no
     * private one. Read under the real role and grant of the service.
     */
    @Test
    void the_scope_set_is_the_subject_s_scopes_without_a_private_one() {
        stageScope(PRIVATE_SLUG, PRIVATE_ID, "private", false);

        var scopes = directory.visibleScopes(SubstrateDatabaseResource.PROBE_SUBJECT);

        assertThat(scopes)
            .as("the probe scope stands in the set with its id and its slug")
            .anySatisfy(scope -> {
                assertThat(scope.slug()).isEqualTo(SubstrateDatabaseResource.PROBE_SCOPE_SLUG);
                assertThat(scope.scopeId())
                    .isEqualTo(UUID.fromString(SubstrateDatabaseResource.SCOPE_ID));
            });
        assertThat(scopes).extracting(ScopeDirectory.ScopeAccess::slug)
            .as("a private scope is none this service serves and is not in the set, though "
                + "the view publishes it to the member")
            .doesNotContain(PRIVATE_SLUG);
        assertThat(directory.visibleScopes("a-subject-who-is-not-a-member"))
            .as("a subject that is a member of no scope may address none")
            .isEmpty();
    }

    /**
     * The kind stays an object rule of the directory: a private scope that
     * reaches it is refused for its kind, for a read as for a write.
     */
    @Test
    void a_private_scope_that_reaches_the_directory_is_refused_for_its_kind() {
        stageScope(PRIVATE_SLUG, PRIVATE_ID, "private", false);

        for (ScopeDirectory.Access access : ScopeDirectory.Access.values()) {
            assertThatThrownBy(() -> directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
                PRIVATE_SLUG, access))
                .isInstanceOfSatisfying(WorklistException.class, e -> assertThat(e.reason())
                    .as("%s of a private scope", access)
                    .isEqualTo(WorklistException.Reason.SCOPE_KIND_UNSUPPORTED));
        }
    }

    /**
     * The lock stays an object rule of the directory: it refuses a write and
     * admits a read.
     */
    @Test
    void a_locked_scope_refuses_a_write_and_admits_a_read() {
        stageScope(LOCKED_SLUG, LOCKED_ID, "project", true);

        assertThatThrownBy(() -> directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
            LOCKED_SLUG, ScopeDirectory.Access.WRITE))
            .isInstanceOfSatisfying(WorklistException.class, e ->
                assertThat(e.reason()).isEqualTo(WorklistException.Reason.SCOPE_LOCKED));
        assertThat(directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT, LOCKED_SLUG,
                ScopeDirectory.Access.READ).writable())
            .as("read, and named unwritable for the calls an answer offers")
            .isFalse();
    }

    /**
     * The write right the view publishes decides nothing: a muted member, for
     * whom the view answers {@code can_write} false, resolves an unlocked
     * scope for a write. Whether the call may write is the permission its door
     * declares, decided before the directory is asked.
     *
     * <p>RED PROBE: put the refusal on {@code can_write} back into
     * {@code ScopeDirectory.resolve} and this case goes red with
     * {@code SCOPE_READ_ONLY}.
     */
    @Test
    void the_write_right_of_the_view_decides_no_write() {
        PlatformFixture.run(
            "SELECT set_config('app.tenant_id', '" + SubstrateDatabaseResource.TENANT_ID
                + "', false)",
            "INSERT INTO public.user_account (tenant_id, subject, muted) SELECT '"
                + SubstrateDatabaseResource.TENANT_ID + "', '" + MUTED + "', true "
                + "WHERE NOT EXISTS (SELECT 1 FROM public.user_account WHERE subject = '"
                + MUTED + "')",
            "RESET app.tenant_id");

        var access = directory.resolve(MUTED, SubstrateDatabaseResource.PROBE_SCOPE_SLUG,
            ScopeDirectory.Access.WRITE);

        assertThat(access.canWrite()).as("the view publishes the withdrawn right").isFalse();
        assertThat(access.writable()).as("and the unlocked scope admits the write").isTrue();
    }

    private static final String PRIVATE_SLUG = "directory-private";
    private static final UUID PRIVATE_ID = UUID.fromString("00000000-0000-0000-0000-0000000003b1");
    private static final String LOCKED_SLUG = "directory-locked";
    private static final UUID LOCKED_ID = UUID.fromString("00000000-0000-0000-0000-0000000003b2");
    private static final String MUTED = "directory-muted-member";

    /** A scope of this tenant, of a kind and a lock state, published to every member. */
    private static void stageScope(String slug, UUID id, String kind, boolean locked) {
        PlatformFixture.run(
            "SELECT set_config('app.tenant_id', '" + SubstrateDatabaseResource.TENANT_ID
                + "', false)",
            "INSERT INTO public.scope (id, tenant_id, slug, kind, locked) SELECT '" + id
                + "', '" + SubstrateDatabaseResource.TENANT_ID + "', '" + slug + "', '" + kind
                + "', " + locked + " WHERE NOT EXISTS (SELECT 1 FROM public.scope WHERE id = '"
                + id + "')",
            "RESET app.tenant_id");
    }
}
