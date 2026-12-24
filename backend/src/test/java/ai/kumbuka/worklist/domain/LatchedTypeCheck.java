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
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.jspecify.annotations.Nullable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A test double of the type check that overrides only the form of {@code
 * definitionRefusals} that takes the version alone, as a check written before
 * the scope and the type were told does: it counts, at every call, the
 * versions of the type the database holds committed, and holds the first call
 * of a round on a latch until the test releases it.
 *
 * <p>An alternative without a priority, enabled by the profile of {@link
 * DefinitionUnderLockIT}. It answers the community default's refusals.
 */
@Alternative
@ApplicationScoped
public class LatchedTypeCheck implements ControlFieldTypeCheck {

    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);

    @Inject EntityManager em;

    private final ControlFieldTypeCheck community = new CommunityControlFieldTypeCheck();
    private final List<Integer> committedSeen = new CopyOnWriteArrayList<>();
    private volatile @Nullable UUID scope;
    private volatile @Nullable String type;
    private volatile CountDownLatch entered = new CountDownLatch(1);
    private volatile CountDownLatch released = new CountDownLatch(1);
    private volatile int holder;

    @Override
    public List<FieldRefusal> refusals(DeclaredVersion version, List<FieldContract> contract,
                                       Map<String, Object> values) {
        return community.refusals(version, contract, values);
    }

    @Override
    public CheckedField checked(DeclaredVersion version, ControlField field, Object value) {
        return community.checked(version, field, value);
    }

    @Override
    public List<DefinitionRefusal> definitionRefusals(SchemaDraft version) {
        committedSeen.add(committedVersions());
        if (entered.getCount() > 0) {
            holder = ((Number) em.createNativeQuery("SELECT pg_backend_pid()")
                .getSingleResult()).intValue();
            entered.countDown();
            try {
                if (!released.await(60, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("the latch of the first check was not released");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        return community.definitionRefusals(version);
    }

    /** Starts a round for the type given: the next call is held. */
    void start(UUID scopeId, String typeName) {
        scope = scopeId;
        type = typeName;
        committedSeen.clear();
        entered = new CountDownLatch(1);
        released = new CountDownLatch(1);
    }

    /** Waits until the first call of the round holds, and answers its database session. */
    int awaitFirst() throws InterruptedException {
        if (!entered.await(60, TimeUnit.SECONDS)) {
            throw new AssertionError("the first define never asked the type check");
        }
        return holder;
    }

    /** Lets the first call of the round go on. */
    void release() {
        released.countDown();
    }

    /** Per call of the round, in the order called, the versions of the type committed then. */
    List<Integer> committedSeen() {
        return List.copyOf(committedSeen);
    }

    /** The versions of the type the database holds committed, read on a connection of its own. */
    private int committedVersions() {
        UUID scopeId = scope;
        String typeName = type;
        if (scopeId == null || typeName == null) {
            return -1;
        }
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement("SELECT count(*) "
                    + "FROM worklist.type_schema_version v "
                    + "JOIN worklist.item_type t ON t.id = v.item_type_id "
                    + "WHERE v.scope_id = ? AND t.name = ?")) {
                st.setObject(1, scopeId);
                st.setString(2, typeName);
                try (ResultSet rs = st.executeQuery()) {
                    rs.next();
                    int count = rs.getInt(1);
                    c.rollback();
                    return count;
                }
            }
        } catch (SQLException unreadable) {
            throw new IllegalStateException(unreadable);
        }
    }
}
