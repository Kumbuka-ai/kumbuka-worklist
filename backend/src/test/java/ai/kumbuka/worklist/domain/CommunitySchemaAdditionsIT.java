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
 * {@code fields} of {@code create} and {@code update} and of {@code filter} of
 * {@code query} name the due date of an item and its three filters, the two
 * passages written word for word in {@link #ADDED_DESCRIPTIONS}. The
 * independent check is that the document served, without its member
 * {@code version}, without exactly that message and without exactly those two
 * passages where they stand, hashes to the released version, computed here
 * with the canonical form of RFC 8785 from the published implementation and
 * SHA-256, and not with the service's own code: so nothing else in the
 * declaration moved. {@link #BASE_VERSION}, the version the document carries
 * with them, was taken from the version the community build of the change
 * that added the due date served in its pull request check, and computed again
 * from the message files of that change to the same value; it comes from the
 * artefact it checks and is kept only to report a later change of the
 * declaration, which writes the new literal here with its reason. Against the
 * real database under the runtime role; a refused call is held to write
 * nothing.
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
     * The passages added to argument descriptions since 0.20.0, word for word,
     * each with the arguments whose description carries it, as
     * {@code <call> <argument>}: the due date of an item among the fields of a
     * write, and its three filters among the filters of a listing.
     */
    private static final Map<String, List<String>> ADDED_DESCRIPTIONS = Map.of(
        " due_date (a calendar day as YYYY-MM-DD; an empty string removes it),",
        List.of("worklist_create fields", "worklist_update fields"),
        " due_from and due_until (a calendar day as YYYY-MM-DD: the items due on or after it, "
            + "on or before it), overdue (true: the items due before today in UTC whose phase "
            + "is other than closed),",
        List.of("worklist_query filter"));

    /**
     * The version of the document of the base as the build of the change that
     * added the due date served it: the released one, moved by
     * {@link #ADDED_MESSAGE} and {@link #ADDED_DESCRIPTIONS}. A reporter of
     * change, not the independent check (see the class).
     */
    private static final String BASE_VERSION =
        "sha256:1e2e502a6c35fabf92ae47663c15a5302c66acbe876de5949130d14a2f3586e8";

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
    void without_its_version_and_what_was_added_the_document_is_the_released_one()
            throws Exception {
        Response document = given().get("/api/declaration");
        assertThat(document.statusCode()).as(document.asString()).isEqualTo(200);
        assertThat(releasedVersionOf(document.asString()))
            .as("the rest of the document is the one published for 0.20.0")
            .isEqualTo(RELEASED_VERSION);
    }

    /**
     * The version of a served document without its member {@code version},
     * without {@link #ADDED_MESSAGE} and without {@link #ADDED_DESCRIPTIONS},
     * each of which is asserted to stand where it is said to, once.
     */
    static String releasedVersionOf(String served) throws Exception {
        ObjectMapper json = new ObjectMapper();
        ObjectNode content = (ObjectNode) json.readTree(served);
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

        for (Map.Entry<String, List<String>> passage : ADDED_DESCRIPTIONS.entrySet()) {
            List<String> carriers = new ArrayList<>();
            for (JsonNode call : content.withArray("calls")) {
                for (JsonNode argument : call.withArray("arguments")) {
                    String description = argument.path("description").asText();
                    int at = description.indexOf(passage.getKey());
                    if (at < 0) {
                        continue;
                    }
                    assertThat(description.indexOf(passage.getKey(), at + 1))
                        .as("the passage stands once in the description").isNegative();
                    carriers.add(call.path("call").asText() + " " + argument.path("name").asText());
                    ((ObjectNode) argument).put("description",
                        description.replace(passage.getKey(), ""));
                }
            }
            assertThat(carriers).as("the descriptions carrying %s", passage.getKey())
                .containsExactlyInAnyOrderElementsOf(passage.getValue());
        }

        String canonical = new JsonCanonicalizer(json.writeValueAsString(content))
            .getEncodedString();
        return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(canonical.getBytes(StandardCharsets.UTF_8)));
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
