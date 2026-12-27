/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.surface.CommunitySchemaAdditions;
import ai.kumbuka.worklist.surface.ControlFields;
import ai.kumbuka.worklist.surface.Mcp;
import ai.kumbuka.worklist.surface.SchemaAdditions;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.StoreRows;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.erdtman.jcs.JsonCanonicalizer;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The community build adds nothing to the declaration of {@code define} and
 * answers as it did before the build could (REA-0019 D18): the bean every
 * reader of the declaration is handed is {@link CommunitySchemaAdditions};
 * the document {@code GET /api/declaration} serves carries the version of the
 * document of the base, and as the version is the
 * hash over the whole canonical content but the version itself ({@link
 * ai.kumbuka.worklist.surface.DeclarationDocument}), the canonical content is
 * unchanged; the tool list describes {@code fields} of {@code define} as the document
 * does; and {@code define} answers an entry with a member nobody declares as
 * it did -- {@code CONTRACT_FIELD_UNDECLARED} at the entry, and {@code
 * CONTRACT_FIELD_MISTYPED} where the entry is of the type record, in the order
 * of the entries.
 *
 * <p>Two versions are literals here. {@link #RELEASED_VERSION} was read from
 * the declaration file published for 0.20.0 ({@code
 * ai.kumbuka:kumbuka-worklist:0.20.0:json:declaration}). Since then the
 * declaration lists one message more under {@code ROLE_INSUFFICIENT}, beside
 * the code's own and the one of a refused listing: that of a refused write of
 * a control field whose value the read filter withholds (REA-0019 D21),
 * written word for word in {@link #ADDED_MESSAGE}; and the descriptions of
 * the arguments {@code fields} and {@code filter} name the due date of an
 * item and the three filters by it, in the words of {@link #ADDED_TEXTS},
 * each inserted into the released description and nothing else changed there.
 * The independent check is that the document served, without its member
 * {@code version}, without exactly that message and without exactly those
 * words, hashes to the released version, computed here with
 * the canonical form of RFC 8785 from the published implementation and
 * SHA-256, and not with the service's own code: so nothing else in the
 * declaration moved. {@link #BASE_VERSION}, the version the document carries
 * with the message and the words, was taken from the version the community
 * build of the due date served in its pull request check; it comes from the artefact it
 * checks and is kept only to report a later change of the declaration, which
 * writes the new literal here with its reason. Against the real database
 * under the runtime role; a refused call is held to write nothing.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class CommunitySchemaAdditionsIT {

    private static final String SLUG = "community-additions";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf42");
    private static final String TYPE = "plainly";

    /** A member no build declares, which no answer may carry. */
    private static final String STRAY = "zz_stray_member_5521";

    /** The version of the declaration published for 0.20.0. */
    private static final String RELEASED_VERSION =
        "sha256:e1b365891a12fe508d48ef423fdc30c5a719cabc6dcab38922a2f3015c424ce2";

    /** The one message added under {@code ROLE_INSUFFICIENT} since 0.20.0, word for word. */
    private static final Map<String, String> ADDED_MESSAGE = Map.of(
        "key", "writeRefused",
        "template", "writing the control field under offenders is closed to the identity of "
            + "this call.");

    /**
     * The words added to the descriptions of {@code fields} and {@code filter}
     * since 0.20.0 for the due date of an item, word for word, each standing
     * in the released description right where it was inserted.
     */
    private static final List<String> ADDED_TEXTS = List.of(
        "due_date (the calendar day the item is due, written YYYY-MM-DD; an empty text "
            + "removes it), ",
        "due_from and due_until (a calendar day, written YYYY-MM-DD: the items due on that day "
            + "or later, and on that day or earlier), overdue (true: the items in the phases "
            + "draft, open and in_progress whose due date lies before the current day in UTC, "
            + "so an item due today counts from tomorrow; the three list the items that carry "
            + "a due date), ");

    /**
     * The version of the document of the base as the build of this change
     * served it: the released one, moved by {@link #ADDED_MESSAGE} and
     * {@link #ADDED_TEXTS}. A reporter
     * of change, not the independent check (see the class).
     */
    private static final String BASE_VERSION =
        "sha256:6c451be6cc034f7c6e92eae0d126d01950aa1197bc4ebbc9c259a0cdfd2cd831";

    /** Whether the type is declared, once for the class. */
    private static boolean declared;

    @Inject SchemaAdditions additions;
    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;

    @BeforeEach
    void aScopeWithTheTypeDeclared() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        selectors.open(SCOPE, Selector.ITEM);
        if (!declared) {
            Response type = ControlFields.declare(SLUG, TYPE);
            assertThat(type.statusCode()).as(type.asString()).isEqualTo(200);
            declared = true;
        }
    }

    @Test
    void the_bean_injected_is_the_community_default_and_adds_nothing() {
        assertThat(ClientProxy.unwrap(additions).getClass())
            .isEqualTo(CommunitySchemaAdditions.class);
        assertThat(additions.members()).isEmpty();
        assertThat(additions.types()).isEmpty();
    }

    @Test
    void the_document_carries_the_version_of_the_base() {
        Response document = given().get("/api/declaration");
        assertThat(document.statusCode()).as(document.asString()).isEqualTo(200);

        assertThat(document.jsonPath().getString("version"))
            .as("the version of the document of the base")
            .isEqualTo(BASE_VERSION);
        assertThat(document.header("ETag")).contains(BASE_VERSION);

        String fields = document.jsonPath().getString("calls.find { it.call == "
            + "'worklist_define' }.arguments.find { it.name == 'fields' }.description");
        Response tools = Mcp.rpc("tools/list", Map.of());
        assertThat(tools.jsonPath().getString("result.tools.find { it.name == "
                + "'worklist_define' }.inputSchema.properties.fields.description"))
            .as("the tool list describes fields of define as the document does")
            .isEqualTo(fields);
    }

    @Test
    void without_its_version_and_the_one_message_added_the_document_is_the_released_one()
            throws Exception {
        Response document = given().get("/api/declaration");
        assertThat(document.statusCode()).as(document.asString()).isEqualTo(200);
        ObjectMapper json = new ObjectMapper();
        ObjectNode content = (ObjectNode) json.readTree(document.asString());
        assertThat(content.remove("version")).as("the document carries a version").isNotNull();

        List<ArrayNode> lists = new ArrayList<>();
        for (JsonNode reason : content.withArray("reasons")) {
            if ("ROLE_INSUFFICIENT".equals(reason.path("reason").asText())) {
                lists.add((ArrayNode) reason.get("messages"));
            }
        }
        assertThat(lists).as("one reason ROLE_INSUFFICIENT").hasSize(1);
        ArrayNode messages = lists.get(0);
        JsonNode added = json.valueToTree(ADDED_MESSAGE);
        List<Integer> places = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            if (messages.get(i).equals(added)) {
                places.add(i);
            }
        }
        assertThat(places).as("the message added stands in the document word for word, once")
            .hasSize(1);
        messages.remove(places.get(0));
        for (String text : ADDED_TEXTS) {
            assertThat(withoutText(content, text))
                .as("the words added for the due date stand in the document word for word")
                .isPositive();
        }

        String canonical = new JsonCanonicalizer(json.writeValueAsString(content))
            .getEncodedString();
        String version = "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        assertThat(version).as("the rest of the document is the one published for 0.20.0")
            .isEqualTo(RELEASED_VERSION);
    }

    /**
     * Removes a text from every string of the document, at every depth, and
     * answers how many strings carried it.
     */
    private static int withoutText(JsonNode node, String text) {
        int carried = 0;
        if (node instanceof ObjectNode object) {
            for (String name : List.copyOf(iterable(object.fieldNames()))) {
                JsonNode member = object.get(name);
                if (member.isTextual() && member.asText().contains(text)) {
                    object.put(name, member.asText().replace(text, ""));
                    carried++;
                } else {
                    carried += withoutText(member, text);
                }
            }
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                JsonNode element = array.get(i);
                if (element.isTextual() && element.asText().contains(text)) {
                    array.set(i, element.asText().replace(text, ""));
                    carried++;
                } else {
                    carried += withoutText(element, text);
                }
            }
        }
        return carried;
    }

    private static List<String> iterable(java.util.Iterator<String> names) {
        List<String> all = new ArrayList<>();
        names.forEachRemaining(all::add);
        return all;
    }

    @Test
    void a_member_nobody_declares_is_refused_as_it_was_in_the_order_of_the_entries() {
        Map<String, Long> before = StoreRows.counts();

        assertRefused(version(withStray("loose", "text")), "CONTRACT_FIELD_UNDECLARED",
            "fields.schema[0]");
        assertRefused(version(withStray("box", "record")), "CONTRACT_FIELD_MISTYPED",
            "fields.schema[0]");
        assertRefused(version(withStray("loose", "text"),
                ControlFields.field("box", "record", false, false, null)),
            "CONTRACT_FIELD_UNDECLARED", "fields.schema[0]");
        assertRefused(version(ControlFields.field("box", "record", false, false, null),
                withStray("loose", "text")),
            "CONTRACT_FIELD_MISTYPED", "fields.schema[0]");
        assertRefused(version(ControlFields.field("plain", "text", false, false, null),
                withStray("loose", "text")),
            "CONTRACT_FIELD_UNDECLARED", "fields.schema[1]");

        assertThat(StoreRows.counts()).as("no refused define wrote anything").isEqualTo(before);
    }

    private void assertRefused(Map<String, Object> version, String reason, String path) {
        Response overRest = ControlFields.define(SLUG, TYPE, version);
        assertThat(overRest.statusCode()).as(overRest.asString()).isEqualTo(400);
        assertThat(overRest.jsonPath().getString("reason")).as(overRest.asString())
            .isEqualTo(reason);
        assertThat(overRest.jsonPath().getList("data.offenders", String.class))
            .containsExactly(path);
        assertThat(overRest.asString()).as("no name sent").doesNotContain(STRAY);

        Response overMcp = Mcp.call("worklist_define",
            Map.of("scope", SLUG, "type", TYPE, "fields", version));
        assertThat(Mcp.reason(overMcp)).as(overMcp.asString()).isEqualTo(reason);
        assertThat(overMcp.jsonPath().getList("result.structuredContent.data.offenders",
                String.class))
            .containsExactly(path);
        assertThat(overMcp.asString()).as("no name sent").doesNotContain(STRAY);
    }

    private static Map<String, Object> withStray(String name, String type) {
        Map<String, Object> entry = ControlFields.field(name, type, false, false, null);
        entry.put(STRAY, true);
        return entry;
    }

    @SafeVarargs
    private static Map<String, Object> version(Map<String, Object>... entries) {
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("schema", List.of(entries));
        version.put("enumerations", List.of());
        return version;
    }
}
