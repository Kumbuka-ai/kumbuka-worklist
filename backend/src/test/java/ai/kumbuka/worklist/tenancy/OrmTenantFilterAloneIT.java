/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import ai.kumbuka.worklist.domain.Acting;
import ai.kumbuka.worklist.domain.Item;
import ai.kumbuka.worklist.domain.ItemService;
import ai.kumbuka.worklist.domain.Pages;
import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.VocabularyRegistry;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The ORM filter, the first of the two layers that isolate a tenant here,
 * observed doing its work alone: row-level security is switched off for the
 * length of one assertion, and a read through the domain still sees only the
 * bound tenant's rows, while raw SQL, which the ORM never rewrote, sees both.
 *
 * <p>The second layer, the policy, and the lock it closes on a session without
 * a binding, are measured by the conformance kit on every tenant-bound table
 * (isolation.RowLevelSecurityProbe, isolation.FailClosedProbe). The ORM filter
 * is this service's construction and not a rule of the contract, so it is held
 * here, where the service relies on it.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class OrmTenantFilterAloneIT {

    /** The scope the probe items sit in. Any uuid; fixed for legibility. */
    static final UUID SCOPE = UUID.fromString(SubstrateDatabaseResource.SCOPE_ID);

    private static final String TABLE = "worklist.item";

    /**
     * A fresh pair of tenants per test method — the tests share one database,
     * and a count under a fixed tenant would include whatever an earlier test
     * planted there.
     */
    private UUID tenantA;
    private UUID tenantB;

    @BeforeEach
    void freshTenants() {
        tenantA = UUID.randomUUID();
        tenantB = UUID.randomUUID();
    }

    @Inject ItemService items;
    @Inject ai.kumbuka.worklist.domain.SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject TenantContext tenantContext;

    /**
     * Layer 1 alone: the ORM filter, with the database policy switched off.
     *
     * <p>Hibernate rewrites every statement it routes with the tenant
     * predicate. That holds without any help from the database, and this is
     * where it is seen holding: row-level security is disabled for the length
     * of the assertion, so nothing but the filter is left to do the work.
     */
    @Test
    void the_orm_filter_isolates_on_its_own_when_the_policy_is_off() throws Exception {
        plantOneItemPerTenant();

        try (Connection owner = Db.asMigrator()) {
            try {
                Db.exec(owner, "ALTER TABLE " + TABLE + " DISABLE ROW LEVEL SECURITY");
                owner.commit();

                try (AutoCloseable ignored = tenantContext.bind(tenantA)) {
                    // The answer carries no tenant — the axis is never a field
                    // a caller reads. The titles carry it instead, which is
                    // why plantOneItemPerTenant writes them that way: with the
                    // policy off, a row of tenant B would appear here, and its
                    // title would say so.
                    var rows = Pages.all(SCOPE, Selector.ITEM, items::query);
                    assertThat(rows)
                        .as("with the policy disabled, the ORM filter is the only thing "
                            + "scoping this read — and it must still scope it")
                        .isNotEmpty()
                        .allSatisfy(item -> assertThat(String.valueOf(item.get("title")))
                            .endsWith(tenantA.toString()));
                }

                // The other side of the same observation: raw SQL, which the
                // ORM never rewrote, now sees both tenants. That is precisely
                // the gap layer 2 exists to close, and it is visible here.
                try (Connection c = Db.asService()) {
                    Db.bindTenant(c, tenantA);
                    assertThat(Db.countItemsTitled(c, titleB()))
                        .as("RED STATE, observed: with row-level security off, raw SQL "
                            + "under tenant A reads tenant B's row too. The ORM filter "
                            + "cannot reach a statement it did not build, which is the "
                            + "whole reason for a second layer")
                        .isEqualTo(1);
                }
            } finally {
                Db.exec(owner, "ALTER TABLE " + TABLE + " ENABLE ROW LEVEL SECURITY");
                owner.commit();
            }
        }
    }

    /**
     * One item per tenant, written through the ORM so both layers are on the
     * path.
     *
     * <p>The titles carry the tenant id: the case reads with row-level
     * security switched OFF, where raw SQL sees the whole table, and fixed
     * titles would make its count depend on what an earlier run planted.
     */
    private void plantOneItemPerTenant() throws Exception {
        try (AutoCloseable ignored = tenantContext.bind(tenantA)) {
            itemView();
            items.create(SCOPE,
                    Acting.creating("probe-subject"), java.util.Map.of("title", titleA(), "status", status()));
        }
        try (AutoCloseable ignored = tenantContext.bind(tenantB)) {
            itemView();
            items.create(SCOPE,
                    Acting.creating("probe-subject"), java.util.Map.of("title", titleB(), "status", status()));
        }
    }

    /**
     * The item view, declared under the tenant currently bound.
     *
     * <p>Inside the binding and not once for the class, for the same reason the
     * status is: a selector is tenant-scoped like everything else here, so each
     * tenant declares its own and neither can see the other's. Declaring is
     * idempotent, so a second call under the same tenant costs one query.
     */
    private void itemView() {
        selectors.open(SCOPE, ai.kumbuka.worklist.domain.Selector.ITEM);
    }

    /**
     * A status declared under the tenant currently bound.
     *
     * <p>An item carries a mandatory reference to a declared status, so each
     * tenant declares its own before it holds an item. That is not fixture
     * overhead this probe works around: a status is a value the SCOPE declared
     * rather than a literal this service knows, and a vocabulary is
     * tenant-scoped like everything else here — so a status planted under one
     * tenant is invisible to the other, which is the very isolation under
     * test.
     */
    private String status() {
        return vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false).name;
    }

    private String titleA() {
        return "layers-a-" + tenantA;
    }

    private String titleB() {
        return "layers-b-" + tenantB;
    }
}
