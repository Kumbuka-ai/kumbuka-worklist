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

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The history of a control field of an item (REA-0019 D7): the call {@code
 * history} with the address of an item and the argument {@code field}, MCP tool
 * {@code worklist_history}, under {@code worklist.view.read}. Its answer holds
 * one object per act that wrote the field, oldest first, each with {@code act},
 * {@code kind}, {@code actor}, {@code at} and {@code value}, paged as a query
 * is, with {@code page_size} and {@code after}.
 *
 * <p>Each case over REST and over MCP: the order and the members, the pages, a
 * field the version of the item does not declare refused as an argument the
 * call does not know, without the name sent, and an item the caller may not
 * read answered as {@code read} answers it. That every value passes the read
 * filter is {@code ReplaceablePartsIT}'s.
 *
 * <p>The item is of the type {@code ledger}: the optional number {@code
 * amount}, the optional list of texts {@code labels} and the optional choice
 * {@code level}. Its acts: the intake writes amount 1, labels a and b, level
 * low; an update writes amount 2; an update writes labels c; an update writes
 * amount 3 and level high.
 *
 * <h2>The red probe</h2>
 *
 * Against the service before the history read, REST answers the colon verb at
 * the item as one it does not know and MCP answers the tool as unknown: every
 * case but the refusals of the address fails.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class FieldHistoryIT {

    private static final String SLUG = "field-history";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf11");
    private static final String LEDGER = "ledger";
    private static final String TOOL = "worklist_history";

    /** A field name no version declares, which no answer may carry back. */
    private static final String SENTINEL = "sentinel_history_field";

    /** The item of the class, staged once: its address. */
    private static String item;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    @BeforeEach
    void anItemWithFourActs() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
        vocabulary.declareStatus(SCOPE, "done", 2, false, false, true, true);
        workstreams.requireDefault(SCOPE);
        if (item == null) {
            ControlFields.inForce(SLUG, LEDGER, ledger());
            Response intake = given().contentType(ContentType.JSON)
                .body(Map.of("title", "a ledger", "type", LEDGER, "values",
                    values("amount", 1, "labels", List.of("a", "b"), "level", "low")))
                .post(collection() + "?submit=true");
            assertThat(intake.statusCode()).as(intake.asString()).isEqualTo(201);
            String address = intake.jsonPath().getString("address");
            updated(address, values("amount", 2));
            updated(address, values("labels", List.of("c")));
            updated(address, values("amount", 3, "level", "high"));
            item = address;
        }
    }

    // ====================================================================
    // Order and members
    // ====================================================================

    @Test
    void the_history_of_a_field_holds_one_entry_per_act_that_wrote_it_oldest_first() {
        for (List<Map<String, Object>> amount : List.of(restEntries("amount"),
                mcpEntries("amount"))) {
            assertThat(amount).as("three acts wrote amount, the third act did not")
                .extracting(entry -> List.of(entry.get("act"), entry.get("kind"),
                    String.valueOf(entry.get("value"))))
                .containsExactly(List.of(1, "intake", "1"), List.of(2, "update", "2"),
                    List.of(4, "update", "3"));
            assertMembers(amount);
        }
        for (List<Map<String, Object>> labels : List.of(restEntries("labels"),
                mcpEntries("labels"))) {
            assertThat(labels).as("a list is answered whole, as each act wrote it")
                .extracting(entry -> List.of(entry.get("act"), entry.get("value")))
                .containsExactly(List.of(1, List.of("a", "b")), List.of(3, List.of("c")));
            assertMembers(labels);
        }
        for (List<Map<String, Object>> level : List.of(restEntries("level"),
                mcpEntries("level"))) {
            assertThat(level).as("a choice is answered by the value of its enumeration")
                .extracting(entry -> entry.get("value"))
                .containsExactly("low", "high");
        }
    }

    /** Every entry carries the five members and no other, its time in order. */
    private static void assertMembers(List<Map<String, Object>> entries) {
        Instant before = Instant.EPOCH;
        for (Map<String, Object> entry : entries) {
            assertThat(entry).as("an entry of the history").containsOnlyKeys("act", "kind",
                "actor", "at", "value");
            assertThat(entry.get("actor")).as("the actor of the act")
                .isEqualTo(SurfaceFixture.MEMBER);
            Instant at = Instant.parse(String.valueOf(entry.get("at")));
            assertThat(at).as("oldest first").isAfterOrEqualTo(before);
            before = at;
        }
    }

    // ====================================================================
    // Pages
    // ====================================================================

    @Test
    void the_history_is_paged_as_a_query_is_over_rest() {
        List<Object> acts = new ArrayList<>();
        String after = null;
        int pages = 0;
        do {
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("field", "amount");
            query.put("page_size", 1);
            if (after != null) {
                query.put("after", after);
            }
            Response page = given().queryParams(query).get(path() + ":history");
            assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
            List<Map<String, Object>> objects = page.jsonPath().getList("objects");
            assertThat(objects).as("a page of one").hasSize(1);
            acts.add(objects.get(0).get("act"));
            after = page.jsonPath().getString("next_cursor");
            pages++;
        } while (after != null && pages < 10);
        assertThat(acts).as("the pages walk the history once, in its order")
            .containsExactly(1, 2, 4);
        assertThat(pages).as("and the last page carries no cursor").isEqualTo(3);
    }

    @Test
    void the_history_is_paged_as_a_query_is_over_mcp() {
        Map<String, Object> first = Mcp.answer(Mcp.call(TOOL, Map.of("address", item,
            "field", "amount", "page_size", 2)));
        assertThat(entries(first)).extracting(entry -> entry.get("act")).containsExactly(1, 2);
        Object cursor = first.get("next_cursor");
        assertThat(cursor).as("more follow").isNotNull();
        Map<String, Object> second = Mcp.answer(Mcp.call(TOOL, Map.of("address", item,
            "field", "amount", "page_size", 2, "after", cursor)));
        assertThat(entries(second)).extracting(entry -> entry.get("act")).containsExactly(4);
        assertThat(second).as("nothing follows the last page").doesNotContainKey("next_cursor");
    }

    @Test
    void a_page_size_out_of_range_and_a_foreign_or_malformed_cursor_are_refused_as_for_a_query() {
        Response tooLarge = given().queryParam("field", "amount").queryParam("page_size", 201)
            .get(path() + ":history");
        assertRefused(tooLarge, 400, "PAGE_SIZE_REJECTED", "page_size");

        Response malformed = given().queryParam("field", "amount").queryParam("after", "zz")
            .get(path() + ":history");
        assertRefused(malformed, 400, "CURSOR_MALFORMED", "after");

        String ofLabels = given().queryParam("field", "labels").queryParam("page_size", 1)
            .get(path() + ":history").jsonPath().getString("next_cursor");
        assertThat(ofLabels).as("the labels have a second page").isNotNull();
        Response foreign = given().queryParam("field", "amount").queryParam("after", ofLabels)
            .get(path() + ":history");
        assertRefused(foreign, 400, "CURSOR_FOREIGN", "after");

        assertThat(Mcp.reason(Mcp.call(TOOL, Map.of("address", item, "field", "amount",
            "page_size", 0)))).isEqualTo("PAGE_SIZE_REJECTED");
        assertThat(Mcp.reason(Mcp.call(TOOL, Map.of("address", item, "field", "amount",
            "after", ofLabels)))).isEqualTo("CURSOR_FOREIGN");
    }

    // ====================================================================
    // Refusals
    // ====================================================================

    @Test
    void a_field_the_version_does_not_declare_is_refused_as_an_unknown_argument_without_its_name() {
        Response rest = given().queryParam("field", SENTINEL).get(path() + ":history");
        assertThat(rest.statusCode()).as(rest.asString()).isEqualTo(400);
        assertThat(rest.jsonPath().getString("reason")).isEqualTo("ARGUMENT_UNKNOWN");
        assertThat(rest.jsonPath().getList("data.offenders", String.class))
            .as("the argument is named").containsExactly("field");
        assertThat(rest.jsonPath().getList("data.accepts", String.class))
            .as("with the fields the version declares instead")
            .containsExactlyInAnyOrder("fields.values.amount", "fields.values.labels",
                "fields.values.level");
        assertThat(rest.asString()).as("and never the name sent").doesNotContain(SENTINEL);

        Response mcp = Mcp.call(TOOL, Map.of("address", item, "field", SENTINEL));
        assertThat(Mcp.reason(mcp)).isEqualTo("ARGUMENT_UNKNOWN");
        assertThat(mcp.asString()).doesNotContain(SENTINEL);
    }

    @Test
    void a_parameter_sent_twice_over_rest_is_refused_as_mcp_refuses_the_list_of_its_values() {
        Response field = given().queryParam("field", "amount", "labels").get(path() + ":history");
        assertRefused(field, 400, "ARGUMENT_INVALID", "field");
        assertThat(Mcp.reason(Mcp.call(TOOL, Map.of("address", item,
            "field", List.of("amount", "labels")))))
            .as("over MCP, a field that is no text").isEqualTo("ARGUMENT_INVALID");

        Response size = given().queryParam("field", "amount").queryParam("page_size", 1, 2)
            .get(path() + ":history");
        assertRefused(size, 400, "PAGE_SIZE_REJECTED", "page_size");
        assertThat(Mcp.reason(Mcp.call(TOOL, Map.of("address", item,
            "field", "amount", "page_size", List.of(1, 2)))))
            .as("over MCP, a page size that is no number").isEqualTo("PAGE_SIZE_REJECTED");

        String cursor = given().queryParam("field", "amount").queryParam("page_size", 1)
            .get(path() + ":history").jsonPath().getString("next_cursor");
        assertThat(cursor).as("amount has a second page").isNotNull();
        Response after = given().queryParam("field", "amount").queryParam("after", cursor, cursor)
            .get(path() + ":history");
        assertRefused(after, 400, "CURSOR_MALFORMED", "after");
        assertThat(Mcp.reason(Mcp.call(TOOL, Map.of("address", item,
            "field", "amount", "after", List.of(cursor, cursor)))))
            .as("over MCP, a cursor that is no text").isEqualTo("CURSOR_MALFORMED");
    }

    @Test
    void a_history_without_its_field_is_refused_as_a_missing_argument() {
        assertRefused(given().get(path() + ":history"), 400, "ARGUMENT_MISSING", "field");
        assertThat(Mcp.reason(Mcp.call(TOOL, Map.of("address", item))))
            .isEqualTo("ARGUMENT_MISSING");
    }

    @Test
    void an_item_the_caller_may_not_read_is_answered_as_read_answers_it() {
        String absent = collection() + "/999999";
        Response readAbsent = given().get(absent);
        Response historyAbsent = given().queryParam("field", "amount").get(absent + ":history");
        assertThat(List.of(historyAbsent.statusCode(),
                historyAbsent.jsonPath().getString("reason")))
            .as("an item that is not there: %s", historyAbsent.asString())
            .isEqualTo(List.of(readAbsent.statusCode(), readAbsent.jsonPath().getString("reason")));

        SurfaceFixture.asStranger(identity);
        Response readClosed = given().get(path());
        Response historyClosed = given().queryParam("field", "amount").get(path() + ":history");
        assertThat(List.of(historyClosed.statusCode(),
                historyClosed.jsonPath().getString("reason")))
            .as("a scope closed to the caller: %s", historyClosed.asString())
            .isEqualTo(List.of(readClosed.statusCode(), readClosed.jsonPath().getString("reason")));
        assertThat(Mcp.reason(Mcp.call(TOOL, Map.of("address", item, "field", "amount"))))
            .isEqualTo(Mcp.reason(Mcp.call("worklist_read", Map.of("address", item))));
        assertThat(historyClosed.asString()).as("nothing of the item").doesNotContain("intake");
    }

    // ====================================================================
    // Mechanics
    // ====================================================================

    private static Map<String, Object> ledger() {
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("schema", List.of(
            ControlFields.field("amount", "number", false, false, null),
            ControlFields.field("labels", "text", true, false, null),
            ControlFields.field("level", "choice", false, false, "level")));
        version.put("enumerations", List.of(Map.of("name", "level",
            "values", List.of("low", "high"))));
        return version;
    }

    private static List<Map<String, Object>> restEntries(String field) {
        Response history = given().queryParam("field", field).get(path() + ":history");
        assertThat(history.statusCode()).as(history.asString()).isEqualTo(200);
        assertThat(history.jsonPath().getString("next_cursor")).as("one page holds it all")
            .isNull();
        return history.jsonPath().getList("objects");
    }

    private static List<Map<String, Object>> mcpEntries(String field) {
        return entries(Mcp.answer(Mcp.call(TOOL, Map.of("address", item, "field", field))));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> entries(Map<String, Object> answer) {
        return (List<Map<String, Object>>) answer.get("objects");
    }

    private static void assertRefused(Response refused, int status, String reason,
                                      String offender) {
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(status);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo(reason);
        assertThat(refused.jsonPath().getList("data.offenders", String.class))
            .containsExactly(offender);
    }

    private static void updated(String address, Map<String, Object> values) {
        String at = collection() + "/" + address.substring(address.lastIndexOf('/') + 1);
        String token = given().get(at).jsonPath().getString("conflict_token");
        Response updated = given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + token + "\"")
            .body(Map.of("values", values))
            .patch(at);
        assertThat(updated.statusCode()).as(updated.asString()).isEqualTo(200);
    }

    private static String collection() {
        return "/api/" + SLUG + "/" + Selector.ITEM;
    }

    private static String path() {
        return collection() + "/" + item.substring(item.lastIndexOf('/') + 1);
    }

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return values;
    }
}
