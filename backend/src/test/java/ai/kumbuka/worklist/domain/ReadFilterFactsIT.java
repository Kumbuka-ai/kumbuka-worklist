/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.fixture.LogLines;
import ai.kumbuka.worklist.realm.TestSubjectToken;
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
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The facts the read filter is told, and the question whether a caller may
 * list by a control field (REA-0019 D15, D16; REA-0027 D14; DEC-0056/C21):
 * the build test of the core's side of both, with the read filter and the
 * source of the facts of a call each replaced by a double under the profile
 * of this class alone.
 *
 * <ul>
 *   <li>R1: the filter is told the subject and exactly the rights the replaced
 *       source of the facts names, a right outside the core's catalogue among
 *       them, at the read of an open item and of a draft -- a value no field
 *       in force declares included --, at the history of a field and at a
 *       listing.</li>
 *   <li>R2: a listing by a field the filter refuses -- under {@code filter},
 *       in {@code sort}, at both, with a value the field cannot read, with a
 *       cursor of a listing admitted before -- answers {@code
 *       ROLE_INSUFFICIENT} with the message of the listing, alike on REST and
 *       MCP, carries the value sent in no answer and no log line, and reads
 *       no row of the items; an admitted listing does. Every other refusal
 *       under {@code ROLE_INSUFFICIENT} keeps its words.</li>
 *   <li>R3: of two fields the one refused is named; a name two item types
 *       declare with different types is asked once, with both declarations.</li>
 *   <li>R4: the question is asked by no listing without a field, by no other
 *       view, for no name no version declares, and by no other call of the
 *       declaration.</li>
 *   <li>R5: a listing answers from the declarations the filter was asked
 *       about alone: a version put in force, and an item written under it,
 *       while the question is answered -- committed before it answers -- add
 *       no name to the sort, no alternative to the filter and no value to the
 *       sort, the cursor among it; without that the same calls answer as
 *       before.</li>
 * </ul>
 *
 * <p>Runs against a real PostgreSQL under the runtime role. Every expectation
 * is written here: the facts expected are the ones {@link NamedCallFacts}
 * names, the double of the source, and the subject is the fixture's.
 */
@QuarkusTest
@TestProfile(ReadFilterFactsIT.ListingQuestion.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ReadFilterFactsIT {

    private static final String SERVICE_CATEGORY = "ai.kumbuka.worklist";

    private static final String SLUG = "read-filter-facts";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf31");

    private static final String FACTS = "facts";
    private static final String OTHER = "other";

    /** A value a refused listing is sent with, which no answer and no line may carry. */
    private static final String SENT = "zz-sent-listing-value-5521";

    /** The answer of a refused listing, message and remedy, as the wire carries them. */
    private static final String REFUSED_MESSAGE = "listing items by the control field under "
        + "offenders is closed to the identity of this call. Leave that field out of filter and "
        + "sort, and ask the administrator of your organisation where the listing needs it.";

    /** The answer of every other refusal under the code, as it stood before. */
    private static final String ROLE_MESSAGE = "the roles of your account grant other acts in the "
        + "worklist than the one this call declares. Make the calls your roles grant, and ask the "
        + "administrator of your organisation for the worklist role that grants this one.";

    /** The tables that hold the rows of items; a refused listing reads none of them. */
    private static final Set<String> ITEM_ROWS = Set.of("item", "item_act", "item_addendum",
        "item_criterion", "item_draft_fields", "item_field_list", "item_field_list_element",
        "item_field_member", "item_field_value", "item_fulfilment", "item_reference",
        "item_relation", "item_tag", "field_value");

    /**
     * The value an item written while the filter is asked holds: in a sort
     * downwards it would lead every other value of its field.
     */
    private static final BigDecimal LATE_RANK = new BigDecimal("7319.5");

    private static final Pattern TABLE = Pattern.compile("worklist\\.([a-z_]+)");

    /** The profile that enables the double of the filter and of the source of the facts. */
    public static class ListingQuestion implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(ListingReadFilter.class, NamedCallFacts.class);
        }
    }

    /** Whether the types and items are staged, once for the class. */
    private static boolean staged;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;
    @Inject ListingReadFilter filter;

    @BeforeEach
    void theItemsOfTwoTypes() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        if (!staged) {
            // name, rank, actionable, in_progress, closed, successful
            vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
            vocabulary.declareStatus(SCOPE, "done", 2, false, false, true, true);
            workstreams.requireDefault(SCOPE);
            ControlFields.inForce(SLUG, FACTS, Schemas.version(Schemas.optional("size", "number"),
                Schemas.optional("note", "text"), Schemas.optional("guarded", "text"),
                Schemas.field("tags", "text", true, false, null),
                Schemas.optional("mixed", "number")));
            ControlFields.inForce(SLUG, OTHER, Schemas.version(Schemas.optional("mixed", "text"),
                Schemas.optional("note", "text")));
            intake(FACTS, values("size", 3, "note", "n", "guarded", "g", "tags", List.of("a"),
                "mixed", 7));
            intake(FACTS, values("size", 5));
            intake(OTHER, values("mixed", "x"));
            staged = true;
        }
        filter.reset();
    }

    // ====================================================================
    // R1: the facts the filter is told
    // ====================================================================

    @Test
    void r1_the_read_of_an_open_item_tells_the_filter_the_subject_and_the_named_rights() {
        Response item = intake(FACTS, values("size", 4, "tags", List.of("b")));
        filter.reset();

        Response read = given().get(path(item));
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        Mcp.answer(Mcp.call("worklist_read", Map.of("address", address(item))));

        assertThat(filter.answeredCalls()).as("a value and a list, on REST and on MCP")
            .extracting(ListingReadFilter.Asked::name)
            .containsExactly("size", "tags", "size", "tags");
        assertThat(filter.answeredCalls()).extracting(ListingReadFilter.Asked::caller)
            .as("RED STATE, observed: each question is told the subject and exactly the rights "
                + "the replaced source names, the one outside the catalogue among them")
            .containsOnly(told());
    }

    @Test
    void r1_the_read_of_a_draft_tells_the_filter_the_facts_for_a_name_no_field_declares_too() {
        Response draft = given().contentType(ContentType.JSON)
            .body(Map.of("title", "a draft", "type", FACTS,
                "values", values("size", 1, "stray", "s")))
            .post(collection());
        assertThat(draft.statusCode()).as(draft.asString()).isEqualTo(201);
        filter.reset();

        Response read = given().get(path(draft));
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);

        assertThat(filter.answeredCalls()).as("the declared value of the draft")
            .containsExactly(new ListingReadFilter.Asked("size", told()));
        assertThat(filter.undeclaredCalls()).as("RED STATE, observed: the value no field in "
                + "force declares is asked with the same facts (REA-0019 D16)")
            .containsExactly(new ListingReadFilter.Asked("stray", told()));
    }

    @Test
    void r1_the_history_of_a_field_tells_the_filter_the_facts() {
        Response item = intake(FACTS, values("size", 2));
        updated(item, values("size", 6));
        filter.reset();

        Response history = given().queryParam("field", "size").get(path(item) + ":history");
        assertThat(history.statusCode()).as(history.asString()).isEqualTo(200);
        Mcp.answer(Mcp.call("worklist_history", Map.of("address", address(item), "field",
            "size")));

        assertThat(filter.answeredCalls()).as("RED STATE, observed: two acts, on REST and on "
                + "MCP, each value with the facts")
            .containsExactly(new ListingReadFilter.Asked("size", told()),
                new ListingReadFilter.Asked("size", told()),
                new ListingReadFilter.Asked("size", told()),
                new ListingReadFilter.Asked("size", told()));
    }

    @Test
    void r1_a_listing_by_a_field_tells_both_questions_the_facts() {
        Response listed = given().queryParam("filter.fields.size", "5").get(collection());
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_query", Map.of("scope", SLUG,
            "selector", Selector.ITEM, "filter", Map.of("fields.size", 5))));
        assertThat((List<?>) overMcp.get("objects")).as("the item of size 5 over MCP")
            .hasSize(1);

        assertThat(filter.listingCalls()).as("RED STATE, observed: one listing question per "
                + "call, with the facts")
            .containsExactly(new ListingReadFilter.Listing("size", List.of("number"), told()),
                new ListingReadFilter.Listing("size", List.of("number"), told()));
        assertThat(filter.answeredCalls()).extracting(ListingReadFilter.Asked::caller)
            .as("and the values the listing answers with the same facts")
            .isNotEmpty().containsOnly(told());
    }

    // ====================================================================
    // R2: a field the filter refuses
    // ====================================================================

    @Test
    void r2_a_filter_by_a_refused_field_answers_role_insufficient_naming_its_path() {
        filter.refuse("guarded");
        assertListingRefused(Map.of("filter.fields.guarded", SENT),
            Map.of("filter", Map.of("fields.guarded", SENT)), List.of("filter.fields.guarded"));
    }

    @Test
    void r2_a_sort_by_a_refused_field_answers_role_insufficient_naming_sort_and_the_field() {
        filter.refuse("size");
        assertListingRefused(Map.of("sort", "fields.size"), Map.of("sort", "fields.size"),
            List.of("sort", "fields.size"));
    }

    @Test
    void r2_a_refused_field_under_filter_and_in_sort_names_the_path_of_the_filter() {
        filter.refuse("size");
        assertListingRefused(Map.of("filter.fields.size", "3", "sort", "fields.size"),
            Map.of("filter", Map.of("fields.size", 3), "sort", "fields.size"),
            List.of("filter.fields.size"));
        assertThat(filter.listingCalls()).as("a name at both places is asked once per call")
            .extracting(ListingReadFilter.Listing::name).containsExactly("size", "size");
    }

    @Test
    void r2_a_value_the_refused_field_cannot_read_answers_the_same_refusal() {
        filter.refuse("size");
        assertListingRefused(Map.of("filter.fields.size", SENT),
            Map.of("filter", Map.of("fields.size", SENT)), List.of("filter.fields.size"));

        filter.refuse();
        Response admitted = given().queryParam("filter.fields.size", SENT).get(collection());
        assertThat(admitted.jsonPath().getString("reason"))
            .as("RED STATE, observed: admitted, the same value is the refusal of its type")
            .isEqualTo("ARGUMENT_INVALID");
    }

    @Test
    void r2_a_cursor_of_a_listing_admitted_before_answers_the_same_refusal() {
        Response first = given().queryParam("sort", "fields.size").queryParam("page_size", 1)
            .get(collection());
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(200);
        String cursor = first.jsonPath().getString("next_cursor");
        assertThat(cursor).as("the admitted listing hands out a cursor").isNotNull();

        filter.refuse("size");
        assertListingRefused(Map.of("sort", "fields.size", "page_size", "1", "after", cursor),
            Map.of("sort", "fields.size", "page_size", 1, "after", cursor),
            List.of("sort", "fields.size"));
    }

    @Test
    void r2_a_refused_listing_carries_the_value_sent_in_no_log_line() {
        List<String> lines = LogLines.everyLine(SERVICE_CATEGORY, () -> {
            r2_a_filter_by_a_refused_field_answers_role_insufficient_naming_its_path();
            r2_a_value_the_refused_field_cannot_read_answers_the_same_refusal();
        });
        assertThat(lines).as("the capture saw the service's line of the refusal")
            .anyMatch(line -> line.contains("refusal: "));
        assertThat(lines).as("no line carries the value sent")
            .noneMatch(line -> line.contains(SENT));
    }

    @Test
    void r2_a_refused_listing_reads_no_row_of_the_items_and_an_admitted_one_does() {
        filter.refuse("size");
        List<String> refused = recorded(() -> {
            Response rest = given().queryParam("filter.fields.size", "5")
                .queryParam("sort", "fields.size").get(collection());
            assertThat(rest.statusCode()).as(rest.asString()).isEqualTo(403);
            Response mcp = Mcp.call("worklist_query", Map.of("scope", SLUG,
                "selector", Selector.ITEM, "filter", Map.of("fields.size", 5)));
            assertThat(Mcp.reason(mcp)).isEqualTo("ROLE_INSUFFICIENT");
        });
        assertThat(itemTables(refused)).as("a refused listing reads no row of the items")
            .isEmpty();

        filter.refuse();
        List<String> admitted = recorded(() -> {
            Response rest = given().queryParam("filter.fields.size", "5")
                .queryParam("sort", "fields.size").get(collection());
            assertThat(rest.statusCode()).as(rest.asString()).isEqualTo(200);
        });
        assertThat(itemTables(admitted))
            .as("RED STATE, observed: the measurement sees the rows an admitted listing reads")
            .contains("item");
    }

    @Test
    void r2_every_other_refusal_under_role_insufficient_keeps_its_words() {
        identity.setTestIdentity(TestSubjectToken.identity(SurfaceFixture.MEMBER,
            Set.of(SurfaceFixture.OWNER), "technical"));
        Response rest = ControlFields.activate(SLUG, FACTS, 1);
        assertThat(rest.statusCode()).as(rest.asString()).isEqualTo(403);
        assertThat(rest.jsonPath().getString("reason")).isEqualTo("ROLE_INSUFFICIENT");
        assertThat(rest.jsonPath().getString("message"))
            .as("activate by a technical identity answers the words of the role, as before")
            .isEqualTo(ROLE_MESSAGE);
        Response mcp = Mcp.call("worklist_activate", Map.of("scope", SLUG, "type", FACTS,
            "version", 1));
        assertThat(Mcp.refusal(mcp).get("message")).isEqualTo(ROLE_MESSAGE);
    }

    // ====================================================================
    // R3: two fields, and two declarations of one name
    // ====================================================================

    @Test
    void r3_of_two_fields_the_one_refused_is_named_and_over_mcp_both_are_asked_in_the_order_sent() {
        filter.refuse("guarded");
        Map<String, Object> sent = new LinkedHashMap<>();
        sent.put("fields.note", "n");
        sent.put("fields.guarded", SENT);
        Response mcp = Mcp.call("worklist_query", Map.of("scope", SLUG,
            "selector", Selector.ITEM, "filter", sent));
        assertThat(Mcp.reason(mcp)).as(mcp.asString()).isEqualTo("ROLE_INSUFFICIENT");
        assertThat(mcpOffenders(mcp)).as("the second field, which the filter refuses")
            .containsExactly("filter.fields.guarded");
        assertThat(filter.listingCalls()).extracting(ListingReadFilter.Listing::name)
            .as("asked in the order the call names them").containsExactly("note", "guarded");

        filter.reset();
        filter.refuse("guarded");
        Response rest = given().queryParam("filter.fields.note", "n")
            .queryParam("filter.fields.guarded", SENT).get(collection());
        assertThat(rest.statusCode()).as(rest.asString()).isEqualTo(403);
        assertThat(rest.jsonPath().getList("data.offenders", String.class))
            .containsExactly("filter.fields.guarded");
        // Over REST the framework's map of query parameters keeps no order of
        // the query string: the names are asked in the order it hands them over,
        // and the question stops at the refused one, whichever place it has.
        List<String> overRest = filter.listingCalls().stream()
            .map(ListingReadFilter.Listing::name).toList();
        assertThat(overRest).as("each asked at most once, the refused one last")
            .doesNotHaveDuplicates().endsWith("guarded");
        assertThat(overRest).isSubsetOf("note", "guarded");

        filter.reset();
        filter.refuse("guarded");
        Response sorted = given().queryParam("filter.fields.note", "n")
            .queryParam("sort", "fields.guarded").get(collection());
        assertThat(sorted.jsonPath().getList("data.offenders", String.class))
            .as("the sort after the filter").containsExactly("sort", "fields.guarded");
        assertThat(filter.listingCalls()).extracting(ListingReadFilter.Listing::name)
            .as("the names under filter first, then the one in sort")
            .containsExactly("note", "guarded");
    }

    @Test
    void r3_a_name_two_types_declare_differently_is_asked_once_with_both_declarations() {
        Response listed = given().queryParam("filter.fields.mixed", "7").get(collection());
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        assertThat(filter.listingCalls())
            .as("one question, with the number of facts and the text of other")
            .singleElement()
            .satisfies(asked -> {
                assertThat(asked.name()).isEqualTo("mixed");
                assertThat(asked.types()).containsExactlyInAnyOrder("number", "text");
            });
    }

    // ====================================================================
    // R4: where the question is not asked
    // ====================================================================

    @Test
    void r4_a_listing_without_a_field_and_the_other_views_ask_nothing() {
        for (String view : Selector.VIEWS) {
            Response rest = given().get("/api/" + SLUG + "/" + view);
            assertThat(rest.statusCode()).as("%s: %s", view, rest.asString()).isEqualTo(200);
            Mcp.answer(Mcp.call("worklist_query", Map.of("scope", SLUG, "selector", view)));
        }
        Response byStatus = given().queryParam("filter.status", "open").queryParam("sort", "id")
            .get(collection());
        assertThat(byStatus.statusCode()).as(byStatus.asString()).isEqualTo(200);
        assertThat(filter.listingCalls()).as("no listing names a field").isEmpty();
    }

    @Test
    void r4_a_name_no_version_declares_is_refused_as_before_and_not_asked() {
        Response filtered = given().queryParam("filter.fields.undeclared_here", SENT)
            .get(collection());
        assertThat(filtered.jsonPath().getString("reason")).as(filtered.asString())
            .isEqualTo("PREDICATE_UNKNOWN");
        Response sorted = given().queryParam("sort", "fields.undeclared_here").get(collection());
        assertThat(sorted.jsonPath().getString("reason")).as(sorted.asString())
            .isEqualTo("SORT_UNDECLARED");
        Response both = given().queryParam("filter.fields.size", "5")
            .queryParam("filter.fields.undeclared_here", SENT).get(collection());
        assertThat(both.jsonPath().getString("reason"))
            .as("an undeclared name beside a declared one: refused before any question")
            .isEqualTo("PREDICATE_UNKNOWN");
        assertThat(filter.listingCalls()).as("no question for a name no version declares")
            .isEmpty();
    }

    @Test
    void r4_no_other_call_of_the_declaration_asks_the_listing_question() {
        Response item = intake(FACTS, values("size", 8, "note", "every call"));
        String address = address(item);
        String token = item.jsonPath().getString("fields.conflict_token");
        String iteration = "worklist://" + SLUG + "/iteration/1";
        String membership = iteration + "/" + item.jsonPath().getString("fields.number");

        // One call per tool the declaration lists, query among them without a
        // field: those that answer values are carried out, the writes are each
        // refused by a stale token or a name the scope does not declare.
        Map<String, Map<String, Object>> calls = new LinkedHashMap<>();
        calls.put("create", args("scope", SLUG, "selector", Selector.ITEM,
            "fields", Map.of("title", "created over MCP", "status", "open", "type", FACTS,
                "values", values("size", 1))));
        calls.put("read", args("address", address));
        calls.put("history", args("address", address, "field", "size"));
        calls.put("update", args("address", address, "conflict_token", token,
            "fields", Map.of("values", values("size", 9))));
        calls.put("query", args("scope", SLUG, "selector", Selector.ITEM,
            "filter", Map.of("status", "open")));
        calls.put("close", args("address", iteration, "conflict_token", "stale",
            "produced", "a release"));
        calls.put("submit", args("address", address, "conflict_token", "stale"));
        calls.put("discard", args("address", address, "conflict_token", "stale"));
        calls.put("start", args("address", address, "conflict_token", "stale", "status", "open"));
        calls.put("return", args("address", address, "conflict_token", "stale",
            "reason", "back to the pool", "status", "open"));
        calls.put("advance", args("scope", SLUG, "selector", Selector.ITERATION,
            "conflict_token", "stale"));
        calls.put("plan", args("address", membership, "conflict_token", "stale"));
        calls.put("unplan", args("address", membership, "conflict_token", "stale"));
        calls.put("relate", args("address", address, "conflict_token", "stale",
            "to_item", "worklist://" + SLUG + "/item/1", "type", "blocks"));
        calls.put("unrelate", args("address", address, "conflict_token", "stale",
            "to_item", "worklist://" + SLUG + "/item/1", "type", "blocks",
            "reason", "a misreading"));
        calls.put("validate", args("scope", SLUG, "selector", Selector.ITEM));
        calls.put("type_declare", args("scope", SLUG, "name", "Not A Name"));
        calls.put("define", args("scope", SLUG, "type", "no-such-type",
            "fields", Map.of("schema", List.of(), "enumerations", List.of())));
        calls.put("activate", args("scope", SLUG, "type", FACTS, "version", 999));
        calls.put("tag_attach", args("address", address, "tag", "no-such-tag"));
        calls.put("tag_detach", args("address", address, "tag", "no-such-tag"));
        calls.put("book", args("address", address, "instance", "https://instances.example/run/1",
            "entries", List.of(Map.of("criterion", 9999, "status", "met",
                "evidence", "a report"))));
        calls.put("addendum", args("address", address, "text", "   "));

        List<String> tools = Mcp.rpc("tools/list", Map.of()).jsonPath()
            .getList("result.tools.name", String.class);
        assertThat(calls.keySet().stream().map(verb -> "worklist_" + verb).toList())
            .as("every call the declaration lists is made here, so a new one turns this red")
            .containsExactlyInAnyOrderElementsOf(tools);

        filter.reset();
        SoftAssertions soft = new SoftAssertions();
        calls.forEach((tool, arguments) -> {
            Response answer = Mcp.call("worklist_" + tool, arguments);
            soft.assertThat(answer.asString()).as("%s answers", tool)
                .doesNotContain("UNEXPECTED_FAILURE");
            soft.assertThat(filter.listingCalls()).as("%s asks no listing question", tool)
                .isEmpty();
        });
        soft.assertThat(filter.answeredCalls()).as("the calls that answer values reached the "
            + "filter, so the calls were made").isNotEmpty();
        soft.assertAll();
    }

    // ====================================================================
    // R5: one read of the declarations per listing
    // ====================================================================

    @Test
    void r5_a_sort_by_a_name_declared_while_the_filter_is_asked_is_undeclared() {
        String type = "race-unsorted";
        ControlFields.inForce(SLUG, type, Schemas.version(Schemas.optional("p1_key", "text")));
        intake(type, "p1 keyed", values("p1_key", "k"));

        filter.reset();
        filter.during(() -> nextVersion(type, 2, "p1 rest", values("p1_rest", LATE_RANK),
            Schemas.optional("p1_key", "text"), Schemas.optional("p1_rest", "number")));
        Response rest = given().queryParam("filter.fields.p1_key", "k")
            .queryParam("sort", "fields.p1_rest").get(collection());
        assertThat(filter.acted()).as("the version was put in force during the question")
            .isEqualTo("committed");
        assertThat(rest.jsonPath().getString("reason"))
            .as("RED STATE expected: the sort reads the declarations the filter was asked "
                + "about, which did not know the name: %s", rest.asString())
            .isEqualTo("SORT_UNDECLARED");
        assertThat(rest.jsonPath().getList("data.offenders", String.class))
            .containsExactly("sort");

        filter.reset();
        filter.during(() -> nextVersion(type, 3, "p1 mcp", values("p1_mcp", LATE_RANK),
            Schemas.optional("p1_key", "text"), Schemas.optional("p1_rest", "number"),
            Schemas.optional("p1_mcp", "number")));
        Response mcp = Mcp.call("worklist_query", Map.of("scope", SLUG,
            "selector", Selector.ITEM, "filter", Map.of("fields.p1_key", "k"),
            "sort", "fields.p1_mcp"));
        assertThat(filter.acted()).isEqualTo("committed");
        assertThat(Mcp.reason(mcp)).as("RED STATE expected, over MCP: %s", mcp.asString())
            .isEqualTo("SORT_UNDECLARED");
        assertThat(mcpOffenders(mcp)).containsExactly("sort");

        filter.reset();
        Response after = given().queryParam("filter.fields.p1_key", "k")
            .queryParam("sort", "fields.p1_mcp").get(collection());
        assertThat(after.statusCode()).as(after.asString()).isEqualTo(200);
        assertThat(filter.listingCalls())
            .as("a call after it asks about the name; the key with each of the three versions")
            .containsExactly(new ListingReadFilter.Listing("p1_key",
                    List.of("text", "text", "text"), told()),
                new ListingReadFilter.Listing("p1_mcp", List.of("number"), told()));
    }

    @Test
    void r5_a_value_under_a_declaration_made_while_the_filter_is_asked_does_not_sort() {
        String type = "race-sorted";
        ControlFields.inForce(SLUG, type, Schemas.version(Schemas.optional("p2_rank", "number")));
        intake(type, "p2 ten", values("p2_rank", 10));
        intake(type, "p2 twenty", values("p2_rank", 20));

        filter.reset();
        filter.during(() -> nextVersion(type, 2, "p2 late", values("p2_rank", LATE_RANK),
            Schemas.optional("p2_rank", "number")));
        Response first = given().queryParam("sort", "fields.p2_rank")
            .queryParam("direction", "desc").queryParam("page_size", 3).get(collection());
        assertThat(filter.acted()).as("the version was put in force during the question")
            .isEqualTo("committed");
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(200);
        assertThat(first.jsonPath().getList("objects.fields.title", String.class))
            .as("RED STATE expected: the value %s under the new declaration would lead the "
                + "list; the item stands first among the items without a value", LATE_RANK)
            .containsExactly("p2 twenty", "p2 ten", "p2 late");
        String cursor = first.jsonPath().getString("next_cursor");
        assertThat(cursor).as("the items without a value of the other types follow")
            .isNotNull();
        assertThat(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8))
            .as("the cursor that ends with the item carries no value of it")
            .doesNotContain(LATE_RANK.toPlainString());

        List<String> walked = new ArrayList<>(
            first.jsonPath().getList("objects.fields.title", String.class));
        while (cursor != null) {
            Response next = given().queryParam("sort", "fields.p2_rank")
                .queryParam("direction", "desc").queryParam("page_size", 3)
                .queryParam("after", cursor).get(collection());
            assertThat(next.statusCode()).as(next.asString()).isEqualTo(200);
            walked.addAll(next.jsonPath().getList("objects.fields.title", String.class));
            cursor = next.jsonPath().getString("next_cursor");
        }
        assertThat(walked).as("each item of the type once over the walk")
            .filteredOn(title -> title.startsWith("p2 "))
            .containsExactly("p2 twenty", "p2 ten", "p2 late");
    }

    @Test
    void r5_a_value_under_a_declaration_made_while_the_filter_is_asked_does_not_match() {
        String type = "race-filtered";
        ControlFields.inForce(SLUG, type, Schemas.version(Schemas.optional("p3_code", "text")));
        intake(type, "p3 old", values("p3_code", "old"));

        filter.reset();
        filter.during(() -> nextVersion(type, 2, "p3 new", values("p3_code", "only-new"),
            Schemas.optional("p3_code", "text")));
        Response listed = given().queryParam("filter.fields.p3_code", "only-new")
            .get(collection());
        assertThat(filter.acted()).as("the version was put in force during the question")
            .isEqualTo("committed");
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        assertThat(listed.jsonPath().getList("objects.fields.title", String.class))
            .as("RED STATE expected: the filter has no alternative under a declaration "
                + "it was not asked about")
            .isEmpty();
    }

    @Test
    void r5_without_an_action_the_same_calls_answer_as_before() {
        String type = "race-quiet";
        ControlFields.inForce(SLUG, type, Schemas.version(Schemas.optional("q_key", "text"),
            Schemas.optional("q_rank", "number")));
        intake(type, "q one", values("q_key", "k", "q_rank", 1));
        intake(type, "q two", values("q_key", "k", "q_rank", 2));
        intake(type, "q other", values("q_key", "other"));
        intake(type, "q none", values("q_key", "k"));
        filter.reset();

        Response unsorted = given().queryParam("filter.fields.q_key", "k")
            .queryParam("sort", "fields.q_undeclared").get(collection());
        assertThat(unsorted.jsonPath().getString("reason")).as(unsorted.asString())
            .isEqualTo("SORT_UNDECLARED");
        assertThat(unsorted.jsonPath().getList("data.offenders", String.class))
            .containsExactly("sort");
        Response overMcp = Mcp.call("worklist_query", Map.of("scope", SLUG,
            "selector", Selector.ITEM, "filter", Map.of("fields.q_key", "k"),
            "sort", "fields.q_undeclared"));
        assertThat(Mcp.reason(overMcp)).as(overMcp.asString()).isEqualTo("SORT_UNDECLARED");

        Response sorted = given().queryParam("filter.fields.q_key", "k")
            .queryParam("sort", "fields.q_rank").queryParam("direction", "desc")
            .get(collection());
        assertThat(sorted.statusCode()).as(sorted.asString()).isEqualTo(200);
        assertThat(sorted.jsonPath().getList("objects.fields.title", String.class))
            .as("by the value, then the item without one")
            .containsExactly("q two", "q one", "q none");

        Response filtered = given().queryParam("filter.fields.q_key", "k").get(collection());
        assertThat(filtered.jsonPath().getList("objects.fields.title", String.class))
            .containsExactly("q one", "q two", "q none");
        assertThat(filter.listingCalls()).extracting(ListingReadFilter.Listing::name)
            .as("the filter over REST, the filter over MCP, the filter and the sort, the filter")
            .containsExactly("q_key", "q_key", "q_key", "q_rank", "q_key");
        assertThat(filter.acted()).as("no action was armed").isNull();
    }

    /**
     * Defines and puts in force the version of the number given, then takes
     * in an item of the title and the values given under it, each a call of
     * its own that commits.
     */
    @SafeVarargs
    private static void nextVersion(String type, int version, String title,
                                    Map<String, Object> written, Map<String, Object>... fields) {
        Response defined = ControlFields.define(SLUG, type, Schemas.version(fields));
        assertThat(defined.statusCode()).as("define: %s", defined.asString()).isEqualTo(200);
        Response activated = ControlFields.activate(SLUG, type, version);
        assertThat(activated.statusCode()).as("activate: %s", activated.asString())
            .isEqualTo(200);
        intake(type, title, written);
    }

    // ====================================================================

    /** The facts every question of this class is told: the fixture's subject, the named rights. */
    private static CallerFacts told() {
        return new CallerFacts(SurfaceFixture.MEMBER, NamedCallFacts.NAMED);
    }

    /**
     * A listing refused over REST and over MCP alike: {@code ROLE_INSUFFICIENT}
     * with the message of the listing, the offenders given, and the value sent
     * in neither answer.
     */
    private static void assertListingRefused(Map<String, Object> restQuery,
                                             Map<String, Object> mcpArguments,
                                             List<String> offenders) {
        Response rest = given().queryParams(restQuery).get(collection());
        assertThat(rest.statusCode()).as("RED STATE, observed: %s", rest.asString())
            .isEqualTo(403);
        assertThat(rest.jsonPath().getString("reason")).isEqualTo("ROLE_INSUFFICIENT");
        assertThat(rest.jsonPath().getString("message")).isEqualTo(REFUSED_MESSAGE);
        assertThat(rest.jsonPath().getList("data.offenders", String.class))
            .containsExactlyElementsOf(offenders);
        assertThat(rest.jsonPath().getMap("data").keySet())
            .as("the call and the offenders, and nothing else")
            .containsExactlyInAnyOrder("attempted", "offenders");
        assertThat(rest.asString()).doesNotContain(SENT);

        Map<String, Object> arguments = new LinkedHashMap<>(mcpArguments);
        arguments.put("scope", SLUG);
        arguments.put("selector", Selector.ITEM);
        Response mcp = Mcp.call("worklist_query", arguments);
        Map<String, Object> refusal = Mcp.refusal(mcp);
        assertThat(refusal.get("reason")).as(mcp.asString()).isEqualTo("ROLE_INSUFFICIENT");
        assertThat(refusal.get("message")).isEqualTo(REFUSED_MESSAGE);
        assertThat(mcpOffenders(mcp)).containsExactlyElementsOf(offenders);
        assertThat(mcp.asString()).doesNotContain(SENT);
    }

    private static List<String> mcpOffenders(Response refused) {
        return refused.jsonPath().getList("result.structuredContent.data.offenders", String.class);
    }

    /** The statements Hibernate prepared while the action ran. */
    private static List<String> recorded(Runnable action) {
        RecordedStatements.start();
        List<String> statements;
        try {
            action.run();
        } finally {
            statements = RecordedStatements.stop();
        }
        return statements;
    }

    /** The tables of the rows of items the statements name. */
    private static Set<String> itemTables(List<String> statements) {
        Set<String> named = new LinkedHashSet<>();
        for (String sql : statements) {
            Matcher table = TABLE.matcher(sql);
            while (table.find()) {
                if (ITEM_ROWS.contains(table.group(1))) {
                    named.add(table.group(1));
                }
            }
        }
        return named;
    }

    private static String collection() {
        return "/api/" + SLUG + "/" + Selector.ITEM;
    }

    private static String address(Response item) {
        return item.jsonPath().getString("address");
    }

    private static String path(Response item) {
        String address = address(item);
        return collection() + "/" + address.substring(address.lastIndexOf('/') + 1);
    }

    private static Response intake(String type, Map<String, Object> values) {
        return intake(type, "an intake", values);
    }

    private static Response intake(String type, String title, Map<String, Object> values) {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", title, "status", "open", "type", type, "values", values))
            .post(collection() + "?submit=true");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created;
    }

    private static void updated(Response item, Map<String, Object> values) {
        Response updated = given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + item.jsonPath().getString("fields.conflict_token") + "\"")
            .body(Map.of("values", values))
            .patch(path(item));
        assertThat(updated.statusCode()).as(updated.asString()).isEqualTo(200);
    }

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return values;
    }

    private static Map<String, Object> args(@Nullable Object... pairs) {
        Map<String, Object> args = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            args.put((String) pairs[i], pairs[i + 1]);
        }
        return args;
    }
}
