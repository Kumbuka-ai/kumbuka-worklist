/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.contract;

import ai.kumbuka.worklist.domain.Acting;
import ai.kumbuka.worklist.domain.ItemService;
import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.SelectorRegistry;
import ai.kumbuka.worklist.domain.VocabularyRegistry;
import ai.kumbuka.worklist.domain.WorkstreamService;
import ai.kumbuka.worklist.surface.Mcp;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import jakarta.inject.Inject;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;

/**
 * The conflict token of an object stands at the top of every answer about it
 * (C6.1), which the conformance kit measures (wire.AnswerShapeConformanceProbe).
 * Until the breaking step this service carries it inside {@code fields} as
 * well, for the callers that read it there, and the two are the same value: on
 * an answer about one object over both surfaces, and on every listing entry.
 * This transition is this service's alone, and leaves with that step.
 *
 * <p>RED STATE, recorded 2026-10-29 for the integration test these cases are
 * taken from ({@code AnswerShapeConformanceIT}), against {@code 0fb4862}: the
 * answer about one object and every listing entry turned red for the absent
 * top-level {@code conflict_token}, the comparison of the two places with it.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class FieldsTokenTransitionIT {

    private static final String SCOPE = "fields-token";
    private static final UUID SCOPE_ID = UUID.fromString("3c5e7a9b-1d2f-4a6c-8e0b-2f4d6a8c0e1b");

    private static boolean staged;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;
    @Inject ItemService items;

    @BeforeEach
    void stageOnce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        if (!staged) {
            SurfaceFixture.publishScope(SCOPE, SCOPE_ID, "project", false);
            selectors.open(SCOPE_ID, Selector.ITEM);
            vocabulary.declareStatus(SCOPE_ID, "open", 1, true, false, false, false);
            workstreams.requireDefault(SCOPE_ID);
            for (int i = 0; i < 2; i++) {
                items.create(SCOPE_ID,
                        Acting.creating("probe-subject"), Map.of("title", "listed " + i, "status", "open"));
            }
            staged = true;
        }
    }

    @Test
    void an_answer_about_one_object_carries_the_token_in_fields_as_at_the_top() {
        Map<String, Object> created = Mcp.answer(Mcp.call("worklist_create", Map.of(
            "scope", SCOPE, "selector", Selector.ITEM,
            "fields", Map.of("title", "an object", "status", "open"))));
        String address = String.valueOf(created.get("address"));
        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_read", Map.of("address", address)));
        Map<String, Object> overRest = given()
            .get("/api/" + address.substring("worklist://".length())).jsonPath().getMap("$");

        SoftAssertions soft = new SoftAssertions();
        for (Map<String, Object> answer : List.of(created, overMcp, overRest)) {
            assertSameToken(soft, answer);
        }
        soft.assertAll();
    }

    @Test
    void every_listing_entry_carries_the_token_in_fields_as_at_the_top() {
        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_query", Map.of(
            "scope", SCOPE, "selector", Selector.ITEM)));
        Map<String, Object> overRest = given()
            .get("/api/" + SCOPE + "/" + Selector.ITEM).jsonPath().getMap("$");

        SoftAssertions soft = new SoftAssertions();
        for (Map<String, Object> page : List.of(overMcp, overRest)) {
            List<Map<String, Object>> objects = objects(page);
            soft.assertThat(objects).as("the scope holds the staged items").isNotEmpty();
            objects.forEach(entry -> assertSameToken(soft, entry));
        }
        soft.assertAll();
    }

    @SuppressWarnings("unchecked")
    private static void assertSameToken(SoftAssertions soft, Map<String, Object> answer) {
        Object inFields = answer.get("fields") instanceof Map<?, ?> fields
            ? ((Map<String, Object>) fields).get("conflict_token") : null;
        soft.assertThat(inFields).as("the token inside fields: %s", answer).isNotNull();
        soft.assertThat(inFields).as("the same token at the top and inside fields: %s", answer)
            .isEqualTo(answer.get("conflict_token"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> objects(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("objects");
    }
}
