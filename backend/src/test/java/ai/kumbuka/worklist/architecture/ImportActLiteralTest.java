/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.architecture;

import ai.kumbuka.worklist.domain.ItemAct;
import ai.kumbuka.worklist.domain.ItemTypeAct;
import ai.kumbuka.worklist.domain.Provenance;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No production code can write the act kind or the path {@code import}.
 *
 * <p>Since V8 the store admits both on {@code item_act} and {@code
 * item_type_act}; the copy script of the cut-over writes them, and no call
 * may. A call writes a kind and a path as the wire name of an enumeration
 * constant ({@code ItemAct.Kind}, {@code ItemTypeAct.Kind}, {@code
 * Provenance.Path}) or, where somebody bypasses those, as a string literal.
 * This guard reads both:
 *
 * <ul>
 *   <li>none of the three enumerations has a constant whose wire name is
 *       {@code import};</li>
 *   <li>no main source holds the string literal {@code "import"}, in any
 *       case, outside comments.</li>
 * </ul>
 *
 * <p>Runs as a plain unit test: it reads main sources, comments stripped, and
 * needs no database.
 */
class ImportActLiteralTest {

    /** A string literal whose content is the word import, in any case. */
    private static final Pattern LITERAL = Pattern.compile("\"import\"", Pattern.CASE_INSENSITIVE);

    @Test
    void no_enumeration_of_an_act_or_its_path_names_import() {
        assertThat(Arrays.stream(ItemAct.Kind.values()).map(ItemAct.Kind::token).toList())
            .as("the kinds a call writes on an item")
            .containsExactly("submit", "intake", "update", "retype");
        assertThat(Arrays.stream(ItemTypeAct.Kind.values()).map(ItemTypeAct.Kind::wireName)
                .toList())
            .as("the kinds a call writes on a schema")
            .containsExactly("declare", "define", "activate");
        assertThat(Arrays.stream(Provenance.Path.values()).map(Provenance.Path::wireName)
                .toList())
            .as("the paths a call comes by")
            .containsExactly("interface", "console");
    }

    @Test
    void no_main_source_holds_the_literal_import() {
        Path root = SourceTree.root("main");
        List<String> offences = new ArrayList<>();
        for (Path file : SourceTree.files(root)) {
            String where = root.relativize(file).toString().replace('\\', '/');
            offences.addAll(offences(where, SourceTree.code(file)));
        }
        assertThat(offences)
            .as("the act kind and the path import are written by the copy script of the "
                + "cut-over alone; no call may write them, so no main source names them")
            .isEmpty();
    }

    /**
     * The red state, observed on every build: a planted act written with the
     * literal is reported, in any case, and the word in a comment or inside a
     * longer literal is not.
     */
    @Test
    void a_literal_import_is_reported_and_a_comment_is_not() {
        assertThat(offences("domain/ImportedAct.java", SourceTree.code("""
                class ImportedAct {
                    void write(ItemAct act) {
                        act.kind = "import";
                        act.path = "IMPORT";
                    }
                }
                """)))
            .as("RED STATE, observed: both literals are reported")
            .hasSize(2);
        assertThat(offences("domain/Quiet.java", SourceTree.code("""
                // "import" in a comment names nothing.
                class Quiet {
                    String word = "imported";
                }
                """)))
            .as("a comment and a longer literal are no offence")
            .isEmpty();
    }

    private static List<String> offences(String where, String code) {
        List<String> found = new ArrayList<>();
        Matcher m = LITERAL.matcher(code);
        while (m.find()) {
            found.add(where + " holds the literal " + m.group());
        }
        return found;
    }
}
