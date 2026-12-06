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
import ai.kumbuka.worklist.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves a scope name against the platform's published read contract.
 *
 * <p>This service holds no scope table of its own and never reads the
 * platform's base tables. It holds {@code SELECT} on exactly one view and
 * nothing else, and the view answers one question — may this subject enter
 * this scope — without publishing the membership that produces the answer.
 * The scopes in its answer are the set a call may address, and that set is
 * one half of the facts the permission check decides on
 * ({@link CommunityCallFacts}); the other half is the permission. Neither is
 * decided here: the directory resolves a scope a call was admitted to and
 * keeps the object rules of a scope, its kind and its lock.
 *
 * <h2>The session contract</h2>
 *
 * Two settings, both bound <strong>transaction-locally</strong>:
 * {@code app.tenant_id} and {@code app.subject}. Transaction-local is not a
 * detail. A session-wide {@code SET} survives the connection's return to the
 * pool, so the next caller on that connection inherits the previous caller's
 * subject — a leak that appears under load, on a warm pool, and never in a
 * test.
 *
 * <h2>Why an empty result is an error here</h2>
 *
 * Under row-level security a missing transaction boundary produces zero rows,
 * and zero rows reads exactly like "no such scope". That resemblance is the
 * trap: the plausible repair for "no such scope" is to widen a privilege or
 * to fall back on a local table, and both would be repairs to a symptom whose
 * cause was a forgotten binding. So the binding is checked first and
 * separately, and its absence is a different typed error from an
 * unresolvable scope. Neither is ever an empty return.
 */
@ApplicationScoped
@TenantBound
public class ScopeDirectory {

    /*
     * Nothing here logs (DEC-0051, C4). The two anomalies this class finds --
     * a scope that does not resolve, a session that is not bound -- are
     * written at WARN by the surface where their refusal arrives, by the
     * reason code, and never with the slug, which is the caller's.
     */

    /**
     * The one scope kind this service refuses outright.
     *
     * <p>Spelled as the core spells it in {@code platform.scope.kind}; the
     * other two values, {@code project} and {@code global}, are both served
     * and neither needs a constant to be served.
     */
    private static final String PRIVATE_KIND = "private";

    /** The argument a refusal about the addressed scope names. */
    private static final String SCOPE_ARGUMENT = "scope";

    @Inject ScopeAccessRepository scopes;

    /**
     * The scope a caller named, or a typed refusal.
     *
     * <p>Three questions, in this order, and the order is the contract:
     *
     * <ol>
     *   <li>is there a row for this subject — no, and the answer is the
     *       not-found class, whether the scope is absent or merely invisible;
     *   <li>is it a kind this service serves — no, and the answer says so;
     *   <li>is the act a write into a locked scope.
     * </ol>
     *
     * <p>Two and three cannot be swapped with one: everything after the first
     * question is said only about a scope the read contract has already
     * published to this subject, which is what keeps a distinguishable answer
     * from becoming an enumeration oracle (ADR-0011).
     *
     * <p>Whether the subject may read or write at all is not among them. That
     * is the permission the calling door declares, and the permission check
     * has decided it before this runs; the write right the view publishes
     * ({@code can_write}) decides nothing here. So the lock is said only to a
     * caller whose permissions admit the write.
     *
     * @param subject the calling subject, as derived from the token
     * @param slug    the scope name the caller used
     * @param access  whether the act about to run reads or writes. Passed in
     *                rather than inferred: the directory knows what the
     *                contract says about the scope, and only the surface knows
     *                what the verb is about to do with it.
     */
    @Transactional
    public ScopeAccess resolve(String subject, String slug, Access access) {
        bindSubject(subject);
        requireSessionBound();

        Optional<ScopeAccessRepository.ScopeAccessRow> row = scopes.findBySlug(slug);

        if (row.isEmpty()) {
            // Reached only with both settings bound, so this genuinely means
            // "no such scope for this subject" and not "nothing was bound".
            // The surface writes the WARN line where this refusal arrives.
            throw new WorklistException(WorklistException.Reason.SCOPE_UNRESOLVED);
        }

        ScopeAccessRepository.ScopeAccessRow found = row.get();
        refuseUnservedKind(found);
        if (access == Access.WRITE) {
            refuseWriteIntoLockedScope(found);
        }

        return accessOf(found);
    }

    /**
     * Every scope this subject may address in this service: the scope set of
     * the facts of its call.
     *
     * <p>Under the same tenant and subject binding as {@link #resolve}, so the
     * set is this subject's in this tenant and nobody else's. A private scope
     * is not in it: this service keeps nothing in one, and the permission
     * check answers a scope outside the set as one that does not exist. An
     * empty list is an answer, not a refusal: a subject that is a member of no
     * scope may address none, and the check refuses every call of it that
     * names a scope.
     */
    @Transactional
    public List<ScopeAccess> visibleScopes(String subject) {
        bindSubject(subject);
        requireSessionBound();
        return scopes.findAll().stream()
            .filter(row -> !PRIVATE_KIND.equals(row.kind()))
            .map(ScopeDirectory::accessOf)
            .toList();
    }

    private static ScopeAccess accessOf(ScopeAccessRepository.ScopeAccessRow row) {
        return new ScopeAccess(row.scopeId(), row.tenantId(), row.slug(), row.archived(),
            row.kind(), row.locked(), row.canWrite());
    }

    /**
     * Whether the act about to run reads the scope or writes into it.
     *
     * <p>Two values and not a set of verbs: the directory has no business
     * knowing what {@code advance} is, and a list of verb names here would be
     * a second copy of the surface's own register — the copy that goes stale
     * the first time a verb is added. Whether the caller may read or write at
     * all is not what this says: that is the permission its door declares,
     * decided before the directory is asked.
     */
    public enum Access {
        /** The act reads. A locked scope admits it. */
        READ,
        /** The act writes. A locked scope refuses it. */
        WRITE
    }

    /**
     * A scope of a kind this service does not serve.
     *
     * <p>Checked for reads as well as writes, and deliberately: a private
     * scope holds no items to read either, so answering a read and refusing a
     * write would publish an address space that is empty by construction.
     */
    private static void refuseUnservedKind(ScopeAccessRepository.ScopeAccessRow scope) {
        if (!PRIVATE_KIND.equals(scope.kind())) {
            return;
        }
        throw new WorklistException(WorklistException.Reason.SCOPE_KIND_UNSUPPORTED,
            List.of(SCOPE_ARGUMENT));
    }

    /**
     * A write into a scope whose content is frozen: an object rule of the
     * scope, decided after the permission and for every caller it admits.
     */
    private static void refuseWriteIntoLockedScope(ScopeAccessRepository.ScopeAccessRow scope) {
        if (!scope.locked()) {
            return;
        }
        throw new WorklistException(WorklistException.Reason.SCOPE_LOCKED,
            List.of(SCOPE_ARGUMENT));
    }

    /**
     * Binds the calling subject for this transaction.
     *
     * <p>{@code is_local = true} is the whole safety property: the value resets
     * at commit or rollback and cannot ride a pooled connection into the next
     * caller's transaction.
     */
    private void bindSubject(String subject) {
        if (subject == null || subject.isBlank()) {
            throw new WorklistException(WorklistException.Reason.SESSION_NOT_BOUND);
        }
        scopes.bindSubject(subject);
    }

    /**
     * Fails loudly when either setting is unbound.
     *
     * <p>This runs BEFORE the query rather than interpreting its result,
     * because after the fact the two cases are indistinguishable: both produce
     * zero rows. Checking first is what lets the refusal name the actual cause,
     * and naming the cause is what stops the next person from repairing the
     * wrong thing.
     */
    private void requireSessionBound() {
        if (scopes.boundTenant().isEmpty() || scopes.boundSubject().isEmpty()) {
            throw new WorklistException(WorklistException.Reason.SESSION_NOT_BOUND);
        }
    }

    /**
     * One row of the read contract: the access answer, never the membership
     * behind it.
     *
     * <p>{@code archived} is published rather than filtered, deliberately: a
     * write into a retired scope must be refusable with a specific error
     * rather than with "not found", and a directory that hid archived scopes
     * could not tell the two apart. {@code kind}, {@code locked} and
     * {@code canWrite} arrived with V24 of the core and are carried for the
     * same reason: a refusal that cannot name which property refused it is a
     * refusal the caller cannot act on. {@code canWrite} is carried so that
     * what the platform publishes stays observable; no decision of this
     * service reads it.
     *
     * <p>Every value here has already been judged by {@link #resolve} for the
     * access it was resolved under, so a holder of this record is past the
     * refusals rather than expected to repeat them. It carries them so that a
     * caller downstream can say what it is holding — not so that a second
     * check can be written somewhere else and drift from this one.
     */
    public record ScopeAccess(UUID scopeId, UUID tenantId, String slug, boolean archived,
                              String kind, boolean locked, boolean canWrite) {

        /**
         * Whether the scope's own state admits a write: it is unlocked, the
         * object rule the write path refuses on. What the open calls of an
         * answer name rests on it beside the permissions of the call, so a
         * locked scope is named the reading calls alone.
         */
        public boolean writable() {
            return !locked;
        }
    }
}
