/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.domain.ItemService;
import ai.kumbuka.worklist.domain.ItemTypeService;
import ai.kumbuka.worklist.domain.Schemas;
import ai.kumbuka.worklist.domain.ScopeSettingService;
import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.SelectorRegistry;
import ai.kumbuka.worklist.domain.VocabularyRegistry;
import ai.kumbuka.worklist.domain.WorkstreamService;
import ai.kumbuka.worklist.fixture.LogLines;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import ai.kumbuka.worklist.tenancy.TenantContext;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A listing of items filtered and sorted by their control fields (REA-0019 D7,
 * D9; REA-0026 D16; DEC-0056/C21 to C23): the key {@code fields.<name>} in the
 * existing argument {@code filter} and in the existing argument {@code sort},
 * each rule of D9 a case of its own, over REST and over MCP.
 *
 * <p>The scope declares two item types. {@code alpha} declares one field of a
 * single value and one list of each type of the community part, and the number
 * {@code mixed}; {@code bravo} declares the number {@code size} as alpha does,
 * the list of texts {@code tags} as alpha does, and {@code mixed} as a text. The
 * items, by title:
 * <ul>
 *   <li>A1: every single value of alpha, a list of every type, mixed 7;</li>
 *   <li>A2: size 3, level low, tags y, counts 2, mixed 8;</li>
 *   <li>A3: no value at all;</li>
 *   <li>A4: size 5;</li>
 *   <li>B1: size 4, tags x, mixed "7";</li>
 *   <li>B2: mixed "x7";</li>
 *   <li>D1: a draft of alpha whose workspace holds size 5, which is no value in force.</li>
 * </ul>
 * A second scope of this tenant and the same scope of another tenant each hold
 * an item of alpha with size 5 and tags x, which no answer here may carry.
 *
 * <p>The values a refusal is provoked with are sentinels no other text of the
 * service holds, so that an answer or a log line that carries one is found by
 * the sentinel alone.
 *
 * <h2>The red probe</h2>
 *
 * Against the service before the listing by control fields, every filter by
 * {@code fields.<name>} is refused as {@code PREDICATE_UNKNOWN} naming {@code
 * filter} and every sort by one as {@code SORT_UNDECLARED}: the cases that
 * filter or sort fail, those of an unknown name and of a sort by a list pass by
 * accident and are named as such in the return of the change.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class FieldListingIT {

    private static final String SERVICE_CATEGORY = "ai.kumbuka.worklist";

    private static final String SLUG = "field-listing";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf12");
    private static final String OTHER_SLUG = "field-listing-other";
    private static final UUID OTHER_SCOPE =
        UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf13");
    private static final UUID OTHER_TENANT =
        UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf14");

    private static final String ALPHA = "alpha";
    private static final String BRAVO = "bravo";

    private static final String UNKNOWN = "sentinel_listing_field";
    private static final String UNREADABLE = "sentinel-listing-value";

    /** The titles of the items of the scope, in the order of their numbers. */
    private static final List<String> TITLES = List.of("A1", "A2", "A3", "A4", "B1", "B2", "D1");

    /** Whether the items are staged, once for the class. */
    private static boolean staged;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;
    @Inject ScopeSettingService settings;
    @Inject ItemTypeService types;
    @Inject ItemService items;
    @Inject TenantContext tenants;

    @BeforeEach
    void theItemsOfTwoTypes() throws Exception {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        for (Map.Entry<String, UUID> scope : Map.of(SLUG, SCOPE, OTHER_SLUG, OTHER_SCOPE)
                .entrySet()) {
            SurfaceFixture.publishScope(scope.getKey(), scope.getValue(), "project", false);
            open(scope.getValue());
        }
        if (staged) {
            return;
        }
        ControlFields.inForce(SLUG, ALPHA, alpha());
        ControlFields.inForce(SLUG, BRAVO, bravo());
        intake(SLUG, "A1", ALPHA, a1());
        intake(SLUG, "A2", ALPHA, values("size", 3, "level", "low", "tags", List.of("y"),
            "counts", List.of(2), "mixed", 8));
        intake(SLUG, "A3", ALPHA, values());
        intake(SLUG, "A4", ALPHA, values("size", 5));
        intake(SLUG, "B1", BRAVO, values("size", 4, "tags", List.of("x"), "mixed", "7"));
        intake(SLUG, "B2", BRAVO, values("mixed", "x7"));
        Response draft = given().contentType(ContentType.JSON)
            .body(Map.of("title", "D1", "type", ALPHA, "values", values("size", 5)))
            .post("/api/" + SLUG + "/" + Selector.ITEM);
        assertThat(draft.statusCode()).as(draft.asString()).isEqualTo(201);

        ControlFields.inForce(OTHER_SLUG, ALPHA, alpha());
        intake(OTHER_SLUG, "elsewhere", ALPHA, values("size", 5, "tags", List.of("x")));

        try (AutoCloseable inOther = tenants.bind(OTHER_TENANT)) {
            settings.create(SCOPE, Map.of());
            open(SCOPE);
            Schemas.inForce(types, SCOPE, ALPHA, alpha());
            items.create(SCOPE, "probe-subject", Map.of("title", "another tenant",
                "status", "open", "type", ALPHA,
                "values", values("size", 5, "tags", List.of("x"))), true);
        }
        staged = true;
    }

    // ====================================================================
    // A filter on a single value and on a list, of each type
    // ====================================================================

    @Test
    void a_filter_on_a_single_value_of_each_type_answers_the_items_whose_value_in_force_equals_it() {
        Map<String, String> filters = new LinkedHashMap<>();
        filters.put("size", "5");
        filters.put("flag", "true");
        filters.put("due", "2026-03-01");
        filters.put("level", "high");
        filters.put("note", "n1");
        filters.put("link", "document://acme/1");
        filters.put("key", "vault:k1");
        filters.forEach((field, value) -> {
            List<String> expected = "size".equals(field) ? List.of("A1", "A4") : List.of("A1");
            assertThat(rest(Map.of("filter.fields." + field, value)))
                .as("fields.%s over REST", field).isEqualTo(expected);
        });
        assertThat(mcp(Map.of("fields.size", 5), null, null))
            .as("a number as JSON carries it, over MCP").containsExactly("A1", "A4");
        assertThat(mcp(Map.of("fields.flag", true), null, null)).containsExactly("A1");
    }

    @Test
    void a_filter_on_a_list_of_each_type_answers_the_items_whose_list_in_force_holds_the_value() {
        Map<String, String> filters = new LinkedHashMap<>();
        filters.put("tags", "y");
        filters.put("counts", "2");
        filters.put("days", "2026-01-02");
        filters.put("levels", "low");
        filters.put("flags", "true");
        filters.put("links", "document://acme/2");
        filters.put("keys", "vault:a");
        filters.forEach((field, value) -> {
            List<String> expected = List.of("tags", "counts").contains(field)
                ? List.of("A1", "A2") : List.of("A1");
            assertThat(rest(Map.of("filter.fields." + field, value)))
                .as("fields.%s over REST", field).isEqualTo(expected);
        });
        assertThat(rest(Map.of("filter.fields.tags", "x")))
            .as("a list of the same name and type in two item types: each item asked")
            .containsExactly("A1", "B1");
        assertThat(mcp(Map.of("fields.counts", 2), null, null)).containsExactly("A1", "A2");
    }

    @Test
    void a_name_two_types_declare_with_different_types_is_compared_on_each_item_in_its_own_type() {
        assertThat(rest(Map.of("filter.fields.mixed", "7")))
            .as("7 as the number of alpha and as the text of bravo").containsExactly("A1", "B1");
        assertThat(rest(Map.of("filter.fields.mixed", "x7")))
            .as("a text no number reads: the text of bravo alone").containsExactly("B2");
        assertThat(rest(Map.of("filter.fields.mixed", "8"))).containsExactly("A2");
        assertThat(mcp(Map.of("fields.mixed", 7), null, null))
            .as("a JSON number is no text: the number of alpha alone").containsExactly("A1");
        assertThat(mcp(Map.of("fields.mixed", "7"), null, null))
            .as("a JSON string read as a number and as a text").containsExactly("A1", "B1");
    }

    @Test
    void filters_combine_and_an_item_without_the_value_or_the_field_matches_none() {
        assertThat(rest(Map.of("filter.fields.size", "5", "filter.fields.tags", "x")))
            .as("two filters combine by AND").containsExactly("A1");
        assertThat(rest(Map.of("filter.fields.note", "n2")))
            .as("a value nobody holds answers no item").isEmpty();
        assertThat(rest(Map.of("filter.fields.flag", "false")))
            .as("A3, which holds no flag, and B1, whose type declares none, match no filter")
            .isEmpty();
    }

    // ====================================================================
    // Refusals
    // ====================================================================

    @Test
    void a_name_no_version_declares_is_refused_as_predicate_unknown_without_the_name() {
        Response rest = given().queryParam("filter.fields." + UNKNOWN, UNREADABLE)
            .get(collection());
        assertThat(rest.statusCode()).as(rest.asString()).isEqualTo(422);
        assertThat(rest.jsonPath().getString("reason")).isEqualTo("PREDICATE_UNKNOWN");
        assertThat(rest.jsonPath().getList("data.offenders", String.class))
            .as("the argument is named").containsExactly("filter");
        assertThat(rest.jsonPath().getList("data.accepts", String.class))
            .as("among the filters accepted, the fields the versions declare")
            .contains("filter.fields.size", "filter.fields.mixed", "filter.fields.tags");
        assertThat(rest.asString()).doesNotContain(UNKNOWN).doesNotContain(UNREADABLE);

        Response mcp = Mcp.call("worklist_query", Map.of("scope", SLUG,
            "selector", Selector.ITEM, "filter", Map.of("fields." + UNKNOWN, UNREADABLE)));
        assertThat(Mcp.reason(mcp)).isEqualTo("PREDICATE_UNKNOWN");
        assertThat(mcp.asString()).doesNotContain(UNKNOWN).doesNotContain(UNREADABLE);
    }

    @Test
    void a_value_no_declaring_field_can_read_is_refused_as_argument_invalid_naming_the_field() {
        for (String field : List.of("due", "size", "level", "days", "flag")) {
            Response rest = given().queryParam("filter.fields." + field, UNREADABLE)
                .get(collection());
            assertThat(rest.statusCode()).as("fields.%s: %s", field, rest.asString())
                .isEqualTo(400);
            assertThat(rest.jsonPath().getString("reason")).isEqualTo("ARGUMENT_INVALID");
            assertThat(rest.jsonPath().getList("data.offenders", String.class))
                .containsExactly("filter.fields." + field);
            assertThat(rest.asString()).doesNotContain(UNREADABLE);
        }
        Response mcp = Mcp.call("worklist_query", Map.of("scope", SLUG,
            "selector", Selector.ITEM, "filter", Map.of("fields.due", UNREADABLE)));
        assertThat(Mcp.reason(mcp)).isEqualTo("ARGUMENT_INVALID");
        assertThat(mcp.asString()).doesNotContain(UNREADABLE);
    }

    @Test
    void a_sort_by_a_list_or_by_fields_of_different_or_unsortable_types_is_refused() {
        assertSortRefused("fields.tags", List.of("sort", "fields.tags"));
        assertSortRefused("fields.counts", List.of("sort", "fields.counts"));
        assertSortRefused("fields.mixed", List.of("sort"));
        assertSortRefused("fields.note", List.of("sort"));
        assertSortRefused("fields." + UNKNOWN, List.of("sort"));
        assertThat(Mcp.reason(Mcp.call("worklist_query", Map.of("scope", SLUG,
            "selector", Selector.ITEM, "sort", "fields.tags")))).isEqualTo("SORT_UNDECLARED");
    }

    private static void assertSortRefused(String sort, List<String> offenders) {
        Response refused = given().queryParam("sort", sort).get(collection());
        assertThat(refused.statusCode()).as("%s: %s", sort, refused.asString()).isEqualTo(400);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("SORT_UNDECLARED");
        assertThat(refused.jsonPath().getList("data.offenders", String.class))
            .as(sort).containsExactlyElementsOf(offenders);
        assertThat(refused.asString()).doesNotContain(UNKNOWN);
    }

    @Test
    void a_log_capture_across_the_refusals_holds_the_service_line_and_no_value() {
        List<String> lines = LogLines.everyLine(SERVICE_CATEGORY, () -> {
            a_name_no_version_declares_is_refused_as_predicate_unknown_without_the_name();
            a_value_no_declaring_field_can_read_is_refused_as_argument_invalid_naming_the_field();
            a_sort_by_a_list_or_by_fields_of_different_or_unsortable_types_is_refused();
        });
        for (String reason : List.of("PREDICATE_UNKNOWN", "ARGUMENT_INVALID", "SORT_UNDECLARED")) {
            assertThat(lines).as("the capture saw the service's line \"refusal: %s\"", reason)
                .anyMatch(line -> line.contains("refusal: " + reason));
        }
        assertThat(lines).as("no line carries a value or a name sent")
            .noneMatch(line -> line.contains(UNREADABLE) || line.contains(UNKNOWN));
    }

    // ====================================================================
    // The sort
    // ====================================================================

    @Test
    void a_sort_by_a_field_puts_the_items_without_a_value_last_in_either_direction() {
        assertThat(rest(Map.of("sort", "fields.size")))
            .as("by size, then by number; then those without a value, by number")
            .containsExactly("A2", "B1", "A1", "A4", "A3", "B2", "D1");
        assertThat(rest(Map.of("sort", "fields.size", "direction", "desc")))
            .as("descending, and those without a value still last")
            .containsExactly("A4", "A1", "B1", "A2", "D1", "B2", "A3");
        assertThat(mcp(null, "fields.size", "desc"))
            .containsExactly("A4", "A1", "B1", "A2", "D1", "B2", "A3");
        assertThat(rest(Map.of("sort", "fields.level")))
            .as("a choice by the place of its value in the enumeration")
            .startsWith("A2", "A1");
        assertThat(rest(Map.of("sort", "fields.due", "filter.fields.size", "5")))
            .as("a sort and a filter together").containsExactly("A1", "A4");
    }

    @Test
    void the_pages_of_a_sort_by_a_field_walk_the_listing_once_across_the_items_without_a_value() {
        for (String direction : List.of("asc", "desc")) {
            List<String> walked = new ArrayList<>();
            String after = null;
            int pages = 0;
            do {
                Map<String, Object> query = new LinkedHashMap<>();
                query.put("sort", "fields.size");
                query.put("direction", direction);
                query.put("page_size", 2);
                if (after != null) {
                    query.put("after", after);
                }
                Response page = given().queryParams(query).get(collection());
                assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
                walked.addAll(page.jsonPath().getList("objects.fields.title", String.class));
                after = page.jsonPath().getString("next_cursor");
                pages++;
            } while (after != null && pages < 10);
            assertThat(walked).as("%s, by pages of two", direction)
                .isEqualTo(rest(Map.of("sort", "fields.size", "direction", direction)));
        }
    }

    // ====================================================================
    // A cursor belongs to one request, whatever the spelling of its values
    // ====================================================================

    @Test
    void a_cursor_continues_the_same_filter_written_in_another_spelling_of_its_value() {
        Response first = given().queryParam("filter.fields.size", "5").queryParam("page_size", 1)
            .get(collection());
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(200);
        assertThat(first.jsonPath().getList("objects.fields.title", String.class))
            .containsExactly("A1");
        String cursor = first.jsonPath().getString("next_cursor");
        assertThat(cursor).as("A4 follows").isNotNull();
        for (String spelling : List.of("+5", " 5 ", "5.0", "5.00")) {
            Response next = given().queryParam("filter.fields.size", spelling)
                .queryParam("page_size", 1).queryParam("after", cursor).get(collection());
            assertThat(next.statusCode()).as("the cursor of 5 under %s: %s", spelling,
                next.asString()).isEqualTo(200);
            assertThat(next.jsonPath().getList("objects.fields.title", String.class))
                .as("under %s", spelling).containsExactly("A4");
        }

        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_query", Map.of("scope", SLUG,
            "selector", Selector.ITEM, "page_size", 1, "filter", Map.of("fields.size", 5))));
        Map<String, Object> continued = Mcp.answer(Mcp.call("worklist_query", Map.of(
            "scope", SLUG, "selector", Selector.ITEM, "page_size", 1,
            "filter", Map.of("fields.size", "5.0"), "after", overMcp.get("next_cursor"))));
        assertThat(String.valueOf(continued.get("objects")))
            .as("the cursor of the JSON number 5 under the text 5.0 over MCP").contains("A4");

        String ofText = given().queryParam("filter.fields.mixed", "7").queryParam("page_size", 1)
            .get(collection()).jsonPath().getString("next_cursor");
        assertThat(ofText).as("B1 follows A1").isNotNull();
        Response foreign = given().queryParam("filter.fields.mixed", "7.0")
            .queryParam("page_size", 1).queryParam("after", ofText).get(collection());
        assertThat(foreign.statusCode()).as(foreign.asString()).isEqualTo(400);
        assertThat(foreign.jsonPath().getString("reason"))
            .as("7.0 is the number 7 of alpha but another text of bravo: another request")
            .isEqualTo("CURSOR_FOREIGN");
    }

    // ====================================================================
    // Mechanics
    // ====================================================================

    /** The titles of the items a REST listing answers, in its order. */
    private static List<String> rest(Map<String, String> query) {
        Response listed = given().queryParams(query).queryParam("page_size", 200)
            .get(collection());
        assertThat(listed.statusCode()).as("%s: %s", query, listed.asString()).isEqualTo(200);
        List<String> titles = listed.jsonPath().getList("objects.fields.title", String.class);
        assertThat(titles).as("only items of this scope and this tenant")
            .allMatch(TITLES::contains);
        return titles;
    }

    /** The titles of the items an MCP listing answers, in its order. */
    @SuppressWarnings("unchecked")
    private static List<String> mcp(Map<String, Object> filter, String sort, String direction) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("scope", SLUG);
        arguments.put("selector", Selector.ITEM);
        arguments.put("page_size", 200);
        if (filter != null) {
            arguments.put("filter", filter);
        }
        if (sort != null) {
            arguments.put("sort", sort);
        }
        if (direction != null) {
            arguments.put("direction", direction);
        }
        Map<String, Object> answer = Mcp.answer(Mcp.call("worklist_query", arguments));
        List<String> titles = new ArrayList<>();
        for (Map<String, Object> object : (List<Map<String, Object>>) answer.get("objects")) {
            titles.add(String.valueOf(((Map<String, Object>) object.get("fields")).get("title")));
        }
        assertThat(titles).allMatch(TITLES::contains);
        return titles;
    }

    private void open(UUID scope) {
        for (String view : Selector.VIEWS) {
            selectors.open(scope, view);
        }
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(scope, "open", 1, true, false, false, false);
        workstreams.requireDefault(scope);
    }

    private static String collection() {
        return "/api/" + SLUG + "/" + Selector.ITEM;
    }

    private static void intake(String slug, String title, String type,
                               Map<String, Object> values) {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", title, "type", type, "values", values))
            .post("/api/" + slug + "/" + Selector.ITEM + "?submit=true");
        assertThat(created.statusCode()).as("%s: %s", title, created.asString()).isEqualTo(201);
    }

    /** Every single value of alpha, a list of every type, and mixed 7. */
    private static Map<String, Object> a1() {
        Map<String, Object> values = values("size", 5, "flag", true, "due", "2026-03-01",
            "level", "high", "note", "n1", "link", "document://acme/1", "key", "vault:k1");
        values.putAll(values("tags", List.of("x", "y"), "counts", List.of(1, 2),
            "days", List.of("2026-01-02"), "levels", List.of("low"), "flags", List.of(true),
            "links", List.of("document://acme/2"), "keys", List.of("vault:a"), "mixed", 7));
        return values;
    }

    private static Map<String, Object> alpha() {
        return Schemas.version(List.of(
                Schemas.optional("size", "number"),
                Schemas.optional("flag", "boolean"),
                Schemas.optional("due", "date"),
                Schemas.field("level", "choice", false, false, "level"),
                Schemas.optional("note", "text"),
                Schemas.optional("link", "ref"),
                Schemas.optional("key", "secret_ref"),
                Schemas.field("tags", "text", true, false, null),
                Schemas.field("counts", "number", true, false, null),
                Schemas.field("days", "date", true, false, null),
                Schemas.field("levels", "choice", true, false, "level"),
                Schemas.field("flags", "boolean", true, false, null),
                Schemas.field("links", "ref", true, false, null),
                Schemas.field("keys", "secret_ref", true, false, null),
                Schemas.optional("mixed", "number")),
            List.of(Schemas.enumeration("level", "low", "high")));
    }

    private static Map<String, Object> bravo() {
        return Schemas.version(Schemas.optional("size", "number"),
            Schemas.field("tags", "text", true, false, null),
            Schemas.optional("mixed", "text"));
    }

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return values;
    }
}
