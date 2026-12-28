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
import ai.kumbuka.worklist.domain.SettableClock;
import ai.kumbuka.worklist.domain.VocabularyRegistry;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The due date of an item on both surfaces: a day set over one surface reads
 * back as the same day over the other, the three filters of a listing answer
 * exactly the matching items over REST and over MCP, over several pages, and a
 * day or a filter value of another form is refused naming its argument, on
 * both. A walk by {@code overdue} over midnight UTC answers what was overdue
 * on the day its first page began, and a cursor of it whose day is missing or
 * changed is refused naming {@code after} and no value.
 *
 * <p>The clock is the test's ({@link SettableClock}): today is 2031-03-10 in
 * UTC. Every expectation is a title, a day or a code written here. That the
 * cases of the filters turn red without the comparison in the store is a claim:
 * it needs a database, and was not run where the change was made; the bounds
 * themselves are seen red in {@code DueWindowTest}.
 */
@QuarkusTest
@TestProfile(SettableClock.Profile.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class DueDateSurfaceIT {

    /** The scope the writes of the cases go to. */
    private static final String WRITES = "due-date-writes";
    private static final UUID WRITES_ID = UUID.fromString("0d0e0a7e-0000-4000-8000-000000000001");

    /** The scope of the staged items the filters run against, staged once. */
    private static final String LISTED = "due-date-listed";
    private static final UUID LISTED_ID = UUID.fromString("0d0e0a7e-0000-4000-8000-000000000002");

    /** The scope of the walk over midnight, staged once. */
    private static final String MIDNIGHT = "due-date-midnight";
    private static final UUID MIDNIGHT_ID = UUID.fromString("0d0e0a7e-0000-4000-8000-000000000003");

    private static final Instant NOW = Instant.parse("2031-03-10T12:00:00Z");
    private static final Instant AFTER_MIDNIGHT = Instant.parse("2031-03-11T00:30:00Z");

    private static final String PLANNED = "planned";
    private static final String DONE = "done";

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject SettableClock clock;

    private static boolean staged;

    @BeforeEach
    void twoScopesOneOfThemStaged() {
        clock.set(NOW);
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        for (Map.Entry<String, UUID> scope : Map.of(WRITES, WRITES_ID, LISTED, LISTED_ID,
                MIDNIGHT, MIDNIGHT_ID).entrySet()) {
            SurfaceFixture.publishEmptyScope(scope.getKey(), scope.getValue());
            selectors.open(scope.getValue(), Selector.ITEM);
            if (vocabulary.statusByName(scope.getValue(), PLANNED).isEmpty()) {
                // name, rank, actionable, in_progress, closed, successful
                vocabulary.declareStatus(scope.getValue(), PLANNED, 1, true, false, false, false);
                vocabulary.declareStatus(scope.getValue(), DONE, 2, false, false, true, true);
            }
        }
        if (!staged) {
            stage();
            staged = true;
        }
    }

    // ====================================================================
    // Set over one surface, read over the other: the same day.
    // ====================================================================

    @Test
    void a_day_set_over_rest_reads_back_as_that_day_over_mcp_and_over_rest() {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", "dated over REST", "due_date", "2031-07-14"))
            .when().post(Submitted.restCreate("/api/" + WRITES + "/" + Selector.ITEM));
        created.then().statusCode(201);
        assertThat(created.jsonPath().getString("fields.due_date")).isEqualTo("2031-07-14");
        String address = created.jsonPath().getString("address");

        assertThat(fields(Mcp.answer(Mcp.call("worklist_read", Map.of("address", address))))
            .get("due_date")).as("over MCP").isEqualTo("2031-07-14");
        assertThat(restRead(address).jsonPath().getString("fields.due_date")).as("over REST")
            .isEqualTo("2031-07-14");
    }

    @Test
    void a_day_set_over_mcp_reads_back_as_that_day_over_rest_and_over_mcp() {
        Map<String, Object> created = Submitted.createOverMcp(WRITES,
            Map.of("title", "dated over MCP"));
        String address = String.valueOf(created.get("address"));
        assertThat(fields(created)).as("created without a day: the answer names none")
            .doesNotContainKey("due_date");

        Map<String, Object> updated = Mcp.answer(Mcp.call("worklist_update", Map.of(
            "address", address, "conflict_token", created.get("conflict_token"),
            "fields", Map.of("due_date", "2031-12-24"))));
        assertThat(fields(updated).get("due_date")).isEqualTo("2031-12-24");

        assertThat(restRead(address).jsonPath().getString("fields.due_date")).as("over REST")
            .isEqualTo("2031-12-24");
        assertThat(fields(Mcp.answer(Mcp.call("worklist_read", Map.of("address", address))))
            .get("due_date")).as("over MCP").isEqualTo("2031-12-24");
    }

    @Test
    void a_day_changed_over_rest_and_removed_with_the_empty_string_reads_back_so_over_mcp() {
        Map<String, Object> created = Submitted.createOverMcp(WRITES,
            Map.of("title", "changed over REST", "due_date", "2031-05-01"));
        String address = String.valueOf(created.get("address"));

        Response changed = restUpdate(address, String.valueOf(created.get("conflict_token")),
            "2031-05-02");
        changed.then().statusCode(200);
        assertThat(fields(Mcp.answer(Mcp.call("worklist_read", Map.of("address", address))))
            .get("due_date")).isEqualTo("2031-05-02");

        Response removed = restUpdate(address, changed.jsonPath().getString("fields.conflict_token"),
            "");
        removed.then().statusCode(200);
        assertThat(fields(Mcp.answer(Mcp.call("worklist_read", Map.of("address", address)))))
            .as("removed: the answer names no due date")
            .doesNotContainKey("due_date");
    }

    // ====================================================================
    // A value of another form, refused naming its argument, on both.
    // ====================================================================

    @Test
    void a_day_of_another_form_is_refused_naming_fields_due_date_on_both_surfaces() {
        Response overRest = given().contentType(ContentType.JSON)
            .body(Map.of("title", "wrongly dated", "due_date", "2031-02-29"))
            .when().post("/api/" + WRITES + "/" + Selector.ITEM);
        assertThat(overRest.statusCode()).as(overRest.asString()).isEqualTo(422);
        assertThat(overRest.jsonPath().getString("reason")).isEqualTo("INVALID_VALUE");
        assertThat(overRest.jsonPath().getList("data.offenders", String.class))
            .containsExactly("fields.due_date");

        Map<String, Object> created = Submitted.createOverMcp(WRITES,
            Map.of("title", "dated", "due_date", "2031-05-01"));
        Map<String, Object> overMcp = Mcp.refusal(Mcp.call("worklist_update", Map.of(
            "address", created.get("address"), "conflict_token", created.get("conflict_token"),
            "fields", Map.of("due_date", "1 May 2031"))));
        assertThat(overMcp.get("reason")).isEqualTo("INVALID_VALUE");
        assertThat(offenders(overMcp)).containsExactly("fields.due_date");
        assertThat(fields(Mcp.answer(Mcp.call("worklist_read",
                Map.of("address", created.get("address"))))).get("due_date"))
            .as("nothing was written").isEqualTo("2031-05-01");
    }

    @ParameterizedTest
    @EnumSource(Transport.class)
    void a_filter_value_of_another_form_is_refused_naming_the_filter(Transport via) {
        for (Map<String, Object> filter : List.<Map<String, Object>>of(
                Map.of("due_from", "2031-13-01"), Map.of("due_until", "next week"),
                Map.of("overdue", "false"))) {
            String name = filter.keySet().iterator().next();
            JsonPath refusal = via.refused(filter);
            assertThat(refusal.getString("reason")).as("%s %s", via, filter)
                .isEqualTo("ARGUMENT_INVALID");
            assertThat(refusal.getList("data.offenders", String.class)).as("%s %s", via, filter)
                .containsExactly("filter." + name);
        }
    }

    // ====================================================================
    // The filters, over both transports, page by page.
    // ====================================================================

    @ParameterizedTest
    @EnumSource(Transport.class)
    void due_until_answers_the_items_due_on_or_before_its_day(Transport via) {
        assertThat(via.titles(Map.of("due_until", "2031-03-10"), 1))
            .containsExactlyInAnyOrder("yesterday", "today", "closed yesterday")
            .doesNotHaveDuplicates();
    }

    @ParameterizedTest
    @EnumSource(Transport.class)
    void due_from_answers_the_items_due_on_or_after_its_day(Transport via) {
        assertThat(via.titles(Map.of("due_from", "2031-03-10"), 1))
            .containsExactlyInAnyOrder("today", "tomorrow")
            .doesNotHaveDuplicates();
    }

    @ParameterizedTest
    @EnumSource(Transport.class)
    void both_together_answer_the_range_both_days_included(Transport via) {
        assertThat(via.titles(Map.of("due_from", "2031-03-09", "due_until", "2031-03-11"), 2))
            .containsExactlyInAnyOrder("yesterday", "closed yesterday", "today", "tomorrow")
            .doesNotHaveDuplicates();
    }

    @ParameterizedTest
    @EnumSource(Transport.class)
    void overdue_answers_the_open_item_due_yesterday_alone(Transport via) {
        assertThat(via.titles(Map.of("overdue", "true"), 1))
            .as("not today's, not the closed one, not the one without a day")
            .containsExactly("yesterday");
    }

    // ====================================================================
    // overdue over midnight UTC: the day of the first page, on every page.
    // ====================================================================

    /**
     * The clock moves from noon on the 10th to 00:30 on the 11th between the
     * two pages: the second compares against the 10th, which its cursor
     * carries, so the items due on the 10th, overdue from the 11th, appear on
     * neither page, the one standing after the position included. RED STATE,
     * observed 2026-12-28 with the binding taken out: on both transports the
     * second page answered ["due day one, after", "overdue third"], as
     * {@code DueDateIT}'s case of the same walk records.
     */
    @ParameterizedTest
    @EnumSource(Transport.class)
    void an_overdue_walk_over_midnight_utc_answers_what_was_overdue_when_it_began(Transport via) {
        JsonPath first = via.page(MIDNIGHT, Map.of("overdue", "true"), 2, null);
        clock.set(AFTER_MIDNIGHT);
        JsonPath second = via.page(MIDNIGHT, Map.of("overdue", "true"), 2,
            first.getString("next_cursor"));

        assertThat(first.getList("objects.fields.title", String.class))
            .containsExactly("overdue first", "overdue second");
        assertThat(second.getList("objects.fields.title", String.class))
            .as("after midnight: the day of the first page, so not the item due on the 10th")
            .containsExactly("overdue third");
        assertThat(second.getString("next_cursor")).as("two pages, and no third").isNull();
    }

    /**
     * A cursor of an {@code overdue} listing without its day, with another
     * day, or with no calendar day there, is refused like any other cursor
     * the listing cannot take: the code, the argument {@code after}, and no
     * day in the answer.
     */
    @ParameterizedTest
    @EnumSource(Transport.class)
    void a_cursor_of_overdue_without_its_day_or_with_another_is_refused_naming_no_value(
            Transport via) {
        String written = plain(via.page(MIDNIGHT, Map.of("overdue", "true"), 2, null)
            .getString("next_cursor"));
        assertThat(written).as("the cursor carries the day of the first page")
            .endsWith("|2031-03-10");
        String withoutDay = written.substring(0, written.lastIndexOf('|'));

        Map<String, String> refused = new LinkedHashMap<>();
        refused.put(withoutDay, "CURSOR_MALFORMED");
        refused.put(written.replace("|2031-03-10", "|2031-03-11"), "CURSOR_FOREIGN");
        refused.put(written.replace("|2031-03-10", "|2031-02-30"), "CURSOR_MALFORMED");
        refused.forEach((cursor, reason) -> {
            String sent = encoded(cursor);
            Refusal refusal = via.refusedPage(MIDNIGHT, Map.of("overdue", "true"), sent);
            assertThat(refusal.envelope().getString("reason")).as("%s %s", via, cursor)
                .isEqualTo(reason);
            assertThat(refusal.envelope().getList("data.offenders", String.class))
                .as("%s %s", via, cursor).containsExactly("after");
            assertThat(refusal.body()).as("%s %s names no value", via, cursor)
                .doesNotContain("2031").doesNotContain(sent);
        });
    }

    // ====================================================================
    // Fixtures
    // ====================================================================

    /** Five items in the listed scope, one per case a filter admits or leaves out. */
    private static void stage() {
        createOpen("yesterday", "2031-03-09");
        close(createOpen("closed yesterday", "2031-03-09"));
        createOpen("today", "2031-03-10");
        createOpen("tomorrow", "2031-03-11");
        createOpen("undated", null);
        // Created in this order, so that by number the items due on the 10th
        // stand before and after the position the first page of two ends on.
        createOpen(MIDNIGHT, "overdue first", "2031-03-09");
        createOpen(MIDNIGHT, "due day one, before", "2031-03-10");
        createOpen(MIDNIGHT, "overdue second", "2031-03-01");
        createOpen(MIDNIGHT, "due day one, after", "2031-03-10");
        createOpen(MIDNIGHT, "overdue third", "2031-03-08");
    }

    private static String plain(String cursor) {
        return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
    }

    private static String encoded(String plain) {
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }

    private static String createOpen(String title, String dueDate) {
        return createOpen(LISTED, title, dueDate);
    }

    private static String createOpen(String scope, String title, String dueDate) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        if (dueDate != null) {
            body.put("due_date", dueDate);
        }
        Response created = given().contentType(ContentType.JSON).body(body)
            .when().post(Submitted.restCreate("/api/" + scope + "/" + Selector.ITEM));
        created.then().statusCode(201);
        return created.jsonPath().getString("address");
    }

    private static void close(String address) {
        String token = restRead(address).jsonPath().getString("fields.conflict_token");
        given().contentType(ContentType.JSON).header("If-Match", "\"" + token + "\"")
            .body(Map.of("status", DONE))
            .when().post(path(address) + ":close")
            .then().statusCode(200);
    }

    private static Response restRead(String address) {
        return given().when().get(path(address));
    }

    private static Response restUpdate(String address, String token, String dueDate) {
        return given().contentType(ContentType.JSON).header("If-Match", "\"" + token + "\"")
            .body(Map.of("due_date", dueDate))
            .when().patch(path(address));
    }

    /** The REST path of an address {@code worklist://<scope>/item/<n>}. */
    private static String path(String address) {
        return "/api/" + address.substring((AddressParser.SCHEME + "://").length());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fields(Map<String, Object> answer) {
        return (Map<String, Object>) answer.get("fields");
    }

    @SuppressWarnings("unchecked")
    private static List<String> offenders(Map<String, Object> refusal) {
        return (List<String>) ((Map<String, Object>) refusal.get("data")).get("offenders");
    }

    /** A refused listing: its envelope, and the answer as it came, to read for a value. */
    record Refusal(JsonPath envelope, String body) {
    }

    enum Transport {
        REST {
            @Override
            JsonPath page(String scope, Map<String, Object> filter, int pageSize, String after) {
                Response answer = request(scope, filter, pageSize, after);
                answer.then().statusCode(200);
                return answer.jsonPath();
            }

            @Override
            Refusal refusedPage(String scope, Map<String, Object> filter, String after) {
                Response answer = request(scope, filter, 50, after);
                assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(400);
                return new Refusal(answer.jsonPath(), answer.asString());
            }

            private Response request(String scope, Map<String, Object> filter, int pageSize,
                                     String after) {
                Map<String, Object> params = new LinkedHashMap<>();
                filter.forEach((name, value) -> params.put("filter." + name, value));
                params.put("page_size", pageSize);
                if (after != null) {
                    params.put("after", after);
                }
                return given().queryParams(params)
                    .when().get("/api/" + scope + "/" + Selector.ITEM);
            }
        },
        MCP {
            @Override
            JsonPath page(String scope, Map<String, Object> filter, int pageSize, String after) {
                Response answer = request(scope, filter, pageSize, after);
                assertThat(answer.jsonPath().getBoolean("result.isError"))
                    .as(answer.asString()).isFalse();
                return content(answer);
            }

            @Override
            Refusal refusedPage(String scope, Map<String, Object> filter, String after) {
                Response answer = request(scope, filter, 50, after);
                assertThat(answer.jsonPath().getBoolean("result.isError"))
                    .as(answer.asString()).isTrue();
                return new Refusal(content(answer), answer.asString());
            }

            private Response request(String scope, Map<String, Object> filter, int pageSize,
                                     String after) {
                Map<String, Object> arguments = new LinkedHashMap<>();
                arguments.put("scope", scope);
                arguments.put("selector", Selector.ITEM);
                arguments.put("filter", mcpForm(filter));
                arguments.put("page_size", pageSize);
                if (after != null) {
                    arguments.put("after", after);
                }
                return Mcp.call("worklist_query", arguments);
            }

            /** MCP carries a JSON value: {@code overdue} as the boolean true. */
            private Map<String, Object> mcpForm(Map<String, Object> filter) {
                Map<String, Object> form = new LinkedHashMap<>(filter);
                form.computeIfPresent("overdue", (name, value) -> "true".equals(value) ? true : value);
                return form;
            }

            private JsonPath content(Response answer) {
                return JsonPath.from(answer.asString()).setRootPath("result.structuredContent");
            }
        };

        /** One page of a scope's items. */
        abstract JsonPath page(String scope, Map<String, Object> filter, int pageSize,
                               String after);

        /** A refused listing of a scope's items, after the cursor given. */
        abstract Refusal refusedPage(String scope, Map<String, Object> filter, String after);

        /** One page of the listed scope's items. */
        JsonPath page(Map<String, Object> filter, int pageSize, String after) {
            return page(LISTED, filter, pageSize, after);
        }

        /** The envelope of a refused first page of the listed scope's items. */
        JsonPath refused(Map<String, Object> filter) {
            return refusedPage(LISTED, filter, null).envelope();
        }

        /** The titles of every page, followed by the cursor to the end. */
        List<String> titles(Map<String, Object> filter, int pageSize) {
            List<String> titles = new ArrayList<>();
            String after = null;
            do {
                JsonPath page = page(filter, pageSize, after);
                List<String> onPage = page.getList("objects.fields.title", String.class);
                assertThat(onPage).hasSizeLessThanOrEqualTo(pageSize);
                titles.addAll(onPage);
                after = page.getString("next_cursor");
            } while (after != null);
            return titles;
        }
    }
}
