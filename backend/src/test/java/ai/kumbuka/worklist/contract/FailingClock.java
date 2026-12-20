/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.contract;

import io.quarkus.test.junit.QuarkusTestProfile;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Set;

/**
 * A clock a test can make fail: while armed, every read of the instant
 * throws, as a part of the service that nobody foresaw failing would.
 *
 * <p>An alternative to the producer of {@code ServiceClock}, enabled only by
 * {@link Profile}; disarmed it reads the system clock.
 */
@Alternative
@Singleton
public class FailingClock extends Clock {

    private volatile boolean armed;

    /** Makes every later read of the instant fail, until {@link #disarm}. */
    public void arm() {
        armed = true;
    }

    /** Reads the system clock again. */
    public void disarm() {
        armed = false;
    }

    @Override
    public Instant instant() {
        if (armed) {
            throw new IllegalStateException("the clock is armed to fail");
        }
        return Clock.systemUTC().instant();
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        throw new UnsupportedOperationException("the service reads UTC only");
    }

    /** The profile that hands the service this clock in place of the system clock. */
    public static class Profile implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(FailingClock.class);
        }
    }
}
