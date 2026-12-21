/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.SelectorRegistry;
import ai.kumbuka.worklist.domain.VocabularyRegistry;
import ai.kumbuka.worklist.domain.WorkstreamService;
import ai.kumbuka.worklist.realm.TestSubjectToken;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The path of the schemas of item types (REA-0019 S2, D5, D7): a caller
 * holding {@code worklist.schema.manage} declares an item type with
 * {@code type_declare}, writes a complete version of its schema with
 * {@code define} and puts it in force with {@code activate}, each over REST at
 * the collection of the item view and over MCP.
 *
 * <p>The expectations are written here from REA-0019 D7 and the acceptance of
 * S2, and nothing is read from the service to form them. Every case works in
 * a scope of its own.
 *
 * <h2>The red probe</h2>
 *
 * Against the service before the item types, every case fails at its first
 * call: {@code type_declare} is no call of the item collection, and REST
 * answers it as a verb it does not carry.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class SchemaPathIT {

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    private String slug;

    @BeforeEach
    void aScopeOfItsOwn() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        UUID id = UUID.randomUUID();
        slug = SurfaceFixture.publishScope("schema-" + id.toString().substring(0, 8), id,
            "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(id, view);
        }
        vocabulary.declareStatus(id, "open", 1, true, false, false, false);
        vocabulary.declareStatus(id, "doing", 2, true, true, false, false);
        workstreams.requireDefault(id);
    }

    // ====================================================================
    // Declare, define, activate
    // ====================================================================

    @Test
    void a_caller_with_the_permission_declares_defines_and_activates_over_rest() {
        Response declared = rest("type_declare", Map.of("name", "story"));
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);
        assertThat(declared.jsonPath().getString("fields.type")).isEqualTo("story");

        Response defined = rest("define", Map.of("type", "story", "fields", version("size")));
        assertThat(defined.statusCode()).as(defined.asString()).isEqualTo(200);
        assertThat(defined.jsonPath().getInt("fields.version")).isEqualTo(1);
        assertThat(defined.jsonPath().getString("fields.state")).isEqualTo("draft");

        Response activated = rest("activate", Map.of("type", "story", "version", 1));
        assertThat(activated.statusCode()).as(activated.asString()).isEqualTo(200);
        assertThat(activated.jsonPath().getString("fields.state")).isEqualTo("active");
    }

    @Test
    void a_caller_with_the_permission_declares_defines_and_activates_over_mcp() {
        Map<String, Object> declared = Mcp.answer(Mcp.call("worklist_type_declare",
            Map.of("scope", slug, "name", "epic")));
        assertThat(fields(declared)).containsEntry("type", "epic");

        Map<String, Object> defined = Mcp.answer(Mcp.call("worklist_define",
            Map.of("scope", slug, "type", "epic", "fields", version("size"))));
        assertThat(fields(defined)).containsEntry("version", 1).containsEntry("state", "draft");

        Map<String, Object> activated = Mcp.answer(Mcp.call("worklist_activate",
            Map.of("scope", slug, "type", "epic", "version", 1)));
        assertThat(fields(activated)).containsEntry("state", "active");
    }

    // ====================================================================
    // define refuses what the check of DEC-0060 cannot accept
    // ====================================================================

    /**
     * An unknown type, an enterprise type in the community build and a list of
     * a type the build does not carry are each refused, naming the entry of
     * the schema by its position and no name or value the caller sent.
     */
    @Test
    void define_refuses_a_version_the_check_cannot_accept_and_names_the_entry() {
        assertThat(rest("type_declare", Map.of("name", "story")).statusCode()).isEqualTo(200);
        for (Map<String, Object> refused : List.of(field("colour", false),
                field("record", false), field("versioned_ref", false), field("record", true))) {
            Map<String, Object> fields = Map.of("schema",
                List.of(field("text", false), refused), "enumerations", List.of());

            Response overRest = rest("define", Map.of("type", "story", "fields", fields));
            assertThat(overRest.statusCode()).as("%s over REST: %s", refused,
                overRest.asString()).isEqualTo(400);
            assertThat(overRest.jsonPath().getString("reason")).as("%s", refused)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(overRest.jsonPath().getList("data.offenders", String.class))
                .containsExactly("fields.schema[1]");

            Response overMcp = Mcp.call("worklist_define",
                Map.of("scope", slug, "type", "story", "fields", fields));
            assertThat(Mcp.reason(overMcp)).as("%s over MCP", refused)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
        }
        Response read = given().get("/api/" + slug + "/admin/types");
        assertThat(read.jsonPath().getList("objects[0].fields.versions"))
            .as("no version was written by a refused define").isEmpty();
    }

    // ====================================================================
    // activate
    // ====================================================================

    @Test
    void activate_puts_a_draft_in_force_and_takes_the_version_before_out_of_force() {
        inForce("story", version("size"));
        assertThat(rest("define", Map.of("type", "story", "fields", version("effort")))
            .jsonPath().getInt("fields.version")).isEqualTo(2);

        Response activated = rest("activate", Map.of("type", "story", "version", 2));
        assertThat(activated.statusCode()).as(activated.asString()).isEqualTo(200);

        List<Map<String, Object>> versions = versionsOf("story");
        assertThat(versions).extracting(v -> v.get("state"))
            .as("version 1 left force as version 2 entered it")
            .containsExactly("retired", "active");
    }

    @Test
    void activate_refuses_a_version_that_is_or_was_in_force_over_rest_and_mcp() {
        inForce("story", version("size"));
        rest("define", Map.of("type", "story", "fields", version("effort")));
        rest("activate", Map.of("type", "story", "version", 2));

        for (int number : List.of(1, 2)) {
            Response again = rest("activate", Map.of("type", "story", "version", number));
            assertThat(again.statusCode()).as("version %d: %s", number, again.asString())
                .isEqualTo(409);
            assertThat(again.jsonPath().getString("reason")).isEqualTo("TRANSITION_REFUSED");
            assertThat(again.jsonPath().getString("data.state"))
                .as("the reason is the state of the version: it is or was in force "
                    + "(VERSION_ACTIVATED)")
                .isEqualTo(number == 1 ? "retired" : "active");

            Response overMcp = Mcp.call("worklist_activate",
                Map.of("scope", slug, "type", "story", "version", number));
            assertThat(Mcp.reason(overMcp)).isEqualTo("TRANSITION_REFUSED");
        }
    }

    /**
     * {@code activate} is the act of a person (DEC-0059 C18): a technical or an
     * internal identity is refused as holding no right to it, and so is a
     * caller without {@code worklist.schema.manage}; nothing is put in force.
     */
    @Test
    void activate_refuses_a_technical_or_internal_identity_and_a_caller_without_the_permission() {
        assertThat(rest("type_declare", Map.of("name", "story")).statusCode()).isEqualTo(200);
        assertThat(rest("define", Map.of("type", "story", "fields", version("size")))
            .statusCode()).isEqualTo(200);

        for (String kind : List.of("technical", "internal")) {
            identity.setTestIdentity(TestSubjectToken.identity(SurfaceFixture.MEMBER,
                Set.of(SurfaceFixture.OWNER), kind));
            Response overRest = rest("activate", Map.of("type", "story", "version", 1));
            assertThat(overRest.statusCode()).as("%s: %s", kind, overRest.asString())
                .isEqualTo(403);
            assertThat(overRest.jsonPath().getString("reason")).isEqualTo("ROLE_INSUFFICIENT");
            assertThat(Mcp.reason(Mcp.call("worklist_activate",
                Map.of("scope", slug, "type", "story", "version", 1))))
                .as("%s over MCP", kind).isEqualTo("ROLE_INSUFFICIENT");
        }

        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, SurfaceFixture.ITEM_AUTHOR);
        for (Map.Entry<String, Map<String, Object>> call : Map.<String, Map<String, Object>>of(
                "type_declare", Map.of("name", "epic"),
                "define", Map.of("type", "story", "fields", version("effort")),
                "activate", Map.of("type", "story", "version", 1)).entrySet()) {
            Response refused = rest(call.getKey(), call.getValue());
            assertThat(refused.jsonPath().getString("reason"))
                .as("%s without worklist.schema.manage: %s", call.getKey(), refused.asString())
                .isEqualTo("ROLE_INSUFFICIENT");
        }

        SurfaceFixture.asMember(identity);
        assertThat(versionsOf("story")).extracting(v -> v.get("state"))
            .as("nothing was put in force").containsExactly("draft");
    }

    // ====================================================================
    // The version an item takes
    // ====================================================================

    @Test
    void an_item_submitted_after_activate_carries_the_new_version_and_one_before_keeps_its_own() {
        inForce("story", version("size"));
        String before = submitted("story");
        assertThat(itemField(before, "schema_version")).isEqualTo(1);

        rest("define", Map.of("type", "story", "fields", version("effort")));
        rest("activate", Map.of("type", "story", "version", 2));
        String after = submitted("story");

        assertThat(itemField(after, "schema_version"))
            .as("an item submitted after activate takes the version in force").isEqualTo(2);
        assertThat(itemField(before, "schema_version"))
            .as("an item submitted before keeps its own").isEqualTo(1);
    }

    // ====================================================================
    // Every version stays readable
    // ====================================================================

    @Test
    void every_version_stays_readable_with_its_fields_marks_and_enumerations() {
        inForce("story", Map.of(
            "schema", List.of(
                Map.of("name", "size", "type", "choice", "enumeration", "size", "many", false,
                    "required", true),
                Map.of("name", "labels", "type", "text", "many", true, "required", false)),
            "enumerations", List.of(Map.of("name", "size", "values", List.of("S", "M")))));
        rest("define", Map.of("type", "story", "fields", version("effort")));
        rest("activate", Map.of("type", "story", "version", 2));

        List<Map<String, Object>> versions = versionsOf("story");
        assertThat(versions).hasSize(2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> schema = (List<Map<String, Object>>) versions.get(0)
            .get("schema");
        assertThat(schema).containsExactly(
            Map.of("name", "size", "type", "choice", "enumeration", "size", "many", false,
                "required", true),
            Map.of("name", "labels", "type", "text", "many", true, "required", false));
        assertThat(versions.get(0).get("enumerations"))
            .isEqualTo(List.of(Map.of("name", "size", "values", List.of("S", "M"))));
    }

    // ====================================================================
    // An undeclared type, and the calls that left the surface
    // ====================================================================

    @Test
    void an_undeclared_item_type_is_not_found_over_rest_and_mcp() {
        for (Response refused : List.of(
                rest("define", Map.of("type", "unknown", "fields", version("size"))),
                rest("activate", Map.of("type", "unknown", "version", 1)),
                given().contentType(ContentType.JSON)
                    .body(Map.of("title", "an item of no type", "type", "unknown"))
                    .post("/api/" + slug + "/item"))) {
            assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(404);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("NOT_FOUND");
        }
        assertThat(Mcp.reason(Mcp.call("worklist_define",
            Map.of("scope", slug, "type", "unknown", "fields", version("size")))))
            .isEqualTo("NOT_FOUND");
        assertThat(Mcp.reason(Mcp.call("worklist_activate",
            Map.of("scope", slug, "type", "unknown", "version", 1))))
            .isEqualTo("NOT_FOUND");
    }

    /**
     * The attribute definitions left the surface with their tables: their
     * routes answer as a path no route ever served does, and no tool names
     * them.
     */
    @Test
    void the_calls_on_attribute_definitions_left_the_surface() {
        Response never = given().get("/api/" + slug + "/admin/no-such-collection");
        assertThat(never.statusCode()).as("a path no route serves is refused")
            .isBetween(400, 499);
        Response read = given().get("/api/" + slug + "/admin/attributes");
        assertThat(read.statusCode()).as("no route reads attribute definitions: %s",
            read.asString()).isEqualTo(never.statusCode());
        assertThat(read.jsonPath().getString("reason")).isEqualTo(never.jsonPath()
            .getString("reason"));
        Response declare = given().contentType(ContentType.JSON).body(Map.of("key", "size"))
            .post("/api/" + slug + "/admin/attributes");
        Response declareNever = given().contentType(ContentType.JSON).body(Map.of("key", "size"))
            .post("/api/" + slug + "/admin/no-such-collection");
        assertThat(declare.statusCode()).as("and none declares one: %s", declare.asString())
            .isEqualTo(declareNever.statusCode());
        assertThat(Mcp.rpc("tools/list", Map.of()).jsonPath()
            .getList("result.tools.name", String.class))
            .noneMatch(tool -> tool.contains("attribute"));
    }

    // ====================================================================
    // Mechanics
    // ====================================================================

    private Response rest(String call, Map<String, Object> body) {
        return given().contentType(ContentType.JSON).body(body)
            .post("/api/" + slug + "/" + Selector.ITEM + ":" + call);
    }

    private void inForce(String type, Map<String, Object> version) {
        assertThat(rest("type_declare", Map.of("name", type)).statusCode()).isEqualTo(200);
        Response defined = rest("define", Map.of("type", type, "fields", version));
        assertThat(defined.statusCode()).as(defined.asString()).isEqualTo(200);
        int number = defined.jsonPath().getInt("fields.version");
        assertThat(rest("activate", Map.of("type", type, "version", number)).statusCode())
            .isEqualTo(200);
    }

    /** An item of the type, created and submitted in one act; answers its address. */
    private String submitted(String type) {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an item of " + type, "type", type))
            .post("/api/" + slug + "/item?submit=true");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created.jsonPath().getString("address");
    }

    private Object itemField(String address, String field) {
        String number = address.substring(address.lastIndexOf('/') + 1);
        return given().get("/api/" + slug + "/item/" + number).jsonPath().get("fields." + field);
    }

    private List<Map<String, Object>> versionsOf(String type) {
        Response read = given().get("/api/" + slug + "/admin/types");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        List<Map<String, Object>> types = read.jsonPath().getList("objects.fields");
        return types.stream()
            .filter(t -> type.equals(t.get("type")))
            .findFirst()
            .map(t -> {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> versions = (List<Map<String, Object>>) t.get("versions");
                return versions;
            })
            .orElseThrow();
    }

    /** A version of one optional text field of the name given. */
    private static Map<String, Object> version(String field) {
        return Map.of("schema", List.of(Map.of("name", field, "type", "text", "many", false,
            "required", false)), "enumerations", List.of());
    }

    private static Map<String, Object> field(String type, boolean many) {
        return Map.of("name", "f" + Math.abs(type.hashCode() % 1000) + (many ? "m" : ""),
            "type", type, "many", many, "required", false);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fields(Map<String, Object> answer) {
        return (Map<String, Object>) answer.get("fields");
    }
}
