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
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeAll;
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
 * The due date and the three filters by it on both surfaces, REST and MCP:
 * a day written on one surface reads back as the same day on the other, each
 * filter answers the same items on both, and a value of another form is
 * refused on both, naming the argument.
 *
 * <p>The surface reads the service's own clock, so the listing is staged with
 * days far from any day the checks run on: 2020 for what is overdue, 2099 for
 * what is due later. Every day and expectation is a literal written here from
 * the order.
 *
 * <p>Claimed, not seen: this class needs Docker and runs in the checks of the
 * pull request. With {@code BY_DUE_UNTIL} compared by {@code <} in place of
 * {@code <=} ({@code ItemRepository.narrow}), the case of {@code due_until}
 * turns red on both surfaces, the item due on the bound day missing.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class DueDateSurfaceIT {

    /** The scope the writes go to. */
    private static final String WRITES = "due-date-writes";
    private static final UUID WRITES_ID = UUID.fromString("00000000-0000-0000-0000-0000000002d1");

    /** The scope of the staged listing, which nothing else writes to. */
    private static final String LISTING = "due-date-listing";
    private static final UUID LISTING_ID = UUID.fromString("00000000-0000-0000-0000-0000000002d2");

    private static final String OPEN = "due-open";
    private static final String DONE = "due-done";

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;

    /** The numbers of the staged listing, by title. */
    private static Map<String, Long> staged;

    @BeforeAll
    static void stage() {
        SurfaceFixture.stage();
        SurfaceFixture.publishEmptyScope(WRITES, WRITES_ID);
        SurfaceFixture.publishEmptyScope(LISTING, LISTING_ID);
    }

    @BeforeEach
    void openTheScopes() {
        SurfaceFixture.asMember(identity);
        for (UUID scope : List.of(WRITES_ID, LISTING_ID)) {
            selectors.open(scope, Selector.ITEM);
            if (vocabulary.statusByName(scope, OPEN).isEmpty()) {
                vocabulary.declareStatus(scope, OPEN, 1, true, false, false, false);
                vocabulary.declareStatus(scope, DONE, 2, false, false, true, true);
            }
        }
        if (staged == null) {
            staged = stageListing();
        }
    }

    // ======================================================================
    // Written on one surface, read on the other
    // ======================================================================

    @Test
    void a_day_written_over_rest_reads_back_as_the_same_day_over_mcp() {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", "due over REST", "status", OPEN, "due_date", "2031-03-10"))
            .when().post(Submitted.restCreate(collectionIn(WRITES)));
        created.then().statusCode(201);
        assertThat(created.jsonPath().getString("fields.due_date")).isEqualTo("2031-03-10");
        long number = created.jsonPath().getLong("fields.number");

        assertThat(readOverMcp(number).get("due_date"))
            .as("MCP reads the day REST wrote").isEqualTo("2031-03-10");

        Response changed = given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + created.jsonPath().getString("fields.conflict_token") + "\"")
            .body(Map.of("due_date", "2031-04-01"))
            .when().patch(itemPath(WRITES, number));
        changed.then().statusCode(200);
        assertThat(readOverMcp(number).get("due_date")).isEqualTo("2031-04-01");
    }

    @Test
    void a_day_written_over_mcp_reads_back_as_the_same_day_over_rest_and_is_removed_there() {
        Map<String, Object> created = Submitted.createOverMcp(WRITES,
            Map.of("title", "due over MCP", "status", OPEN, "due_date", "2031-05-06"));
        long number = numberOf(created);
        assertThat(readOverRest(number).jsonPath().getString("fields.due_date"))
            .as("REST reads the day MCP wrote").isEqualTo("2031-05-06");

        Map<String, Object> changed = Mcp.answer(Mcp.call("worklist_update", Map.of(
            "address", created.get("address"),
            "conflict_token", readOverMcpAnswer(number).get("conflict_token"),
            "fields", Map.of("due_date", "2031-06-07"))));
        assertThat(fieldsOf(changed).get("due_date")).isEqualTo("2031-06-07");
        assertThat(readOverRest(number).jsonPath().getString("fields.due_date"))
            .isEqualTo("2031-06-07");

        Response removed = given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + readOverRest(number).jsonPath()
                .getString("fields.conflict_token") + "\"")
            .body(Map.of("due_date", ""))
            .when().patch(itemPath(WRITES, number));
        removed.then().statusCode(200);
        assertThat(readOverMcp(number))
            .as("an empty text removes the day; a property without a value is absent")
            .doesNotContainKey("due_date");
    }

    @Test
    void a_day_of_another_form_is_refused_on_both_surfaces_naming_the_field() {
        Response overRest = given().contentType(ContentType.JSON)
            .body(Map.of("title", "refused over REST", "status", OPEN, "due_date", "2031-02-30"))
            .when().post(Submitted.restCreate(collectionIn(WRITES)));
        assertThat(overRest.jsonPath().getString("reason")).isEqualTo("INVALID_VALUE");
        assertThat(overRest.jsonPath().getList("data.offenders", String.class))
            .containsExactly("fields.due_date");

        Map<String, Object> overMcp = Mcp.refusal(Mcp.call("worklist_create", Map.of(
            "scope", WRITES, "selector", Selector.ITEM,
            "fields", Map.of("title", "refused over MCP", "due_date", "10.03.2031"))));
        assertThat(overMcp.get("reason")).isEqualTo("INVALID_VALUE");
        assertThat(offendersOf(overMcp)).containsExactly("fields.due_date");
    }

    // ======================================================================
    // The filters, the same on both surfaces
    // ======================================================================

    @Test
    void due_until_answers_the_same_items_on_both_surfaces_the_bound_day_included() {
        assertBoth(Map.of("due_until", "2099-01-02"),
            "overdue, open", "overdue, closed", "due 1 January 2099", "due 2 January 2099");
    }

    @Test
    void due_from_and_both_bounds_answer_the_same_items_on_both_surfaces() {
        assertBoth(Map.of("due_from", "2099-01-02"), "due 2 January 2099", "due 3 January 2099");
        assertBoth(Map.of("due_from", "2099-01-01", "due_until", "2099-01-02"),
            "due 1 January 2099", "due 2 January 2099");
    }

    @Test
    void overdue_answers_the_same_items_on_both_surfaces() {
        assertBoth(Map.of("overdue", "true"), "overdue, open");
    }

    @Test
    void a_filter_value_of_another_form_is_refused_on_both_surfaces_naming_the_filter() {
        for (Map.Entry<String, String> wrong : Map.of("due_until", "2099-1-2",
                "due_from", "tomorrow", "overdue", "false").entrySet()) {
            Response overRest = given().queryParam("filter." + wrong.getKey(), wrong.getValue())
                .when().get(collectionIn(LISTING));
            assertThat(overRest.statusCode()).as("%s over REST", wrong).isEqualTo(400);
            assertThat(overRest.jsonPath().getString("reason")).isEqualTo("ARGUMENT_INVALID");
            assertThat(overRest.jsonPath().getList("data.offenders", String.class))
                .containsExactly("filter." + wrong.getKey());

            Map<String, Object> overMcp = Mcp.refusal(Mcp.call("worklist_query", Map.of(
                "scope", LISTING, "selector", Selector.ITEM,
                "filter", Map.of(wrong.getKey(), wrong.getValue()))));
            assertThat(overMcp.get("reason")).as("%s over MCP", wrong)
                .isEqualTo("ARGUMENT_INVALID");
            assertThat(offendersOf(overMcp)).containsExactly("filter." + wrong.getKey());
        }
    }

    // ======================================================================
    // Fixtures
    // ======================================================================

    /**
     * The listing: two items overdue in 2020, one of them closed; three due in
     * January 2099; one without a day.
     */
    private Map<String, Long> stageListing() {
        Map<String, Long> numbers = new LinkedHashMap<>();
        numbers.put("overdue, open", create("overdue, open", "2020-01-01"));
        long closed = create("overdue, closed", "2020-01-02");
        numbers.put("overdue, closed", closed);
        String token = readIn(LISTING, closed).jsonPath().getString("fields.conflict_token");
        given().contentType(ContentType.JSON).header("If-Match", "\"" + token + "\"")
            .body(Map.of("status", DONE))
            .when().post(itemPath(LISTING, closed) + ":close")
            .then().statusCode(200);
        numbers.put("due 1 January 2099", create("due 1 January 2099", "2099-01-01"));
        numbers.put("due 2 January 2099", create("due 2 January 2099", "2099-01-02"));
        numbers.put("due 3 January 2099", create("due 3 January 2099", "2099-01-03"));
        numbers.put("due on no day", create("due on no day", null));
        return numbers;
    }

    private static long create(String title, String dueDate) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("status", OPEN);
        if (dueDate != null) {
            body.put("due_date", dueDate);
        }
        Response created = given().contentType(ContentType.JSON).body(body)
            .when().post(Submitted.restCreate(collectionIn(LISTING)));
        created.then().statusCode(201);
        return created.jsonPath().getLong("fields.number");
    }

    /** The filter answers exactly the titles named, in number order, over REST and over MCP. */
    private static void assertBoth(Map<String, Object> filter, String... titles) {
        List<Long> expected = new ArrayList<>();
        for (String title : titles) {
            expected.add(staged.get(title));
        }
        var rest = given();
        for (Map.Entry<String, Object> entry : filter.entrySet()) {
            rest = rest.queryParam("filter." + entry.getKey(), entry.getValue());
        }
        Response overRest = rest.when().get(collectionIn(LISTING));
        assertThat(overRest.statusCode()).as(overRest.asString()).isEqualTo(200);
        assertThat(overRest.jsonPath().getList("objects.fields.number", Long.class))
            .as("%s over REST", filter).containsExactlyElementsOf(expected);

        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_query", Map.of(
            "scope", LISTING, "selector", Selector.ITEM, "filter", filter)));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> objects = (List<Map<String, Object>>) overMcp.get("objects");
        assertThat(objects.stream().map(DueDateSurfaceIT::numberOf).toList())
            .as("%s over MCP", filter).containsExactlyElementsOf(expected);
    }

    private static Response readOverRest(long number) {
        return readIn(WRITES, number);
    }

    private static Response readIn(String scope, long number) {
        return given().when().get(itemPath(scope, number));
    }

    private static Map<String, Object> readOverMcpAnswer(long number) {
        return Mcp.answer(Mcp.call("worklist_read", Map.of("address",
            "worklist://" + WRITES + "/" + Selector.ITEM + "/" + number)));
    }

    private static Map<String, Object> readOverMcp(long number) {
        return fieldsOf(readOverMcpAnswer(number));
    }

    private static String collectionIn(String scope) {
        return "/api/" + scope + "/" + Selector.ITEM;
    }

    private static String itemPath(String scope, long number) {
        return collectionIn(scope) + "/" + number;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fieldsOf(Map<String, Object> answer) {
        return (Map<String, Object>) answer.get("fields");
    }

    private static long numberOf(Map<String, Object> answer) {
        return ((Number) fieldsOf(answer).get("number")).longValue();
    }

    @SuppressWarnings("unchecked")
    private static List<String> offendersOf(Map<String, Object> refusal) {
        return (List<String>) ((Map<String, Object>) refusal.get("data")).get("offenders");
    }
}
