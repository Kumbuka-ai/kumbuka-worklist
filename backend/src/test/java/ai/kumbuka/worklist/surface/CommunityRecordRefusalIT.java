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
import ai.kumbuka.worklist.tenancy.StoreRows;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.config.HttpClientConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The community build keeps refusing records (REA-0027 D7, D22; ADR-0018/C5,
 * C12; DEC-0056/C21): {@code define} of a field of the type record, of the
 * type versioned_ref, and of a field carrying {@code parent} is refused over
 * REST and over MCP as {@code CONTRACT_FIELD_MISTYPED} at the entry, by its
 * position, naming no name the caller sent, and writes nothing. A {@code
 * parent} that names no earlier entry is a refusal of the form, at its path,
 * in every build, and so is a decimal beyond every position, read from the
 * wire without being expanded. A draft answers every value whose name no
 * field in force declares as written, the community filter's answer to the
 * question it is asked about such a value.
 *
 * <p>Against the real database under the runtime role, with the community
 * defaults of the three replaceable parts; every expectation is a literal
 * written here, and a refused call is held to write nothing by the rows of
 * every table of the schema, counted before and after it.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class CommunityRecordRefusalIT {

    /** A name the caller sends, which no answer may carry. */
    private static final String SENT = "zz_sent_name_4417";

    private static final String TYPE = "folder";

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    private String slug;

    @BeforeEach
    void aScopeWithTheTypeDeclared() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        UUID id = UUID.randomUUID();
        slug = SurfaceFixture.publishScope("records-" + id.toString().substring(0, 8), id,
            "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(id, view);
        }
        vocabulary.declareStatus(id, "open", 1, true, false, false, false);
        workstreams.requireDefault(id);
        Response declared = ControlFields.declare(slug, TYPE);
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);
    }

    /**
     * A record, a versioned_ref and a field with a parent are each refused as
     * mistyped at their entry, over REST and over MCP, and nothing is written.
     */
    @Test
    void r5_the_community_build_refuses_a_record_a_versioned_ref_and_a_parent() {
        Map<String, Map<String, Object>> refused = new LinkedHashMap<>();
        refused.put("record", entry(SENT, "record", null));
        refused.put("versioned_ref", entry(SENT, "versioned_ref", null));
        refused.put("parent", entry(SENT, "text", 0));

        Map<String, Long> before = StoreRows.counts();
        refused.forEach((what, entry) -> {
            Map<String, Object> version = Map.of("schema",
                List.of(entry("holder", "text", null), entry), "enumerations", List.of());

            Response overRest = ControlFields.define(slug, TYPE, version);
            assertThat(overRest.statusCode()).as("%s over REST: %s", what, overRest.asString())
                .isEqualTo(400);
            assertThat(overRest.jsonPath().getString("reason"))
                .as("RED STATE expected for parent before the core step: the community build "
                    + "answers it as an undeclared member. %s over REST", what)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(overRest.jsonPath().getList("data.offenders", String.class))
                .as("%s: the entry by its position", what).containsExactly("fields.schema[1]");
            assertThat(overRest.asString()).as("%s: no name sent", what).doesNotContain(SENT);

            Response overMcp = Mcp.call("worklist_define",
                Map.of("scope", slug, "type", TYPE, "fields", version));
            assertThat(Mcp.reason(overMcp)).as("%s over MCP", what)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(overMcp.jsonPath().getList("result.structuredContent.data.offenders",
                    String.class))
                .as("%s over MCP: the entry by its position", what)
                .containsExactly("fields.schema[1]");
            assertThat(overMcp.asString()).as("%s over MCP: no name sent", what)
                .doesNotContain(SENT);
        });
        assertThat(StoreRows.counts()).as("no refused define wrote anything").isEqualTo(before);
    }

    /**
     * A parent that is no position of an earlier entry is refused by the form
     * of the version at {@code fields.schema[<i>].parent}, a path the
     * declaration carries, and nothing is written.
     */
    @Test
    void k1_a_parent_that_names_no_earlier_entry_is_argument_invalid_at_its_path() {
        Map<String, Long> before = StoreRows.counts();
        for (Object parent : List.of(1, 2, -1, "0", 0.5, true)) {
            Map<String, Object> version = Map.of("schema",
                List.of(entry("holder", "text", null), entry(SENT, "text", parent)),
                "enumerations", List.of());

            Response overRest = ControlFields.define(slug, TYPE, version);
            assertThat(overRest.statusCode()).as("parent %s over REST: %s", parent,
                overRest.asString()).isEqualTo(400);
            assertThat(overRest.jsonPath().getString("reason"))
                .as("RED STATE expected before the core step: parent is an undeclared member "
                    + "of the entry. parent %s", parent)
                .isEqualTo("ARGUMENT_INVALID");
            assertThat(overRest.jsonPath().getList("data.offenders", String.class))
                .containsExactly("fields.schema[1].parent");
            assertThat(overRest.asString()).doesNotContain(SENT);

            Response overMcp = Mcp.call("worklist_define",
                Map.of("scope", slug, "type", TYPE, "fields", version));
            assertThat(Mcp.reason(overMcp)).as("parent %s over MCP", parent)
                .isEqualTo("ARGUMENT_INVALID");
            assertThat(overMcp.asString()).doesNotContain(SENT);
        }
        assertThat(StoreRows.counts()).as("nothing was written").isEqualTo(before);
    }

    /**
     * A parent sent as the JSON number {@code 1e999999999}, a few bytes on the
     * wire and a billion digits as a whole number, is refused at its path at
     * once, and nothing is written.
     */
    @Test
    void k2_a_parent_beyond_every_position_on_the_wire_is_argument_invalid() {
        String body = "{\"type\":\"" + TYPE + "\",\"fields\":{\"schema\":["
            + "{\"name\":\"holder\",\"type\":\"text\"},"
            + "{\"name\":\"" + SENT + "\",\"type\":\"text\",\"parent\":1e999999999}],"
            + "\"enumerations\":[]}}";
        Map<String, Long> before = StoreRows.counts();
        Response refused = given()
            .config(RestAssuredConfig.config().httpClient(HttpClientConfig.httpClientConfig()
                .setParam("http.socket.timeout", 20_000)))
            .contentType(ContentType.JSON).body(body)
            .post("/api/" + slug + "/item:define");
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(400);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("ARGUMENT_INVALID");
        assertThat(refused.jsonPath().getList("data.offenders", String.class))
            .containsExactly("fields.schema[1].parent");
        assertThat(refused.asString()).doesNotContain(SENT).doesNotContain("999999999");
        assertThat(StoreRows.counts()).as("nothing was written").isEqualTo(before);
    }

    /**
     * Under the community filter a draft answers every value as written whose
     * name the version in force of its type does not declare: without a type,
     * under a type without a version in force, and after a change of the type
     * to one that does not declare the name.
     */
    @Test
    void r2_a_draft_answers_every_value_no_field_in_force_declares_as_written() {
        ControlFields.inForce(slug, "memo", Map.of("schema",
            List.of(ControlFields.field("summary", "text", false, false, null)),
            "enumerations", List.of()));
        Map<String, Object> values = Map.of("summary", "plain",
            "contacts", List.of(Map.of("name", "Ada")), "loose_note", "as written");

        for (String type : new String[] {null, TYPE}) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("title", "a draft");
            if (type != null) {
                body.put("type", type);
            }
            body.put("values", values);
            Response created = given().contentType(ContentType.JSON).body(body)
                .post("/api/" + slug + "/" + Selector.ITEM);
            assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
            assertThat(created.jsonPath().getMap("fields.values")).as("type %s", type)
                .isEqualTo(values);
            String path = "/api/" + slug + "/" + Selector.ITEM + "/" + number(created);
            Response read = given().get(path);
            assertThat(read.jsonPath().getMap("fields.values")).as("type %s: the read", type)
                .isEqualTo(values);

            Response retyped = given().contentType(ContentType.JSON)
                .header("If-Match", "\"" + read.jsonPath().getString("conflict_token") + "\"")
                .body(Map.of("type", "memo")).patch(path);
            assertThat(retyped.statusCode()).as(retyped.asString()).isEqualTo(200);
            assertThat(retyped.jsonPath().getMap("fields.values"))
                .as("type %s changed to one declaring summary alone", type).isEqualTo(values);
        }
    }

    private static String number(Response item) {
        String address = item.jsonPath().getString("address");
        return address.substring(address.lastIndexOf('/') + 1);
    }

    private static Map<String, Object> entry(String name, String type,
                                             @Nullable Object parent) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("type", type);
        if (parent != null) {
            entry.put("parent", parent);
        }
        return entry;
    }
}
