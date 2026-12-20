/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.repository.SpentKeyRepository;
import ai.kumbuka.worklist.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * The idempotency of a call that creates (C10.4).
 *
 * <p>A call under a key asks {@link #firstAnswer} before it does anything, and
 * {@link #remember}s what it produced after. A repeat with the same call and
 * the same arguments is answered with the object the first call produced,
 * while that object stands; a repeat that cannot be answered so -- another
 * call, other arguments, or the object is gone -- is refused with
 * {@code IDEMPOTENCY_KEY_REUSED}. In no case is the call carried out a second
 * time: an object that is gone is not made again (decision 204.29 on O-10).
 *
 * <p>The arguments arrive as a digest the surface computed from the call, so
 * that this class knows nothing of how a call is spelled.
 *
 * <p>A key belongs to the caller that sent it: two callers who choose the same
 * key never collide on it. The ledger tells them apart by a digest of the
 * calling subject, which names neither (V37). A row written before V37
 * carries no caller; it speaks for its key to every caller in its scope until
 * it expires, as V25 kept it.
 */
@ApplicationScoped
@TenantBound
public class IdempotencyService {

    /**
     * What the lock of a row without a caller is taken under. No digest is
     * empty, so it is no caller's.
     */
    private static final String WITHOUT_CALLER = "";

    @Inject SpentKeyRepository keys;
    @Inject Clock clock;

    /**
     * The number of the object a repeat of this call answers with, where the
     * calling subject spent the key on it within the last 24 hours; empty
     * where the key is new to this caller here or its row has expired.
     *
     * <p>Takes the key's lock first and holds it to the end of the caller's
     * transaction, so that two overlapping calls under one key are decided one
     * after the other; then the lock of the key's row without a caller, so
     * that two callers who both find that row expired do not both write over
     * it. The order is the same for every caller, so no two wait on each other.
     *
     * @throws WorklistException {@code IDEMPOTENCY_KEY_REUSED} where the key
     *                           was spent on another call or other arguments,
     *                           or the object it produced no longer stands
     */
    @Transactional
    public Optional<Long> firstAnswer(UUID scopeId, String subject, String key, String call,
                                      String digest) {
        String caller = callerDigest(subject);
        keys.lockKeyUse(scopeId, caller, key);
        keys.lockKeyUse(scopeId, WITHOUT_CALLER, key);
        Optional<SpentKey> held = keys.byKey(scopeId, caller, key).stream()
            .filter(row -> row.standsAt(now()))
            .findFirst();
        if (held.isEmpty()) {
            return Optional.empty();
        }
        SpentKey spent = held.get();
        if (!spent.records(call, digest)
                || !keys.stands(scopeId, spent.producedView, spent.producedNumber)) {
            throw new WorklistException(WorklistException.Reason.IDEMPOTENCY_KEY_REUSED);
        }
        return Optional.of(spent.producedNumber);
    }

    /**
     * Spends the calling subject's key on this call: what it produced, in which
     * view. An expired row of the same caller and key is written over; where
     * the caller has none, an expired row of the key without a caller is, and
     * becomes the caller's.
     */
    @Transactional
    public void remember(UUID scopeId, String subject, String key, Spent call) {
        String caller = callerDigest(subject);
        Optional<SpentKey> held = keys.byKey(scopeId, caller, key).stream().findFirst();
        SpentKey row = held.orElseGet(SpentKey::new);
        row.scopeId = scopeId;
        row.callerDigest = caller;
        row.key = key;
        row.callName = call.name();
        row.argumentDigest = call.digest();
        row.producedView = call.view();
        row.producedNumber = call.produced();
        row.firstSeenAt = now();
        if (held.isPresent()) {
            keys.flush();
        } else {
            keys.insert(row);
        }
    }

    /**
     * One call a key was spent on.
     *
     * @param name     the call, as the declaration names it
     * @param digest   the digest of its arguments
     * @param view     the view of what it produced
     * @param produced the number of what it produced, its address in the view
     */
    public record Spent(String name, String digest, String view, long produced) {
    }

    /** The SHA-256 of the calling subject, in hexadecimal: whose key a row is. */
    static String callerDigest(String subject) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(subject.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException absent) {
            // Every Java platform is required to provide SHA-256.
            throw new IllegalStateException(absent);
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
