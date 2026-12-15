/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Sets the PostgreSQL session GUC {@code app.tenant_id} once per transaction
 * — layer 2 of the enforcement model, the half the database itself applies.
 *
 * <p>The policies read {@code current_setting('app.tenant_id', true)}.
 * Without this binding every query would fail closed, because an unset
 * setting yields NULL and the policy predicate then matches nothing. Failing
 * closed is the correct behaviour and it is also an unhelpful symptom: an
 * unbound transaction looks exactly like a correctly isolated one that has
 * no rows.
 *
 * <p>{@code set_config(…, is_local = true)} is {@code SET LOCAL} expressed as
 * SQL: the value is scoped to the current transaction and resets on commit or
 * rollback, so a connection handed back to the pool never carries one
 * caller's tenant into the next caller's transaction.
 */
@ApplicationScoped
public class TenantDatabaseBinding {

    /**
     * The key of the per-transaction record. Derived from this class rather
     * than written out, so that it names the service it runs in without a
     * second place that spells the service's name.
     */
    private static final String BOUND_KEY = TenantDatabaseBinding.class.getName() + ".bound";

    @Inject TenantContext context;
    @Inject EntityManager em;
    @Inject TransactionSynchronizationRegistry txReg;

    /**
     * Bind the current tenant onto the active transaction. Idempotent per
     * transaction: a second call with the same tenant is a no-op. A second
     * call with a DIFFERENT tenant is refused: it is logged, because it can
     * only be a programming error, and it throws an
     * {@link IllegalStateException} without setting the GUC again, so the
     * transaction keeps the tenant it was bound to first. One transaction
     * cannot honestly belong to two tenants, and switching it halfway would
     * let its later statements read and write under another tenant than its
     * earlier ones.
     *
     * <p>Called from inside an open transaction boundary. Outside one there
     * is no envelope for {@code SET LOCAL} and the call returns quietly; the
     * ORM filter still applies, and a tenant-scoped read that reaches the
     * database outside a transaction would be caught by the architecture
     * probe over raw SQL instead.
     */
    public void bindCurrentTransaction() {
        Optional<Set<String>> registry = ensureRegistry();
        if (registry.isEmpty()) {
            return;
        }
        Set<String> alreadyBound = registry.get();
        UUID current = context.current();
        String tenant = current.toString();
        if (alreadyBound.contains(tenant)) {
            return;
        }
        if (!alreadyBound.isEmpty()) {
            UUID bound = UUID.fromString(alreadyBound.iterator().next());
            TenancyLog.rebinding(TenancyLog.TenantId.of(bound), TenancyLog.TenantId.of(current));
            throw new IllegalStateException(
                "tenant rebinding inside one transaction refused; the transaction keeps its first tenant");
        }
        em.createNativeQuery("SELECT set_config('app.tenant_id', :v, true)")
            .setParameter("v", tenant)
            .getSingleResult();
        alreadyBound.add(tenant);
    }

    /** Whether the current transaction already carries a binding. Does not bind. */
    public boolean isBoundOnCurrentTransaction() {
        try {
            return txReg.getResource(BOUND_KEY) instanceof Set<?> s && !s.isEmpty();
        } catch (IllegalStateException noTx) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private Optional<Set<String>> ensureRegistry() {
        Object existing;
        try {
            existing = txReg.getResource(BOUND_KEY);
        } catch (IllegalStateException noTx) {
            // What the registry answers without a transaction (JTA 1.2,
            // TransactionSynchronizationRegistry). Any other failure is not
            // the absence of a transaction and is not taken for one: it
            // propagates, rather than leaving the transaction unbound.
            return Optional.empty();
        }
        if (existing instanceof Set<?>) {
            return Optional.of((Set<String>) existing);
        }
        Set<String> bound = new HashSet<>();
        try {
            txReg.putResource(BOUND_KEY, bound);
            txReg.registerInterposedSynchronization(new ResetSync(bound));
        } catch (IllegalStateException refused) {
            // The registry refused (transaction in an unexpected state). The
            // synchronization is housekeeping only — SET LOCAL resets itself
            // at commit or rollback either way — so skipping it is safe.
            return Optional.empty();
        }
        return Optional.of(bound);
    }

    /** Clears the per-transaction record at commit or rollback. */
    private static final class ResetSync implements Synchronization {
        private final Set<String> bound;

        ResetSync(Set<String> bound) {
            this.bound = bound;
        }

        @Override public void beforeCompletion() { /* no-op */ }

        @Override public void afterCompletion(int status) { bound.clear(); }
    }
}
