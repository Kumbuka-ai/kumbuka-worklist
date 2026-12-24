/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.surface.ControlFields;
import ai.kumbuka.worklist.surface.Mcp;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The facts the read filter is told come from a source a build replaces
 * (REA-0019 D19): a right the source grants a caller in one scope reaches the
 * filter at the values of that scope and at no value of another scope the
 * caller sees, at the read of an item and at a listing; the source is asked
 * at most once per call and scope, however many values the call answers; and
 * a source that answers no facts or the facts of another subject fails the
 * call as an unexpected failure that carries no value.
 *
 * <p>The source is {@link ScopedCallerFactsSource}, which adds the right
 * {@code elsewhere.value.reveal} in the first of two scopes, and the filter
 * {@link ListingReadFilter}, which records the facts of every question. Runs
 * against a real PostgreSQL under the runtime role, through the REST surface
 * and the assistant surface. The red state is the core without the source:
 * the double does not compile.
 */
@QuarkusTest
@TestProfile(CallerFactsSourceIT.ScopedFacts.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class CallerFactsSourceIT {

    private static final String GRANTED_SLUG = "facts-granted";
    private static final UUID GRANTED_SCOPE =
        UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf71");
    private static final String OTHER_SLUG = "facts-other";
    private static final UUID OTHER_SCOPE =
        UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf72");
    private static final String TYPE = "sized";
    private static final String RIGHT = "elsewhere.value.reveal";

    /** A value of the items, which a failed call must not carry. */
    private static final BigDecimal SIZE = new BigDecimal("7319.25");

    /** The profile that enables the source granting a right in one scope and the recording filter. */
    public static class ScopedFacts implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(ScopedCallerFactsSource.class, ListingReadFilter.class);
        }
    }

    /** Whether the scopes and items are staged, once for the class. */
    private static boolean staged;
    private static Response grantedItem;
    private static Response otherItem;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;
    @Inject ScopedCallerFactsSource source;
    @Inject ListingReadFilter filter;

    @BeforeEach
    void twoScopesTheCallerSees() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        for (Map.Entry<String, UUID> scope : Map.of(GRANTED_SLUG, GRANTED_SCOPE,
                OTHER_SLUG, OTHER_SCOPE).entrySet()) {
            SurfaceFixture.publishScope(scope.getKey(), scope.getValue(), "project", false);
            for (String view : Selector.VIEWS) {
                selectors.open(scope.getValue(), view);
            }
        }
        if (!staged) {
            for (Map.Entry<String, UUID> scope : Map.of(GRANTED_SLUG, GRANTED_SCOPE,
                    OTHER_SLUG, OTHER_SCOPE).entrySet()) {
                // name, rank, actionable, in_progress, closed, successful
                vocabulary.declareStatus(scope.getValue(), "open", 1, true, false, false, false);
                vocabulary.declareStatus(scope.getValue(), "done", 2, false, false, true, true);
                workstreams.requireDefault(scope.getValue());
                ControlFields.inForce(scope.getKey(), TYPE,
                    Schemas.version(Schemas.optional("size", "number")));
            }
            grantedItem = intake(GRANTED_SLUG);
            intake(GRANTED_SLUG);
            intake(GRANTED_SLUG);
            otherItem = intake(OTHER_SLUG);
            intake(OTHER_SLUG);
            staged = true;
        }
        source.reset();
        source.grantIn(GRANTED_SCOPE);
        filter.reset();
    }

    @Test
    void the_read_of_an_item_tells_the_filter_the_right_in_its_scope_alone() {
        Response granted = given().get(path(GRANTED_SLUG, grantedItem));
        assertThat(granted.statusCode()).as(granted.asString()).isEqualTo(200);
        assertThat(source.asked()).as("asked once, for the scope of the call")
            .containsExactly(GRANTED_SCOPE);

        source.reset();
        source.grantIn(GRANTED_SCOPE);
        Response other = given().get(path(OTHER_SLUG, otherItem));
        assertThat(other.statusCode()).as(other.asString()).isEqualTo(200);
        assertThat(source.asked()).containsExactly(OTHER_SCOPE);

        assertThat(filter.answeredCalls()).hasSize(2);
        assertThat(filter.answeredCalls().get(0).caller().rights())
            .as("the item of the scope the right is granted in: the filter sees it")
            .contains(RIGHT);
        assertThat(filter.answeredCalls().get(1).caller().rights())
            .as("the item of the other scope the caller sees: the filter does not")
            .doesNotContain(RIGHT);
        assertThat(filter.answeredCalls()).extracting(asked -> asked.caller().subject())
            .as("both told the caller's subject")
            .containsOnly(SurfaceFixture.MEMBER);
    }

    @Test
    void a_listing_asks_the_source_once_for_its_scope_however_many_values_it_answers() {
        Response granted = given().get(collection(GRANTED_SLUG));
        assertThat(granted.statusCode()).as(granted.asString()).isEqualTo(200);
        assertThat(source.asked()).as("once for the listing of three items")
            .containsExactly(GRANTED_SCOPE);
        assertThat(filter.answeredCalls()).as("a value per item").hasSize(3)
            .allSatisfy(asked -> assertThat(asked.caller().rights()).contains(RIGHT));

        source.reset();
        source.grantIn(GRANTED_SCOPE);
        filter.reset();
        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_query", Map.of(
            "scope", OTHER_SLUG, "selector", Selector.ITEM)));
        assertThat((List<?>) overMcp.get("objects")).hasSize(2);
        assertThat(source.asked()).as("once for the listing of two items over MCP")
            .containsExactly(OTHER_SCOPE);
        assertThat(filter.answeredCalls()).hasSize(2)
            .allSatisfy(asked -> assertThat(asked.caller().rights()).doesNotContain(RIGHT));
    }

    @Test
    void a_source_that_answers_no_facts_fails_the_call_carrying_no_value() {
        source.arm(ScopedCallerFactsSource.Defect.NULL);
        assertFailedWithoutValue(given().get(path(GRANTED_SLUG, grantedItem)));
    }

    @Test
    void a_source_that_answers_another_subject_fails_the_call_carrying_no_value() {
        source.arm(ScopedCallerFactsSource.Defect.OTHER_SUBJECT);
        assertFailedWithoutValue(given().get(collection(GRANTED_SLUG)));
        assertThat(filter.answeredCalls()).as("the filter was asked nothing").isEmpty();
    }

    private static void assertFailedWithoutValue(Response failed) {
        assertThat(failed.statusCode()).as(failed.asString()).isEqualTo(500);
        assertThat(failed.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
        assertThat(failed.asString()).as("nothing of the answer and nothing of the facts")
            .doesNotContain(SIZE.toPlainString()).doesNotContain("someone-else")
            .doesNotContain(RIGHT);
    }

    private static String collection(String slug) {
        return "/api/" + slug + "/" + Selector.ITEM;
    }

    private static String path(String slug, Response item) {
        String address = item.jsonPath().getString("address");
        return collection(slug) + "/" + address.substring(address.lastIndexOf('/') + 1);
    }

    private static Response intake(String slug) {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an intake", "status", "open", "type", TYPE,
                "values", Map.of("size", SIZE)))
            .post(collection(slug) + "?submit=true");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created;
    }
}
