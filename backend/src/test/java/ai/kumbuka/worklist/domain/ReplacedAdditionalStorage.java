/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.TransactionSynchronizationRegistry;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A test double of the additional store: it records every act it is called
 * for, with the transaction it is called in and the rows the core has written
 * under that act by then, as that transaction sees them, and every version
 * {@code define} calls it for, with the transaction and the fields the
 * version was written with; armed, it fails with {@link #FAILURE}.
 *
 * <p>An alternative without a priority, enabled only by the profile of
 * {@link ReplaceablePartsIT} (REA-0026 D26).
 */
@Alternative
@ApplicationScoped
public class ReplacedAdditionalStorage implements ControlFieldAdditionalStorage {

    /** The failure an armed double raises. */
    static final String FAILURE = "the additional store refuses this write";

    /** The transaction key of a call made outside a transaction. */
    static final String NONE = "none";

    /**
     * One act the double was called for.
     *
     * @param kind        the kind of the act
     * @param fields      the names of the fields of the checked values, in their order
     * @param transaction the key of the transaction the call ran in; {@link #NONE} outside one
     * @param coreRows    the single values and the lists the core had written under the act
     */
    record Call(String kind, List<String> fields, Object transaction, long coreRows) {
    }

    /**
     * One version {@code define} called the double for.
     *
     * @param number      the number of the version written
     * @param fields      the names of the fields of the version, as written, in their order
     * @param sent        the names of the fields of the version as sent, in their order
     * @param transaction the key of the transaction the call ran in; {@link #NONE} outside one
     */
    record DefinitionCall(int number, List<String> fields, List<String> sent,
                          Object transaction) {
    }

    @Inject TransactionSynchronizationRegistry transactions;
    @Inject EntityManager em;

    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final List<DefinitionCall> definitionCalls = new CopyOnWriteArrayList<>();
    private volatile boolean armed;

    @Override
    public void store(ItemAct act, List<CheckedField> values) {
        long rows = em.createQuery("SELECT count(v) FROM FieldValue v WHERE v.actId = :act",
                Long.class).setParameter("act", act.id).getSingleResult()
            + em.createQuery("SELECT count(l) FROM ItemFieldList l WHERE l.actId = :act",
                Long.class).setParameter("act", act.id).getSingleResult();
        Object key = transactions.getTransactionKey();
        calls.add(new Call(act.kind, values.stream().map(value -> value.field().name).toList(),
            key == null ? NONE : key, rows));
        if (armed) {
            throw new IllegalStateException(FAILURE);
        }
    }

    @Override
    public void storeDefinition(DeclaredVersion version, SchemaDraft sent) {
        Object key = transactions.getTransactionKey();
        definitionCalls.add(new DefinitionCall(version.version().version,
            version.topFields().stream().map(field -> field.name).toList(),
            sent.schema().stream().map(SchemaDraft.Entry::name).toList(),
            key == null ? NONE : key));
        if (armed) {
            throw new IllegalStateException(FAILURE);
        }
    }

    /** Every act called for since the last reset, in the order called. */
    List<Call> calls() {
        return List.copyOf(calls);
    }

    /** Every version called for since the last reset, in the order called. */
    List<DefinitionCall> definitionCalls() {
        return List.copyOf(definitionCalls);
    }

    /** Fails every later call, or none. */
    void arm(boolean failing) {
        armed = failing;
    }

    void reset() {
        calls.clear();
        definitionCalls.clear();
        armed = false;
    }
}
