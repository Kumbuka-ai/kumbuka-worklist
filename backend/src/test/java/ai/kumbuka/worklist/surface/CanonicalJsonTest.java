/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The canonical text of the declaration and its version (C5.3), as this
 * service computes them with its copy of the canonical source.
 *
 * <p>The expected texts are written out here, in the form RFC 8785 gives
 * them, and never produced by the class under test.
 */
class CanonicalJsonTest {

    @Test
    void members_are_ordered_by_name_and_written_without_whitespace() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("b", 1);
        value.put("a", Arrays.asList(true, null, "x", 2.5));
        assertThat(CanonicalJson.write(value)).isEqualTo("{\"a\":[true,null,\"x\",2.5],\"b\":1}");
    }

    @Test
    void the_version_is_the_sha256_of_the_canonical_text_whatever_the_order_of_writing()
            throws Exception {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("service", "worklist");
        first.put("calls", List.of("worklist_read"));
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("calls", List.of("worklist_read"));
        second.put("service", "worklist");

        String expected = "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest("{\"calls\":[\"worklist_read\"],\"service\":\"worklist\"}"
                .getBytes(StandardCharsets.UTF_8)));
        assertThat(CanonicalJson.version(first)).isEqualTo(expected);
        assertThat(CanonicalJson.version(second)).isEqualTo(expected);
    }

    @Test
    void a_value_no_json_document_holds_is_refused_by_where_it_stands() {
        assertThatThrownBy(() -> CanonicalJson.write(Map.of("calls", List.of(new Object()))))
            .as("RED STATE, observed: a member of another kind is refused, not written as "
                + "its toString")
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("the value.calls[0] is a Object");
        assertThatThrownBy(() -> CanonicalJson.write(Map.of(1, "x")))
            .as("RED STATE, observed: a key that is no text is refused")
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("has a key that is no text");
        assertThatThrownBy(() -> CanonicalJson.write(List.of(Double.NaN)))
            .as("RED STATE, observed: a number that is not finite is refused")
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("is not a finite number");
        assertThatThrownBy(() -> CanonicalJson.write(Map.of("x", Float.POSITIVE_INFINITY)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("the value.x is not a finite number");
    }
}
