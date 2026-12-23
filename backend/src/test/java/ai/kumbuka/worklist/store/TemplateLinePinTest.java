/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The copies of foreign migrations this test tree reads are byte for byte the
 * files they copy: each file's git blob hash, computed here from its bytes,
 * is the hash of the file in its repository at the named commit, written down
 * as a literal.
 *
 * <ul>
 *   <li>The store line {@code backend/src/main/resources/db/store} of
 *       Kumbuka-ai/kumbuka-dispatch at e0788ffeffb013953e7708c1d8a28a22c3c86751,
 *       read by {@link StoreLineParityIT};</li>
 *   <li>V4 and V14 of {@code backend/src/main/resources/db/migration} of this
 *       repository at 7928de6cf7df59c33b970c89e103a127cdd2e9a5, the previous
 *       line, read by {@link AttributeMappingTest}.</li>
 * </ul>
 *
 * <p>A changed copy, a missing one or an extra file of any name in either
 * directory or in any of its subdirectories fails: Flyway searches a location
 * with its subdirectories, so a file there would be applied. A file is named
 * by its path relative to the pinned directory, with {@code /} as separator.
 */
class TemplateLinePinTest {

    private static final Map<String, String> DISPATCH_STORE = new LinkedHashMap<>();
    private static final Map<String, String> PREVIOUS_LINE = new LinkedHashMap<>();

    static {
        DISPATCH_STORE.put("V1__definition_and_runtime_control.sql",
            "3f3e242bb4128dbd706ba7f85ffad81defed1f87");
        DISPATCH_STORE.put("V2__free_fields_content_and_draft_workspace.sql",
            "ecc56a81abb92f581c864f0a0e96b1c316e3b152");
        DISPATCH_STORE.put("V3__control_fields.sql", "c8662d9b1885d9597b8359a6f679dd6d193448e7");
        DISPATCH_STORE.put("V4__assessment_and_stock.sql",
            "8f6b44e14f1206d99a1fb94cdccf7b8b3bce2767");
        DISPATCH_STORE.put("V5__elicitation.sql", "4f5704a1b08dbab965d3736bc225af87ca9d7a25");
        DISPATCH_STORE.put("V6__draft_token_and_idempotency_digest.sql",
            "46da7b98ecf966b583e07859fb46de9596aece43");
        DISPATCH_STORE.put("V7__creation_time_and_listing_keys.sql",
            "c468dfecad7d46beb6a6429d003b04e4789a694a");
        DISPATCH_STORE.put("V8__appendix.sql", "8a014952289c5ba2fd5bc5ed78e1733879e39765");
        DISPATCH_STORE.put("V9__reference_field_and_due_date.sql",
            "f6d1bc4f4c47407ea24a0568942ec237a1a9da49");
        DISPATCH_STORE.put("V10__lists_secret_ref_and_activation.sql",
            "d30d06badd3d4f0c9d5ea8680ed2681eb1013fa5");
        DISPATCH_STORE.put("V11__records_structure.sql", "3d6126e78b444aa03cafc6d4d57227b4a5ec99e8");
        DISPATCH_STORE.put("V12__take_up_refused.sql", "f0c90e6292d0e90c8d3ba0bc8297a60339b32feb");
        DISPATCH_STORE.put("V13__member_keyed_parent_uniqueness.sql",
            "38e1307af9af07e2c8266cefd7793acd0a9f0c2f");

        PREVIOUS_LINE.put("V4__item_domain.sql", "acc6fea74d13085f5ee46fcc6da0670c2ae3d3e1");
        PREVIOUS_LINE.put("V14__attribute_type_text_list.sql",
            "b6eec7d5336ecd05fe935400861504ca625b87b6");
    }

    @Test
    void the_copy_of_the_dispatch_store_line_is_the_line_at_its_commit() throws Exception {
        assertPinned("store-parity/dispatch-store/", DISPATCH_STORE);
    }

    @Test
    void the_copy_of_the_previous_attribute_migrations_is_the_line_at_its_commit()
            throws Exception {
        assertPinned(OldAttributeLine.RESOURCES, PREVIOUS_LINE);
    }

    /** The red probe: a file of another ending beside the pinned ones fails the pin. */
    @Test
    void an_extra_file_of_any_ending_fails_the_pin(@TempDir Path directory) throws Exception {
        byte[] content = "SELECT 1;\n".getBytes(StandardCharsets.UTF_8);
        Files.write(directory.resolve("V1__one.sql"), content);
        Files.writeString(directory.resolve("extra.txt"), "planted\n");
        Map<String, String> pins = Map.of("V1__one.sql", blobHash(content));

        assertThatThrownBy(() -> assertPinned(directory, pins))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("extra.txt");
    }

    /**
     * The red probe for subdirectories: a file in a subdirectory with the name
     * and the content of a pinned one fails the pin, named by its relative path.
     */
    @Test
    void a_file_in_a_subdirectory_fails_the_pin(@TempDir Path directory) throws Exception {
        byte[] content = "SELECT 1;\n".getBytes(StandardCharsets.UTF_8);
        Files.write(directory.resolve("V1__one.sql"), content);
        Files.createDirectory(directory.resolve("more"));
        Files.write(directory.resolve("more").resolve("V1__one.sql"), content);
        Map<String, String> pins = Map.of("V1__one.sql", blobHash(content));

        assertThatThrownBy(() -> assertPinned(directory, pins))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("more/V1__one.sql");
    }

    @Test
    void the_blob_hash_is_the_one_git_computes() throws Exception {
        // git hash-object of a file holding "hello\n".
        assertThat(blobHash("hello\n".getBytes(StandardCharsets.UTF_8)))
            .isEqualTo("ce013625030ba8dba906f756967f9e9ca394464a");
    }

    private static void assertPinned(String directory, Map<String, String> pins)
            throws IOException, NoSuchAlgorithmException {
        URL url = TemplateLinePinTest.class.getClassLoader().getResource(directory);
        assertThat(url).as("the directory %s on the test class path", directory).isNotNull();
        assertPinned(Path.of(URI.create(url.toString())), pins);
    }

    /**
     * Every regular file of the directory and its subdirectories, whatever its
     * ending, keyed by its path relative to the directory, against the pins.
     */
    private static void assertPinned(Path directory, Map<String, String> pins)
            throws IOException, NoSuchAlgorithmException {
        Map<String, String> found = new LinkedHashMap<>();
        for (Path file : files(directory)) {
            found.put(relativeName(directory, file), blobHash(Files.readAllBytes(file)));
        }
        assertThat(found)
            .as("the files under %s and their git blob hashes", directory)
            .containsExactlyInAnyOrderEntriesOf(pins);
    }

    private static List<Path> files(Path directory) throws IOException {
        try (var files = Files.walk(directory)) {
            return files.filter(Files::isRegularFile).sorted().toList();
        }
    }

    private static String relativeName(Path directory, Path file) {
        return StreamSupport.stream(directory.relativize(file).spliterator(), false)
            .map(Path::toString)
            .collect(Collectors.joining("/"));
    }

    /** The git blob hash: SHA-1 over {@code "blob <length>\0"} and the bytes. */
    static String blobHash(byte[] content) throws NoSuchAlgorithmException {
        MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
        sha1.update(("blob " + content.length + "\0").getBytes(StandardCharsets.US_ASCII));
        sha1.update(content);
        return HexFormat.of().formatHex(sha1.digest());
    }
}
