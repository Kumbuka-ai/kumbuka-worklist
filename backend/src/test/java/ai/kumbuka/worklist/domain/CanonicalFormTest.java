/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.adapter.payload.SerialisationCustomizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The canonical form of a value (DEC-0060/C6) against the shared table of
 * canonical forms, row by row and byte for byte (REA-0026 D23). The table is
 * the copy in the test tree, {@code contract/canonical-forms.md}, copied
 * verbatim from the dispatch service at 5d46ad4 as {@code
 * contract/PROVENANCE.md} records; this class only reads it. Each row is a
 * case of its own, and none is left out.
 *
 * <p>An input that is one code span is the JSON form of the value, read by
 * the mapper the service sets up, as the wire reads it. An input written out
 * in words is the text of its code spans and of the code points it names, in
 * their order. An expectation in a code span is its UTF-8 bytes; one marked
 * {@code hex} is the bytes it lists.
 */
class CanonicalFormTest {

    private static final Pattern ONE_SPAN = Pattern.compile("^`([^`]*)`$");
    private static final Pattern WORDS = Pattern.compile("`([^`]*)`|U\\+([0-9A-F]{4,6})");

    @Test
    void the_copy_holds_the_26_rows_of_the_shared_table() throws IOException {
        assertThat(rows()).as("the table holds its 26 rows, numbered 1 to 26")
            .extracting(line -> line.split("\\|")[1].trim())
            .containsExactlyElementsOf(IntStream.rangeClosed(1, 26)
                .mapToObj(String::valueOf).toList());
    }

    /** Every row of the copy of the table, each a case of its own, none left out. */
    static Stream<Arguments> table() throws IOException {
        return rows().stream().map(line -> Arguments.of(line.split("\\|")[1].trim(), line));
    }

    @ParameterizedTest(name = "row {0}")
    @MethodSource("table")
    void each_row_of_the_shared_table_comes_out_byte_for_byte(String number, String line)
            throws IOException {
        ObjectMapper wire = new ObjectMapper();
        new SerialisationCustomizer().customize(wire);
        String[] cells = line.split("\\|");
        assertThat(cells).as("a row of five cells: %s", line).hasSize(6);
        String many = cells[3].trim();
        assertThat(many).as("many is ja or nein: %s", line).isIn("ja", "nein");
        Object input = input(wire, cells[4].trim());
        byte[] expected = expected(cells[5].trim());
        byte[] actual = CanonicalForm.of(cells[2].trim(), "ja".equals(many), input)
            .getBytes(StandardCharsets.UTF_8);
        assertThat(HexFormat.ofDelimiter(" ").formatHex(actual))
            .as("row %s: the canonical form the service makes, byte for byte", number)
            .isEqualTo(HexFormat.ofDelimiter(" ").formatHex(expected));
    }

    @Test
    void the_comparison_tells_a_form_that_differs() {
        byte[] row16 = expected("hex `22 c3 a9 22`");
        byte[] unnormalised = "\"e\u0301\"".getBytes(StandardCharsets.UTF_8);
        assertThat(java.util.Arrays.equals(row16, unnormalised))
            .as("RED STATE, observed: the text of row 16 as stored, without NFC, differs from "
                + "its row, so a form that skipped the normalisation would be reported")
            .isFalse();
        assertThat(java.util.Arrays.equals(row16,
                CanonicalForm.of("text", false, "e\u0301").getBytes(StandardCharsets.UTF_8)))
            .as("and the canonical form of the same text is its row")
            .isTrue();
    }

    /** The rows of the copy of the table, without its head. */
    private static List<String> rows() throws IOException {
        try (InputStream in = CanonicalFormTest.class.getClassLoader()
                .getResourceAsStream("contract/canonical-forms.md")) {
            assertThat(in).as("the copy of the table must be on the test classpath").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                .filter(line -> line.startsWith("| ") && Character.isDigit(line.charAt(2)))
                .toList();
        }
    }

    private static Object input(ObjectMapper wire, String cell) throws IOException {
        Matcher span = ONE_SPAN.matcher(cell);
        if (span.matches()) {
            return wire.readValue(span.group(1), Object.class);
        }
        StringBuilder text = new StringBuilder();
        Matcher words = WORDS.matcher(cell);
        while (words.find()) {
            if (words.group(1) != null) {
                text.append(words.group(1));
            } else {
                text.appendCodePoint(Integer.parseInt(words.group(2), 16));
            }
        }
        return text.toString();
    }

    private static byte[] expected(String cell) {
        if (cell.startsWith("hex ")) {
            Matcher span = ONE_SPAN.matcher(cell.substring(4).trim());
            assertThat(span.matches()).as("hex in one code span: %s", cell).isTrue();
            return HexFormat.ofDelimiter(" ").parseHex(span.group(1));
        }
        Matcher span = ONE_SPAN.matcher(cell);
        assertThat(span.matches()).as("an expectation in one code span: %s", cell).isTrue();
        return span.group(1).getBytes(StandardCharsets.UTF_8);
    }
}
