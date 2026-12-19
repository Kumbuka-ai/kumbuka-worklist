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
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.http.Header;
import io.restassured.http.Headers;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@code Kumbuka-Surface: assistant} means for this service's REST create
 * beyond what the conformance kit measures (wire.SurfaceHeaderProbe: the REST
 * answer is the MCP adapter's, a value the header cannot take is
 * {@code HEADER_INVALID}, decided first, and the MCP adapter does not read the
 * header).
 *
 * <p>Under the header a create answers as the assistant surface, where creating
 * and submitting are two acts: the submit of the REST create is an argument
 * that surface does not declare, and nothing is written. And the header
 * decides nothing about who sees what.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class AssistantHeaderCreateIT {

    private static final String HEADER = "Kumbuka-Surface";
    private static final String ASSISTANT = "assistant";
    private static final UUID SCOPE_ID = UUID.fromString(SubstrateDatabaseResource.SCOPE_ID);

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;

    private String status;

    @BeforeEach
    void stage() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        selectors.open(SCOPE_ID, Selector.ITEM);
        status = vocabulary.declareStatus(SCOPE_ID, "header-open", 1, true, false, false, false)
            .name;
    }

    /**
     * Under the header a create answers as the assistant surface, where
     * creating and submitting are two acts (TAR-0002 B12, REA-0011 D12): the
     * submit of the REST create is an argument that surface does not declare,
     * and nothing is written.
     */
    @Test
    void with_the_header_the_submit_of_a_create_is_an_argument_the_tool_does_not_declare() {
        String before = newest();
        Response refused = assistant().contentType(ContentType.JSON)
            .body(fields("submitted under the header"))
            .post(Submitted.restCreate(SurfaceFixture.collection(Selector.ITEM)));
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(400);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("ARGUMENT_UNKNOWN");
        assertThat(refused.jsonPath().getList("data.accepts", String.class))
            .as("the arguments the create tool declares, submit not among them")
            .contains("scope", "selector", "fields", "idempotency_key")
            .doesNotContain("submit");
        assertThat(newest()).as("nothing was written").isEqualTo(before);
    }

    @Test
    void the_header_decides_nothing_about_who_sees_what() {
        String item = SurfaceFixture.item(Selector.ITEM, create("the stranger's item"));
        SurfaceFixture.asStranger(identity);
        Response without = given().get(item);
        Response with = assistant().get(item);
        assertThat(without.statusCode()).isEqualTo(404);
        assertThat(with.statusCode()).isEqualTo(404);
        assertThat(with.asString()).as("the stranger sees nothing, with the header or without")
            .isEqualTo(without.asString());
    }

    // -----------------------------------------------------------------------

    private static RequestSpecification assistant() {
        return given().header(HEADER, ASSISTANT);
    }

    private Map<String, Object> fields(String title) {
        return Map.of("title", title, "status", status);
    }

    /** Creates an item over REST and answers its number. */
    private String create(String title) {
        Response created = given().contentType(ContentType.JSON).body(fields(title))
            .post(SurfaceFixture.collection(Selector.ITEM));
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        String address = created.jsonPath().getString("address");
        return address.substring(address.lastIndexOf('/') + 1);
    }

    /** The address of the newest item of the scope, or none: what a write would change. */
    private static String newest() {
        List<String> addresses = given().queryParam("sort", "created_at")
            .queryParam("direction", "desc").queryParam("page_size", 1)
            .get(SurfaceFixture.collection(Selector.ITEM))
            .jsonPath().getList("objects.address", String.class);
        return addresses.isEmpty() ? "none" : addresses.get(0);
    }
}
