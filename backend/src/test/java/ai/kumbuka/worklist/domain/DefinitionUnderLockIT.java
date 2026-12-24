/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.arc.Arc;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
 * The type check of {@code define} is asked under the lock of the row of the
 * item type (REA-0019 D19): a check that compares earlier versions of the type
 * sees every version committed before it, and two defines of one type at once
 * cannot pass each other in the check.
 *
 * <p>The double {@link LatchedTypeCheck} overrides only the form of the check
 * that takes the version alone, so the case holds as well that such a check is
 * still asked. It holds the check of the first define on a latch while a
 * second define of the same type runs on a thread of its own, and counts at
 * each call the versions of the type the database holds committed. The first
 * is released once the second is seen waiting on the session of the first
 * ({@link LockWaits}) or has ended.
 *
 * <p>Runs against a real PostgreSQL under the runtime role with the tenant
 * bound. The red state is the service that asks the check before it takes the
 * lock: the check of the second define runs while the first is held, before
 * the first committed, and sees no version.
 */
@QuarkusTest
@TestProfile(DefinitionUnderLockIT.Latched.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class DefinitionUnderLockIT {

    private static final String TYPE = "latched";

    /** The profile that enables the latched type check in place of the community default. */
    public static class Latched implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(LatchedTypeCheck.class);
        }
    }

    @Inject ItemTypeService types;
    @Inject LatchedTypeCheck check;

    private UUID scope;

    @BeforeEach
    void aScopeWithTheTypeDeclared() {
        scope = UUID.randomUUID();
        types.declare(scope, TYPE, Acting.managingSchemas());
    }

    @Test
    void the_check_of_a_second_define_runs_after_the_first_committed_and_sees_its_version()
            throws Exception {
        check.start(scope, TYPE);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<Object> first = threads.submit(() -> onItsOwnThread(this::defined));
            int holder = check.awaitFirst();
            Future<Object> second = threads.submit(() -> onItsOwnThread(this::defined));
            boolean waited = LockWaits.waitsOn(holder, second);
            check.release();
            Object firstAnswer = first.get(30, TimeUnit.SECONDS);
            Object secondAnswer = second.get(30, TimeUnit.SECONDS);

            assertThat(check.committedSeen())
                .as("the check of the first define saw no version, that of the second the "
                    + "version the first committed: it was asked only after the first committed")
                .containsExactly(0, 1);
            assertThat(waited).as("the second define waited on the lock the first held while "
                    + "its check was held")
                .isTrue();
            assertThat(List.of(firstAnswer, secondAnswer))
                .as("the two defines took numbers 1 and 2, in the order they took the lock")
                .containsExactly(1, 2);
        } finally {
            check.release();
            threads.shutdownNow();
        }
    }

    private Object defined() {
        Map<String, Object> answer = types.define(scope, TYPE,
            Schemas.version(Schemas.optional("note", "text")), Set.of(),
            Acting.managingSchemas()).answer();
        return ((Number) answer.get("version")).intValue();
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
}
