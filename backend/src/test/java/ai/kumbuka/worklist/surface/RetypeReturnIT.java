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
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A change of type from A to B and back to the same version of A (REA-0019
 * D10, DEC-0056/C10): back under A, every field of A has in force again the
 * value the last act that wrote it wrote, an act before the first change
 * included; while the item is of type B, no field of A is read, listed or
 * filtered; the history of a field shows every act that wrote it.
 *
 * <p>This holds the behaviour of the service as it stands; it builds nothing.
 * The expectations are written from REA-0019 D10 and nothing is read from the
 * service to form them.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class RetypeReturnIT {

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    private String slug;

    @BeforeEach
    void aScopeWithTwoTypesInForce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        UUID scope = UUID.randomUUID();
        slug = SurfaceFixture.publishScope("retype-" + scope.toString().substring(0, 8), scope,
            "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(scope, view);
        }
        vocabulary.declareStatus(scope, "open", 1, true, false, false, false);
        vocabulary.declareStatus(scope, "doing", 2, true, true, false, false);
        workstreams.requireDefault(scope);
        inForce("alpha", List.of("first", "second"));
        inForce("beta", List.of("third"));
    }

    @Test
    void back_at_the_same_version_of_a_each_field_holds_the_value_its_last_writer_wrote() {
        // act 1: the intake writes both fields of alpha.
        Response item = given().contentType(ContentType.JSON)
            .body(Map.of("title", "a returning item", "type", "alpha",
                "values", Map.of("first", "one", "second", "kept")))
            .post(collection() + "?submit=true");
        assertThat(item.statusCode()).as(item.asString()).isEqualTo(201);
        // act 2: an update writes first alone; second keeps the value of act 1.
        Response written = patch(item, item, Map.of("values", Map.of("first", "two")));
        // act 3: the change to beta writes its field.
        Response underBeta = patch(item, written,
            Map.of("type", "beta", "values", Map.of("third", "bee")));

        assertThat(underBeta.jsonPath().getMap("fields.values"))
            .as("under beta, no field of alpha is read")
            .isEqualTo(Map.of("third", "bee"));
        assertThat(read(item).jsonPath().getMap("fields.values"))
            .as("nor on a read of the item").isEqualTo(Map.of("third", "bee"));
        assertThat(titles(Map.of("filter.fields.first", "two")))
            .as("nor does a filter by a field of alpha find it").isEmpty();
        assertThat(titles(Map.of("filter.fields.third", "bee")))
            .as("while a filter by its field of beta does").containsExactly("a returning item");
        assertThat(given().queryParam("field", "first").get(path(item) + ":history")
            .jsonPath().getString("reason"))
            .as("and the history of a field of alpha is no history of an item of beta")
            .isEqualTo("ARGUMENT_UNKNOWN");

        // act 4: back to alpha, writing nothing.
        Response back = patch(item, underBeta, Map.of("type", "alpha"));

        assertThat(back.jsonPath().getInt("fields.schema_version"))
            .as("the item is back at the same version of alpha").isEqualTo(1);
        assertThat(back.jsonPath().getMap("fields.values"))
            .as("each field of alpha holds the value its last writer wrote, act 2 for first "
                + "and act 1, before the first change, for second; no field of beta is read")
            .isEqualTo(Map.of("first", "two", "second", "kept"));
        assertThat(titles(Map.of("filter.fields.first", "two")))
            .as("a filter by a field of alpha finds it again").containsExactly("a returning item");
        assertThat(titles(Map.of("filter.fields.third", "bee")))
            .as("and one by the field of beta no longer").isEmpty();

        assertThat(history(item, "first"))
            .as("the history of first shows every act that wrote it")
            .containsExactly(List.of(1, "intake", "one"), List.of(2, "update", "two"));
        assertThat(history(item, "second"))
            .as("the history of second shows the intake that wrote it")
            .containsExactly(List.of(1, "intake", "kept"));
    }

    // ====================================================================
    // Mechanics
    // ====================================================================

    private void inForce(String type, List<String> fields) {
        Map<String, Object> version = Map.of("schema", fields.stream()
            .map(name -> Map.of("name", name, "type", "text", "many", false, "required", false))
            .toList(), "enumerations", List.of());
        assertThat(call("type_declare", Map.of("name", type)).statusCode()).isEqualTo(200);
        assertThat(call("define", Map.of("type", type, "fields", version)).statusCode())
            .isEqualTo(200);
        assertThat(call("activate", Map.of("type", type, "version", 1)).statusCode())
            .isEqualTo(200);
    }

    private Response call(String verb, Map<String, Object> body) {
        return given().contentType(ContentType.JSON).body(body)
            .post(collection() + ":" + verb);
    }

    /** An update of the item, under the token of the answer given; carried out. */
    private Response patch(Response item, Response after, Map<String, Object> body) {
        Response patched = given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + after.jsonPath().getString("conflict_token") + "\"")
            .body(body)
            .patch(path(item));
        assertThat(patched.statusCode()).as("%s: %s", body, patched.asString()).isEqualTo(200);
        return patched;
    }

    private Response read(Response item) {
        Response read = given().get(path(item));
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        return read;
    }

    /** The titles a listing of the items of the scope answers under the filters given. */
    private List<String> titles(Map<String, String> filters) {
        Response listed = given().queryParams(filters).get(collection());
        assertThat(listed.statusCode()).as("%s: %s", filters, listed.asString()).isEqualTo(200);
        return listed.jsonPath().getList("objects.fields.title", String.class);
    }

    /** The history of a field of the item, each entry as its act, its kind and its value. */
    private List<List<Object>> history(Response item, String field) {
        Response history = given().queryParam("field", field).get(path(item) + ":history");
        assertThat(history.statusCode()).as(history.asString()).isEqualTo(200);
        List<Map<String, Object>> entries = history.jsonPath().getList("objects");
        return entries.stream()
            .map(entry -> List.of(entry.get("act"), entry.get("kind"), entry.get("value")))
            .toList();
    }

    private String collection() {
        return "/api/" + slug + "/" + Selector.ITEM;
    }

    private String path(Response item) {
        String address = item.jsonPath().getString("address");
        return collection() + "/" + address.substring(address.lastIndexOf('/') + 1);
    }
}
