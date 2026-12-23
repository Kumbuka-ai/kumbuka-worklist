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
import ai.kumbuka.worklist.tenancy.StoreRows;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The community build answers with its defaults (DEC-0060/C11; REA-0026 D26):
 * where no profile enables an alternative, the type check, the read filter
 * and the additional store the service is handed are the three community
 * defaults, and no double of the test tree; and the community type check
 * refuses a field of the type record or versioned_ref at {@code define},
 * naming its entry by {@code fields.schema[<i>]}, and writes nothing. That it
 * refuses a value of either type at every write is held by case K10 of
 * {@code ControlFieldConformanceIT}.
 *
 * <p>The community filter lets every field be listed by (REA-0019 D15): a
 * listing by control fields answers as it did before the listing question,
 * and its refusals keep their order -- an undeclared name, then a value no
 * field reads, then a cursor of another filter, then a sort, then a value of
 * the scope's vocabulary. Every other answer of {@code query} stands in
 * {@code FieldListingIT}, {@code QueryNarrowingIT} and
 * {@code QueryRefusalWordingIT}, unchanged.
 *
 * <p>The same check of the injected parts under the profile that enables the
 * doubles finds the doubles; that is its red state, observed on every build by
 * {@link ReplaceablePartsIT}.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class CommunityDefaultsIT {

    private static final String SLUG = "community-defaults";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf06");

    @Inject ControlFieldTypeCheck typeCheck;
    @Inject ControlFieldReadFilter readFilter;
    @Inject ControlFieldAdditionalStorage storage;
    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;

    @Test
    void the_parts_injected_are_the_three_community_defaults() {
        assertThat(List.of(ClientProxy.unwrap(typeCheck).getClass(),
                ClientProxy.unwrap(readFilter).getClass(),
                ClientProxy.unwrap(storage).getClass()))
            .as("the ordinary build carries the community defaults, and no double")
            .containsExactly(CommunityControlFieldTypeCheck.class,
                CommunityControlFieldReadFilter.class,
                CommunityControlFieldAdditionalStorage.class);
    }

    @Test
    void define_refuses_a_field_of_a_record_or_a_versioned_ref_naming_its_entry() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        selectors.open(SCOPE, Selector.ITEM);
        Response declared = ControlFields.declare(SLUG, "enterprise");
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);

        Map<String, Long> before = StoreRows.counts();
        for (String type : List.of("record", "versioned_ref")) {
            Response refused = ControlFields.define(SLUG, "enterprise", Map.of("schema", List.of(
                    ControlFields.field("plain", "text", false, false, null),
                    ControlFields.field("zz_enterprise_field", type, false, false, null)),
                "enumerations", List.of()));
            assertThat(refused.statusCode()).as("%s: %s", type, refused.asString())
                .isEqualTo(400);
            assertThat(refused.jsonPath().getString("reason")).as(type)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(refused.jsonPath().getList("data.offenders", String.class))
                .as("%s is named by the position of its entry", type)
                .containsExactly("fields.schema[1]");
            assertThat(refused.asString()).as("and not by the name sent")
                .doesNotContain("zz_enterprise_field");
        }
        assertThat(StoreRows.counts()).as("no refused define wrote anything").isEqualTo(before);

        Response defined = ControlFields.define(SLUG, "enterprise", Map.of("schema", List.of(
                ControlFields.field("plain", "text", false, false, null)),
            "enumerations", List.of()));
        assertThat(defined.statusCode())
            .as("RED STATE, observed: the same define without the enterprise field is taken: %s",
                defined.asString())
            .isEqualTo(200);
    }

    // -----------------------------------------------------------------------
    // The listing by control fields, under the community filter
    // -----------------------------------------------------------------------

    private static final String LISTING_SLUG = "community-listing";
    private static final UUID LISTING_SCOPE =
        UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf32");

    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    /** Whether the listing scope is staged, once for the class. */
    private static boolean listingStaged;

    private void aScopeWithItemsOfAType() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(LISTING_SLUG, LISTING_SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(LISTING_SCOPE, view);
        }
        if (listingStaged) {
            return;
        }
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(LISTING_SCOPE, "open", 1, true, false, false, false);
        workstreams.requireDefault(LISTING_SCOPE);
        ControlFields.inForce(LISTING_SLUG, "plain", Schemas.version(
            Schemas.optional("size", "number"), Schemas.field("tags", "text", true, false, null)));
        for (int size : List.of(5, 5, 6)) {
            Response created = given().contentType(ContentType.JSON)
                .body(Map.of("title", "size " + size, "status", "open", "type", "plain",
                    "values", Map.of("size", size, "tags", List.of("t"))))
                .post(listing() + "?submit=true");
            assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        }
        listingStaged = true;
    }

    @Test
    void the_community_filter_admits_a_listing_by_every_field_on_both_surfaces() {
        aScopeWithItemsOfAType();
        Response filtered = given().queryParam("filter.fields.size", "5").get(listing());
        assertThat(filtered.statusCode()).as(filtered.asString()).isEqualTo(200);
        assertThat(filtered.jsonPath().getList("objects.fields.title", String.class))
            .containsExactly("size 5", "size 5");
        Response sorted = given().queryParam("sort", "fields.size").queryParam("direction", "desc")
            .get(listing());
        assertThat(sorted.statusCode()).as(sorted.asString()).isEqualTo(200);
        assertThat(sorted.jsonPath().getList("objects.fields.title", String.class))
            .containsExactly("size 6", "size 5", "size 5");
        Response overMcp = Mcp.call("worklist_query", Map.of("scope", LISTING_SLUG,
            "selector", Selector.ITEM, "filter", Map.of("fields.tags", "t"),
            "sort", "fields.size"));
        assertThat((List<?>) Mcp.answer(overMcp).get("objects")).hasSize(3);
    }

    @Test
    void the_refusals_of_a_listing_by_fields_keep_their_order() {
        aScopeWithItemsOfAType();
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("filter.fields.no_such_field", "x");
        query.put("filter.fields.size", "unreadable");
        query.put("sort", "fields.tags");
        assertRefused(query, "PREDICATE_UNKNOWN", List.of("filter"));

        query.remove("filter.fields.no_such_field");
        assertRefused(query, "ARGUMENT_INVALID", List.of("filter.fields.size"));

        query.put("filter.fields.size", "5");
        assertRefused(query, "SORT_UNDECLARED", List.of("sort", "fields.tags"));

        query.put("sort", "fields.size");
        query.put("filter.status", "no_such_status");
        assertRefused(query, "VALUE_UNDECLARED", null);

        Response first = given().queryParam("filter.fields.size", "5").queryParam("page_size", 1)
            .get(listing());
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(200);
        String cursor = first.jsonPath().getString("next_cursor");
        assertThat(cursor).isNotNull();
        Map<String, Object> continued = new LinkedHashMap<>();
        continued.put("filter.fields.size", "6");
        continued.put("filter.status", "no_such_status");
        continued.put("after", cursor);
        assertRefused(continued, "CURSOR_FOREIGN", List.of("after"));

        continued.remove("filter.status");
        continued.put("sort", "fields.tags");
        assertRefused(continued, "CURSOR_FOREIGN", List.of("after"));
    }

    private static void assertRefused(Map<String, Object> query, String reason,
                                      @Nullable List<String> offenders) {
        Response refused = given().queryParams(query).get(listing());
        assertThat(refused.jsonPath().getString("reason")).as("%s: %s", query, refused.asString())
            .isEqualTo(reason);
        if (offenders != null) {
            assertThat(refused.jsonPath().getList("data.offenders", String.class))
                .as("%s", query).containsExactlyElementsOf(offenders);
        }
    }

    private static String listing() {
        return "/api/" + LISTING_SLUG + "/" + Selector.ITEM;
    }
}
