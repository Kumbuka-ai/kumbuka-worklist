/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.repository.SpentKeyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * How {@link IdempotencyService} treats a ledger row written without a caller
 * (by V25 or an image before V37), without a database: it speaks for its key
 * to every caller until it expires, and an expired one becomes the row of the
 * caller that spends the key next.
 *
 * <p>The ledger here is a list that answers as {@code SpentKeyRepository}
 * promises to: the caller's row first, then the row without a caller. The
 * same paths against PostgreSQL under the service role are
 * {@code IdempotencyLedgerAndExpiryIT}'s.
 */
class IdempotencyServiceTest {

    private static final UUID SCOPE = UUID.fromString("5a0e3b1c-7d2f-4e8a-9b6c-1d0e2f3a4b5c");
    private static final String KEY = "a key";
    private static final String CALL = "create";
    private static final String DIGEST = "sha256:first";

    private final SettableClock clock = new SettableClock();
    private final Ledger ledger = new Ledger();
    private final IdempotencyService service = new IdempotencyService();

    @BeforeEach
    void wire() {
        service.keys = ledger;
        service.clock = clock;
    }

    @Test
    void a_row_without_a_caller_answers_any_caller_with_its_object() {
        ledger.rows.add(row(null, 7, Duration.ofHours(1)));

        assertThat(service.firstAnswer(SCOPE, "someone", KEY, CALL, DIGEST)).contains(7L);
        assertThat(service.firstAnswer(SCOPE, "someone else", KEY, CALL, DIGEST)).contains(7L);
    }

    @Test
    void a_row_without_a_caller_refuses_other_arguments() {
        ledger.rows.add(row(null, 7, Duration.ofHours(1)));

        assertThatThrownBy(() -> service.firstAnswer(SCOPE, "someone", KEY, CALL, "sha256:other"))
            .isInstanceOfSatisfying(WorklistException.class, refused -> assertThat(refused.reason())
                .isEqualTo(WorklistException.Reason.IDEMPOTENCY_KEY_REUSED));
    }

    @Test
    void an_expired_row_without_a_caller_answers_nothing_and_becomes_the_callers() {
        ledger.rows.add(row(null, 7, Duration.ofHours(25)));

        assertThat(service.firstAnswer(SCOPE, "someone", KEY, CALL, DIGEST)).isEmpty();
        service.remember(SCOPE, "someone", KEY,
            new IdempotencyService.Spent(CALL, DIGEST, Selector.ITEM, 8));

        assertThat(ledger.rows).singleElement().satisfies(row -> {
            assertThat(row.callerDigest).isEqualTo(IdempotencyService.callerDigest("someone"));
            assertThat(row.producedNumber).isEqualTo(8);
        });
        assertThat(service.firstAnswer(SCOPE, "someone", KEY, CALL, DIGEST)).contains(8L);
        assertThat(service.firstAnswer(SCOPE, "someone else", KEY, CALL, DIGEST)).isEmpty();
    }

    @Test
    void the_callers_own_row_is_written_over_before_a_row_without_a_caller() {
        ledger.rows.add(row(null, 7, Duration.ofHours(30)));
        ledger.rows.add(row(IdempotencyService.callerDigest("someone"), 5, Duration.ofHours(26)));

        service.remember(SCOPE, "someone", KEY,
            new IdempotencyService.Spent(CALL, DIGEST, Selector.ITEM, 9));

        assertThat(ledger.rows).extracting(row -> row.producedNumber).containsExactlyInAnyOrder(7L, 9L);
    }

    @Test
    void a_standing_row_without_a_caller_answers_where_the_callers_own_has_expired() {
        ledger.rows.add(row(IdempotencyService.callerDigest("someone"), 5, Duration.ofHours(26)));
        ledger.rows.add(row(null, 7, Duration.ofHours(1)));

        assertThat(service.firstAnswer(SCOPE, "someone", KEY, CALL, DIGEST)).contains(7L);
    }

    private SpentKey row(String caller, long number, Duration age) {
        SpentKey row = new SpentKey();
        row.scopeId = SCOPE;
        row.callerDigest = caller;
        row.key = KEY;
        row.callName = CALL;
        row.argumentDigest = DIGEST;
        row.producedView = Selector.ITEM;
        row.producedNumber = number;
        row.firstSeenAt = clock.instant().minus(age);
        return row;
    }

    /** The ledger as a list, every object it names standing. */
    private static final class Ledger extends SpentKeyRepository {

        final List<SpentKey> rows = new ArrayList<>();

        @Override
        public void lockKeyUse(UUID scopeId, String callerDigest, String key) {
            // One thread: nothing to wait for.
        }

        @Override
        public List<SpentKey> byKey(UUID scopeId, String callerDigest, String key) {
            return rows.stream()
                .filter(row -> row.scopeId.equals(scopeId) && row.key.equals(key))
                .filter(row -> row.callerDigest == null || row.callerDigest.equals(callerDigest))
                .sorted(Comparator.comparing(row -> row.callerDigest == null))
                .toList();
        }

        @Override
        public void insert(SpentKey row) {
            rows.add(Objects.requireNonNull(row));
        }

        @Override
        public void flush() {
            // The rows are the objects the service wrote.
        }

        @Override
        public boolean stands(UUID scopeId, String view, long number) {
            return true;
        }
    }
}
