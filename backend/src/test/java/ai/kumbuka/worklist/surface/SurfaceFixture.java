/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.platform.PlatformFixture;
import ai.kumbuka.worklist.realm.TestSubjectToken;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.security.TestIdentityAssociation;

import java.util.Set;

/**
 * The identities the surface probes call as, the roles they hold, and the
 * scope they can see.
 *
 * <p>Two subjects are needed rather than one because the check order's whole
 * point is observable only with both: a call against a scope the caller may not
 * see answers 404 however broken the rest of the call is, and "however broken"
 * cannot be measured without a second caller for whom the same call answers
 * something else.
 *
 * <p>Every identity names its roles, the system roles of the permission
 * catalogue, and the real permission check decides its calls on the facts the
 * service's own facts source establishes for it ({@link TestSubjectToken}).
 * The member and the stranger hold {@code owner}, the role that carries every
 * permission of this service, so that what tells them apart is the scope set
 * alone; a probe about a narrower role names that role.
 *
 * <p>The identity is switched programmatically rather than by minting tokens.
 * Which issuer this service trusts is a different question, answered by
 * {@code RealmBindingIT} against a Keycloak carrying two realms; what is asked
 * here is what the surface does with an authenticated subject, and a container
 * in front of every status-code assertion would not make that answer any truer.
 */
public final class SurfaceFixture {

    /** The scope the staged directory publishes, by the name a caller uses. */
    public static final String SCOPE = SubstrateDatabaseResource.PROBE_SCOPE_SLUG;

    /** The subject the directory answers for. */
    public static final String MEMBER = SubstrateDatabaseResource.PROBE_SUBJECT;

    /**
     * A member of the tenant whose shared write right the platform withdrew.
     *
     * <p>Registered by {@link #registerMutedMember()} and not by default: an
     * extra account changes what the staged view answers for every test that
     * runs without binding a subject, so it is staged by the classes that
     * need it. The write right decides nothing in this service; the probes
     * that stage this account show that its roles decide instead.
     */
    public static final String MUTED_MEMBER = "probe-muted-member";

    /**
     * A subject with no membership anywhere.
     *
     * <p>Authenticated and a stranger, which is the caller the check order is
     * written against: not an attacker with no token, but somebody who has one
     * and is asking about a scope that is none of their business.
     */
    public static final String STRANGER = "probe-stranger";

    /**
     * The system roles of the permission catalogue the probes name (catalogue
     * A.4.2, A.4.3): every permission of this service, reading, writing items,
     * planning.
     */
    public static final String OWNER = "owner";
    public static final String READER = "worklist-reader";
    public static final String ITEM_AUTHOR = "worklist-item-author";
    public static final String PLANNER = "worklist-planner";

    private SurfaceFixture() {
    }

    /**
     * Grants the directory read and registers the member as an account of the
     * tenant.
     *
     * <p>Membership is what the read contract answers on: the scopes in its
     * result are the set a call may address, so a subject with no account
     * resolves no scope. The stranger is deliberately NOT registered — that is
     * what makes it one.
     */
    public static void stage() {
        PlatformFixture.grantDirectoryAccess();
    }

    /**
     * A second scope of the same tenant, visible and empty of vocabulary.
     *
     * <p>The probe scope acquires declarations as other classes run against it,
     * so it cannot be used to observe what an UNDECLARED view answers — the
     * assertion would pass or fail by execution order. This one is published for
     * the probe that needs it and nothing declares anything in it.
     *
     * <p>Visible because the read contract joins a scope to the accounts of its
     * tenant: publishing the row is enough, and the member sees it for the same
     * reason it sees the other one.
     *
     * @return the slug, so the caller addresses it by the name it published
     */
    public static String publishEmptyScope(String slug, java.util.UUID id) {
        return publishScope(slug, id, "project", false);
    }

    /**
     * A scope of this tenant in a chosen kind and lock state, visible to the
     * member.
     *
     * <p>The properties the platform's read contract publishes since V24 —
     * kind, lock, and the write right derived from them — are what the
     * isolation probes are about, so the fixture has to be able to stage a
     * scope carrying each. Idempotent on the id, like its caller. The identity
     * the test holds is built again afterwards, so that the scope is in the
     * facts of its next call, as it would be in a deployment.
     *
     * @param kind   {@code project}, {@code private} or {@code global}, as the
     *               core spells them in {@code platform.scope.kind}
     * @param locked the content lock. A locked scope also arrives with
     *               {@code can_write} false, because the core derives one from
     *               the other
     * @return the slug, so the caller addresses it by the name it published
     */
    public static String publishScope(String slug, java.util.UUID id, String kind,
                                      boolean locked) {
        PlatformFixture.run(
            "SELECT set_config('app.tenant_id', '"
                + SubstrateDatabaseResource.TENANT_ID + "', false)",
            "INSERT INTO public.scope (id, tenant_id, slug, kind, locked) SELECT '" + id
                + "', '" + SubstrateDatabaseResource.TENANT_ID + "', '" + slug + "', '"
                + kind + "', " + locked + " "
                + "WHERE NOT EXISTS (SELECT 1 FROM public.scope WHERE id = '" + id + "')",
            "RESET app.tenant_id");
        TestSubjectToken.refresh();
        return slug;
    }

    /**
     * Registers a MUTED member of this tenant.
     *
     * <p>Muted is how the core withdraws a member's shared write right while
     * leaving their read — {@code MemberWritePolicy.assertCanWriteShared} — so
     * the view answers {@code can_write} false for this account in every
     * project scope. The service reads that column and decides nothing on it:
     * what this account may do is what its roles grant, which is what the
     * probes staging it show.
     */
    public static void registerMutedMember() {
        PlatformFixture.run(
            "SELECT set_config('app.tenant_id', '"
                + SubstrateDatabaseResource.TENANT_ID + "', false)",
            "INSERT INTO public.user_account (tenant_id, subject, muted) SELECT '"
                + SubstrateDatabaseResource.TENANT_ID + "', '" + MUTED_MEMBER + "', true "
                + "WHERE NOT EXISTS (SELECT 1 FROM public.user_account WHERE subject = '"
                + MUTED_MEMBER + "')",
            "RESET app.tenant_id");
    }

    /** Calls as the subject the scope is open to, holding every permission here. */
    public static void asMember(TestIdentityAssociation identity) {
        as(identity, MEMBER, OWNER);
    }

    /** Calls as the subject the scope is open to, holding the permission to read alone. */
    public static void asReader(TestIdentityAssociation identity) {
        as(identity, MEMBER, READER);
    }

    /** Calls as an authenticated subject the scope is closed to, holding every permission. */
    public static void asStranger(TestIdentityAssociation identity) {
        as(identity, STRANGER, OWNER);
    }

    /** Calls as a subject holding the roles named, and no other. */
    public static void as(TestIdentityAssociation identity, String subject, String... roles) {
        identity.setTestIdentity(TestSubjectToken.identity(subject, Set.of(roles)));
    }

    /** The collection URI of one view. */
    public static String collection(String view) {
        return "/api/" + SCOPE + "/" + view;
    }

    /** The item URI of one object. */
    public static String item(String view, Object number) {
        return collection(view) + "/" + number;
    }

    /** The URI of a membership, which is an id segment under its iteration. */
    public static String membership(Object iteration, Object item) {
        return item("iteration", iteration) + "/" + item;
    }

    /** The complete address of an object, as the MCP form spells one. */
    public static String address(String view, Object number) {
        return AddressParser.SCHEME + "://" + SCOPE + "/" + view + "/" + number;
    }
}
