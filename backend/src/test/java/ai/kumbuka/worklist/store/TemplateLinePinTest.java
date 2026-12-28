/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import ai.kumbuka.worklist.tenancy.CutoverStock;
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
 *       line, read by {@link AttributeMappingTest};</li>
 *   <li>all 35 files V1 to V35 of the same directory at the tag v0.16.0 (the
 *       same commit), the line production carries, applied by the cut-over
 *       probes of the package {@code tenancy} ({@link CutoverStock}).</li>
 * </ul>
 *
 * <p>A changed copy, a missing one or an extra file of any name in any of these
 * directories or in any of their subdirectories fails: Flyway searches a location
 * with its subdirectories, so a file there would be applied. A file is named
 * by its path relative to the pinned directory, with {@code /} as separator.
 */
class TemplateLinePinTest {

    private static final Map<String, String> DISPATCH_STORE = new LinkedHashMap<>();
    private static final Map<String, String> PREVIOUS_LINE = new LinkedHashMap<>();
    private static final Map<String, String> LEGACY_LINE = new LinkedHashMap<>();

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

        LEGACY_LINE.put("V1__init.sql",
            "39305bc02dbfaf0b82bdb84b37240563098d54d2");
        LEGACY_LINE.put("V2__service_role.sql",
            "b081314e6d58a4e449169939b2da0bccdf42d542");
        LEGACY_LINE.put("V3__tenancy_rls.sql",
            "761ca11460a86c4253906957c32e52d1610467c1");
        LEGACY_LINE.put("V4__item_domain.sql",
            "acc6fea74d13085f5ee46fcc6da0670c2ae3d3e1");
        LEGACY_LINE.put("V5__planning_layer.sql",
            "b8af645eb600f3e89494845d15304c606f4aea01");
        LEGACY_LINE.put("V6__selector_is_the_view.sql",
            "affd38b163c700030e2d5222ea6f22ccedd456a9");
        LEGACY_LINE.put("V7__address_mandatory_text_caps.sql",
            "39acfab0d7d26263d51fb7ab5e6449f626bfc29f");
        LEGACY_LINE.put("V8__workstream.sql",
            "da9a718f179d54af5ab8ae89594b257743ff4c55");
        LEGACY_LINE.put("V9__workstream_membership.sql",
            "02d4d6b528ef89f667381de0618513992abd4e5c");
        LEGACY_LINE.put("V10__workstream_not_null.sql",
            "8590dd8f7117ad49b83f4fc4f5530f52367017a3");
        LEGACY_LINE.put("V11__milestone_uniqueness_per_workstream.sql",
            "5f4c8b87a500e4927524d3ca970ba49c6cadba17");
        LEGACY_LINE.put("V12__milestone_workstream_decoupling.sql",
            "b66a44bf88bc532875f1cd20e405acaba32d6892");
        LEGACY_LINE.put("V13__milestone_workstream_id_nullable.sql",
            "a6dbf5b1c69fb0a9fc162031dd27d4ccc6f8d5c4");
        LEGACY_LINE.put("V14__attribute_type_text_list.sql",
            "b6eec7d5336ecd05fe935400861504ca625b87b6");
        LEGACY_LINE.put("V15__number_space_backfill.sql",
            "ba7b534f74932c38fc792b8b74bed4c9cbae412f");
        LEGACY_LINE.put("V16__iteration_title.sql",
            "50deaa11b315c21cfd7fc37b154e475f575324ac");
        LEGACY_LINE.put("V17__drop_milestone_workstream.sql",
            "016896ad0983ea2f86d0b40122eb7947670db210");
        LEGACY_LINE.put("V18__adr0042_expand_number_and_surrogate_keys.sql",
            "f60163a40cf793dc942aac2c9b4595b99d9cedf2");
        LEGACY_LINE.put("V19__adr0042_switch_to_number_and_surrogate_keys.sql",
            "d6d657833c648302ec905f06e977b4fc76ebbf79");
        LEGACY_LINE.put("V20__adr0042_contract_drop_uuid_references.sql",
            "eabc6b274e1ca1091bc588fde698cd2de491f478");
        LEGACY_LINE.put("V21__page_order_indexes.sql",
            "81ff13e9b731e7564a122c02f79f8e3365afc484");
        LEGACY_LINE.put("V22__rank_order_indexes.sql",
            "1534bc27922e20421748caba586843589d4f592a");
        LEGACY_LINE.put("V23__foreign_key_names_after_target.sql",
            "5dd9905873f79b3a41373fa58ce4c4a6a2f357f5");
        LEGACY_LINE.put("V24__number_space_keyed_by_view.sql",
            "057c23d842773301b8a17613825f9f162b1bbb10");
        LEGACY_LINE.put("V25__idempotency_key.sql",
            "e93c9628a12d5965aba6e645c649c4c158255379");
        LEGACY_LINE.put("V26__item_tag.sql",
            "9a869647f94e8f90e29ba68214ae48634cc2f7e9");
        LEGACY_LINE.put("V27__item_property_core_and_duplicate_target.sql",
            "87d408a9ee83fecfa42b36e095ec66456a68f364");
        LEGACY_LINE.put("V28__status_predicates_and_scope_usage.sql",
            "e63b6bb6365211a73813bb9f2c1426bdd3ac3f71");
        LEGACY_LINE.put("V29__item_criterion.sql",
            "68de07a0d5e5984cc4e4629d95c2463b9e3ca76a");
        LEGACY_LINE.put("V30__item_fulfilment.sql",
            "0fa6b7d931453ce0d75ac98cef760c49c490ca8e");
        LEGACY_LINE.put("V31__drop_claim_lease.sql",
            "7aae854dda81bba50e87301a3b9d08e6859f6060");
        LEGACY_LINE.put("V32__scope_setting_cardinality_defaults.sql",
            "73081d38c1d59de37d1e76b68de4c1d39d81b77d");
        LEGACY_LINE.put("V33__item_phase.sql",
            "1cd02569a1cc72146203b29455e4badabd13b9d5");
        LEGACY_LINE.put("V34__item_addendum.sql",
            "785885ac856abf73475fa87388aea07b6bbad275");
        LEGACY_LINE.put("V35__cancelled_edges.sql",
            "b9015cfe7f872cca51df65ee96cd4ac9b0699601");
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

    @Test
    void the_copy_of_the_legacy_line_is_the_line_at_its_tag() throws Exception {
        assertPinned(CutoverStock.LEGACY_LINE_RESOURCES, LEGACY_LINE);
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
