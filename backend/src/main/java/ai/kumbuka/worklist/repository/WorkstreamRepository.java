/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.repository;

import ai.kumbuka.worklist.domain.PageRequest;
import ai.kumbuka.worklist.domain.QueryFilter;
import ai.kumbuka.worklist.domain.Workstream;
import ai.kumbuka.worklist.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.NoResultException;
import jakarta.transaction.Transactional;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Every statement issued against the {@code workstream} table.
 *
 * <p>Separate from {@link SelectorRepository} because a workstream is one
 * of four views but is not itself a selector; it is a first-class row with
 * an address of its own, whose counter happens to be one of the four the
 * selector registry holds.
 */
@ApplicationScoped
@TenantBound
public class WorkstreamRepository {

    private static final String P_SCOPE = "scope";
    private static final String P_TOKEN = "token";
    private static final String P_ID    = "id";

    @Inject EntityManager em;
    @Inject Clock clock;

    /** The workstream of that id in a scope, if there is one. */
    @Transactional
    public Optional<Workstream> find(UUID scopeId, UUID id) {
        try {
            return Optional.of(em.createQuery(
                    "SELECT w FROM Workstream w WHERE w.scopeId = :scope AND w.id = :id",
                    Workstream.class)
                .setParameter(P_SCOPE, scopeId)
                .setParameter(P_ID, id)
                .getSingleResult());
        } catch (NoResultException absent) {
            return Optional.empty();
        }
    }

    /**
     * The workstream of that id in a scope, locked and read as it stands under
     * the lock, if there is one (C10.2, C11.1). Every write that checks its
     * token loads it here.
     */
    @Transactional
    public Optional<Workstream> lock(UUID scopeId, UUID id) {
        return find(scopeId, id).map(workstream -> {
            em.lock(workstream, LockModeType.PESSIMISTIC_WRITE);
            return underLock(workstream);
        });
    }

    /** The workstream of that token in a scope, if there is one. */
    @Transactional
    public Optional<Workstream> findByToken(UUID scopeId, String token) {
        try {
            return Optional.of(em.createQuery(
                    "SELECT w FROM Workstream w WHERE w.scopeId = :scope AND w.token = :token",
                    Workstream.class)
                .setParameter(P_SCOPE, scopeId)
                .setParameter(P_TOKEN, token)
                .getSingleResult());
        } catch (NoResultException absent) {
            return Optional.empty();
        }
    }

    /** The workstream of that number in a scope, if there is one. */
    @Transactional
    public Optional<Workstream> findByNumber(UUID scopeId, long number) {
        try {
            return Optional.of(em.createQuery(
                    "SELECT w FROM Workstream w WHERE w.scopeId = :scope AND w.number = :n",
                    Workstream.class)
                .setParameter(P_SCOPE, scopeId)
                .setParameter("n", number)
                .getSingleResult());
        } catch (NoResultException absent) {
            return Optional.empty();
        }
    }

    /** The default workstream of that scope; absent until it is seeded. */
    @Transactional
    public Optional<Workstream> findDefault(UUID scopeId) {
        try {
            return Optional.of(em.createQuery(
                    "SELECT w FROM Workstream w WHERE w.scopeId = :scope "
                        + "AND w.isDefault = true",
                    Workstream.class)
                .setParameter(P_SCOPE, scopeId)
                .getSingleResult());
        } catch (NoResultException absent) {
            return Optional.empty();
        }
    }

    /**
     * One page of a scope's workstreams, narrowed by the status the request
     * names, in its sort and continuing after its position — in the database,
     * by {@link KeysetClause}.
     */
    @Transactional
    public List<Workstream> page(UUID scopeId, PageRequest request) {
        StringBuilder jpql = new StringBuilder("SELECT w FROM Workstream w WHERE w.scopeId = :scope");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put(P_SCOPE, scopeId);
        request.value(QueryFilter.WORKSTREAM_STATUS).ifPresent(status -> {
            jpql.append(" AND w.status = :status");
            params.put("status", status);
        });
        KeysetClause.continueAndOrder(jpql, params, "w", request);
        var query = em.createQuery(jpql.toString(), Workstream.class);
        params.forEach(query::setParameter);
        return query.setMaxResults(KeysetClause.bound(request)).getResultList();
    }

    /**
     * True when this workstream has an item pointing at it.
     *
     * <p>Items and nothing else. A milestone was counted here too until
     * 2026-09-28, and the count was already meaningless: the milestone-workstream
     * edge was retracted on 2026-09-09 (TAR-0002 section 4), so a milestone row's
     * {@code workstream_id} says nothing about where the milestone belongs.
     * What the count is FOR is the rename refusal — a token may be corrected
     * while nothing points into it and is fixed once something does — and a
     * dead value pointing nowhere is not something that can break.
     */
    @Transactional
    public boolean hasReferences(UUID scopeId, long workstreamNumber) {
        Long items = em.createQuery(
                "SELECT COUNT(i) FROM Item i "
                    + "WHERE i.scopeId = :scope AND i.workstreamNumber = :ws", Long.class)
            .setParameter(P_SCOPE, scopeId)
            .setParameter("ws", workstreamNumber)
            .getSingleResult();
        return items != null && items > 0;
    }

    /** Insert and flush, so table constraints answer here rather than at commit. */
    @Transactional
    public Workstream insert(Workstream workstream) {
        workstream.born(clock.instant());
        em.persist(workstream);
        em.flush();
        return workstream;
    }

    /** Flush a change so the table's constraints answer here rather than at commit. */
    @Transactional
    public void flush() {
        em.flush();
    }

    /** Refresh a row so database-generated fields (timestamps, tokens) are visible. */
    @Transactional
    public void refresh(Workstream workstream) {
        em.refresh(workstream);
    }

    /**
     * The entity as its row stands under the lock this transaction holds.
     *
     * <p>A locking read takes the lock on the current row, but where this
     * transaction already holds the entity, the persistence context answers
     * the object it read earlier and not what the database found. A token
     * compared against that object is compared against a row that may have
     * moved since, and the write that follows overwrites the move (C11.1).
     * The refresh reads the locked row again; it would drop a change not yet
     * flushed, and every write of this service flushes in the call that
     * makes it.
     */
    private <T> T underLock(T entity) {
        em.refresh(entity);
        return entity;
    }
}
