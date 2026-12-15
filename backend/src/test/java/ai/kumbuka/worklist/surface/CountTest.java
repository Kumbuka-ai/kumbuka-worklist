/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** A count, as a log line carries it, is the number of members of a collection. */
class CountTest {

    @Test
    void a_count_is_written_as_the_number_of_members() {
        assertThat(Count.of(List.of("a", "b", "c"))).hasToString("3");
        assertThat(Count.of(Set.of())).hasToString("0");
    }
}
