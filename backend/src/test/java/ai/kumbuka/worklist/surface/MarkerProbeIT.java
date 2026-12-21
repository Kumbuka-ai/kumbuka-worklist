/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.domain.ItemLifecycle;
import ai.kumbuka.worklist.domain.ItemService;
import ai.kumbuka.worklist.domain.ItemTypeService;
import ai.kumbuka.worklist.domain.IterationService;
import ai.kumbuka.worklist.domain.MilestoneService;
import ai.kumbuka.worklist.domain.Schemas;
import ai.kumbuka.worklist.domain.ScopeSettingService;
import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.SelectorRegistry;
import ai.kumbuka.worklist.domain.VocabularyRegistry;
import ai.kumbuka.worklist.domain.WorkstreamService;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.ExtractableResponse;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;

/**
 * The marker probe of DEC-0043 R18 and R19, over every verb on both paths.
 *
 * <p>A marked value is put in every place a caller can put one -- the protocol
 * method, the tool name, an argument's name and its value, every part of an
 * address, a field's name and its value, an entry of a list, a header, the raw
 * body -- and each refusal the place can provoke is provoked. The marker must
 * appear nowhere in the answer: not in {@code message}, not in any member of
 * {@code data}, not in the protocol envelope around it. The probe reads the
 * whole answer as text, so a member nobody thought to check is checked too.
 *
 * <p>The tenant's vocabulary is the second marker. The scope is staged with a
 * status, a workstream, an item type, a value of an enumeration and a relation
 * type whose names carry it, and the refusals that concern those values must
 * not name them either: R18 binds the tenant's vocabulary as it binds the
 * caller's input. A control field is named by its path where a refusal
 * concerns it (REA-0019 D7), so the field of the staged type is unmarked.
 *
 * <p>{@code QueryRefusalWordingIT} holds the same probe for {@code query} alone,
 * with its wording checks; this class carries it to every other verb and to the
 * protocol layer. What a call the caller made to read answers -- an object and
 * its fields -- is outside R18 and outside this probe; the {@code warnings} of a
 * planning answer are notices and inside it.
 *
 * <p>This is the marked test of C8.8: {@link
 * #every_code_a_call_here_can_raise_is_raised_and_repeats_no_marked_value} raises
 * each code of {@link RefusalCode} the staged scope can provoke on the wire,
 * names it, and holds the refusal free of the marked values. The conformance
 * kit's {@code RefusalCoverageProbe} reads the codes named there; a code that
 * needs a state of its own -- a hundred open iterations, a withdrawn
 * workstream, a session the platform did not bind -- is raised by the test the
 * guard profile registers for it.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class MarkerProbeIT {

    /** The caller's marker. Lower case so it is a valid scope label and token. */
    private static final String MARKER = "zqmarkerzq";

    /** The tenant's marker, carried by every name the scope declares. */
    private static final String TENANT = "zqtenantzq";

    private static final String MARKER_UUID = "0badc0de-0000-4000-8000-00000000beef";

    private static final String SCOPE = "marker-probe";
    private static final UUID SCOPE_ID = UUID.fromString("5d4c3b2a-1f0e-4d9c-8b7a-6f5e4d3c2b1a");

    /** A locked scope of the same tenant, staged like the first. */
    private static final String LOCKED = "marker-probe-locked";
    private static final UUID LOCKED_ID = UUID.fromString("5d4c3b2a-1f0e-4d9c-8b7a-6f5e4d3c2b1b");

    private static final String OPEN = TENANT + "-open";
    private static final String DONE = TENANT + "-done";
    private static final String WORKSTREAM = TENANT + "-ws";
    private static final String TYPE = TENANT + "-type";
    private static final String OPTION = TENANT + "-option";

    /**
     * The control field of the marked type. Unmarked: a refusal of the check
     * of a control field names it by its path {@code fields.values.<field>}
     * (REA-0019 D7), and the field is the version's, not a value.
     */
    private static final String FIELD = "level";

    /** The number of the open item of the marked type, staged after the two open items. */
    private static final long TYPED_ITEM = 3;
    private static final String RELATION = TENANT + "-rel";

    private static boolean staged;

    @Inject TestIdentityAssociation identity;
    @Inject ScopeSettingService settings;
    @Inject ItemTypeService itemTypes;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;
    @Inject ItemService items;
    @Inject IterationService iterations;
    @Inject MilestoneService milestones;

    @BeforeEach
    void stageOnce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        if (!staged) {
            stage();
            staged = true;
        }
    }

    // ======================================================================
    // The protocol layer
    // ======================================================================

    @Test
    void the_protocol_layer_answers_an_invented_name_with_the_declared_ones() {
        SoftAssertions soft = new SoftAssertions();

        String method = rpc(Map.of("jsonrpc", "2.0", "id", 1, "method", MARKER));
        absent(soft, "unknown method", method);
        soft.assertThat(method).as("the declared methods are named").contains("tools/call");

        String tool = mcpRaw(MARKER, Map.of());
        absent(soft, "unknown tool", tool);
        soft.assertThat(tool).as("the declared tools are named").contains("query");

        soft.assertAll();
    }

    // ======================================================================
    // Every tool, with a marker in every argument place
    // ======================================================================

    @Test
    void no_tool_repeats_a_marked_argument_name_or_value() {
        SoftAssertions soft = new SoftAssertions();
        String item = address(Selector.ITEM, 1);
        String other = address(Selector.ITEM, 2);
        String iteration = address(Selector.ITERATION, 1);
        String milestone = address(Selector.MILESTONE, 1);
        String membership = "worklist://" + SCOPE + "/iteration/1/1";

        // An invented argument name, with a marked value, on every declared tool.
        Map<String, Map<String, Object>> minimal = new LinkedHashMap<>();
        minimal.put("create", Map.of("scope", SCOPE, "selector", Selector.ITEM));
        minimal.put("read", Map.of("address", item));
        minimal.put("update", Map.of("address", item, "conflict_token", "t"));
        minimal.put("query", Map.of("scope", SCOPE, "selector", Selector.ITEM));
        minimal.put("close", Map.of("address", milestone, "conflict_token", "t"));
        minimal.put("advance", Map.of("scope", SCOPE, "selector", Selector.ITERATION));
        minimal.put("plan", Map.of("address", membership, "conflict_token", "t"));
        minimal.put("unplan", Map.of("address", membership, "conflict_token", "t"));
        minimal.put("relate", Map.of("address", item, "conflict_token", "t"));
        minimal.put("unrelate", Map.of("address", item, "conflict_token", "t"));
        minimal.put("validate", Map.of("scope", SCOPE, "selector", Selector.ITEM));
        minimal.put("tag_attach", Map.of("address", item));
        minimal.put("tag_detach", Map.of("address", item));
        minimal.put("book", Map.of("address", item));
        minimal.put("submit", Map.of("address", item, "conflict_token", "t"));
        minimal.put("discard", Map.of("address", item, "conflict_token", "t"));
        minimal.put("start", Map.of("address", item, "conflict_token", "t"));
        minimal.put("return", Map.of("address", item, "conflict_token", "t"));
        minimal.put("addendum", Map.of("address", item));
        minimal.put("type_declare", Map.of("scope", SCOPE, "name", "probe"));
        minimal.put("define", Map.of("scope", SCOPE, "type", "probe"));
        minimal.put("activate", Map.of("scope", SCOPE, "type", "probe", "version", 1));
        minimal.put("history", Map.of("address", item, "field", "probe"));
        minimal.forEach((tool, args) -> {
            Map<String, Object> with = new LinkedHashMap<>(args);
            with.put(MARKER, MARKER);
            String answer = mcpRaw(tool, with);
            absent(soft, tool + " with an invented argument", answer);
            soft.assertThat(answer).as("%s refuses it as ARGUMENT_UNKNOWN", tool)
                .contains("ARGUMENT_UNKNOWN");
        });

        // The name of a control field, where a call names one: the history
        // of a field, a filter and a sort of a listing (REA-0019 D7, D9).
        absent(soft, "history of a field", mcpRaw("history",
            Map.of("address", item, "field", MARKER)));
        absent(soft, "filter by a field", mcpRaw("query", Map.of("scope", SCOPE,
            "selector", Selector.ITEM, "filter", Map.of("fields." + MARKER, MARKER))));
        absent(soft, "sort by a field", mcpRaw("query", Map.of("scope", SCOPE,
            "selector", Selector.ITEM, "sort", "fields." + MARKER)));
        absent(soft, "filter by a declared field", mcpRaw("query", Map.of("scope", SCOPE,
            "selector", Selector.ITEM, "filter", Map.of("fields." + FIELD, MARKER))));

        // A cursor, which the service reads as its own: CURSOR_MALFORMED.
        absent(soft, "after of a history", mcpRaw("history", Map.of(
            "address", address(Selector.ITEM, 3), "field", FIELD, "after", MARKER)));
        absent(soft, "after of a query", mcpRaw("query", Map.of("scope", SCOPE,
            "selector", Selector.ITEM, "after", MARKER)));

        // Every address part.
        for (String address : List.of(MARKER, "worklist://" + MARKER + "/item/1",
                "worklist://" + SCOPE + "/" + MARKER + "/1",
                "worklist://" + SCOPE + "/item/" + MARKER,
                "worklist://" + SCOPE + "/iteration/1/" + MARKER,
                "worklist://" + SCOPE + "/item/1/2/" + MARKER,
                "zq" + MARKER + "://" + SCOPE + "/item/1")) {
            absent(soft, "read at " + address, mcpRaw("read", Map.of("address", address)));
        }
        for (String view : List.of(MARKER, "Zq" + MARKER)) {
            absent(soft, "create in view " + view, mcpRaw("create",
                Map.of("scope", SCOPE, "selector", view, "fields", Map.of("title", "x"))));
        }
        absent(soft, "create in scope", mcpRaw("create",
            Map.of("scope", MARKER, "selector", Selector.ITEM, "fields", Map.of("title", "x"))));

        // The fields of a write: a name, and every value that names something.
        Map<String, Object> base = Map.of("title", "marked", "status", OPEN);
        List<Map<String, Object>> fieldCases = List.of(
            with(base, MARKER, MARKER),
            with(base, "status", MARKER),
            with(base, "status", MARKER_UUID),
            with(base, "workstream", MARKER),
            with(base, "milestone", MARKER),
            with(base, "type", MARKER),
            with(base, "values", MARKER),
            with(base, "relations", List.of(Map.of("type", MARKER, "item", other))),
            with(base, "relations", List.of(Map.of("type", RELATION, "item", MARKER))),
            with(base, "relations", List.of(Map.of("type", RELATION,
                "item", "worklist://" + MARKER + "/item/1"))),
            with(base, "relations", List.of(Map.of("type", RELATION,
                "item", "worklist://" + SCOPE + "/item/" + MARKER))),
            with(base, "relations", MARKER),
            with(base, "references", List.of(Map.of(MARKER, MARKER))),
            with(base, "references", List.of(MARKER)));
        for (Map<String, Object> fields : fieldCases) {
            absent(soft, "create item " + fields.keySet(), mcpRaw("create",
                Map.of("scope", SCOPE, "selector", Selector.ITEM, "fields", fields)));
        }
        // The control fields of an open item of the marked type: a draft takes
        // its values unchecked, so the check that refuses them is the act of
        // an open item (REA-0026 D12).
        String typed = address(Selector.ITEM, TYPED_ITEM);
        List<Map<String, Object>> valueCases = List.of(Map.of(MARKER, MARKER),
            Map.of(FIELD, MARKER), Map.of(FIELD, List.of(OPTION)));
        for (Map<String, Object> values : valueCases) {
            absent(soft, "update the control fields " + values.keySet(), mcpRaw("update",
                Map.of("address", typed, "conflict_token", tokenOf(typed),
                    "fields", Map.of("values", values))));
        }
        absent(soft, "create with fields as text", mcpRaw("create",
            Map.of("scope", SCOPE, "selector", Selector.ITEM, "fields", MARKER)));
        absent(soft, "create milestone with a marked status", mcpRaw("create",
            Map.of("scope", SCOPE, "selector", Selector.MILESTONE,
                "fields", Map.of("title", "x", "status", MARKER))));
        absent(soft, "create milestone with a marked kind", mcpRaw("create",
            Map.of("scope", SCOPE, "selector", Selector.MILESTONE,
                "fields", Map.of("title", "x", "kind", MARKER))));
        absent(soft, "create iteration with a marked rank", mcpRaw("create",
            Map.of("scope", SCOPE, "selector", Selector.ITERATION,
                "fields", Map.of("title", "x", "motto", "m", "description", "d",
                    "rank", MARKER))));

        // The arguments of the transitions and the graph verbs.
        staleAbsent(soft, "update with a marked token", mcpRaw("update",
            Map.of("address", item, "conflict_token", MARKER, "fields", Map.of("title", "y"))));
        absent(soft, "update into a marked status", mcpRaw("update",
            Map.of("address", item, "conflict_token", tokenOf(item),
                "fields", Map.of("status", MARKER))));
        absent(soft, "attach a marked tag", mcpRaw("tag_attach",
            Map.of("address", item, "tag", MARKER)));
        absent(soft, "book a marked criterion", mcpRaw("book",
            Map.of("address", item, "instance", "https://instances.example/run/1",
                "entries", List.of(Map.of("criterion", MARKER, "status", "met",
                    "evidence", "a report")))));
        absent(soft, "book a marked status", mcpRaw("book",
            Map.of("address", item, "instance", "https://instances.example/run/1",
                "entries", List.of(Map.of("criterion", 1, "status", MARKER,
                    "evidence", "a report")))));
        absent(soft, "book a marked entry member", mcpRaw("book",
            Map.of("address", item, "instance", "https://instances.example/run/1",
                "entries", List.of(Map.of(MARKER, MARKER)))));
        absent(soft, "read with a marked ledger option", mcpRaw("read",
            Map.of("address", item, "fulfilment", MARKER)));
        absent(soft, "relate to a marked item", mcpRaw("relate",
            Map.of("address", item, "conflict_token", tokenOf(item),
                "to_item", MARKER, "type", RELATION)));
        absent(soft, "relate with a marked type", mcpRaw("relate",
            Map.of("address", item, "conflict_token", tokenOf(item),
                "to_item", other, "type", MARKER)));
        absent(soft, "unrelate an absent edge", mcpRaw("unrelate",
            Map.of("address", item, "conflict_token", tokenOf(item),
                "to_item", other, "type", RELATION, "reason", MARKER)));
        absent(soft, "unrelate with an empty reason", mcpRaw("unrelate",
            Map.of("address", item, "conflict_token", tokenOf(item),
                "to_item", other, "type", RELATION, "reason", " ")));
        absent(soft, "read with a marked option for cancelled edges", mcpRaw("read",
            Map.of("address", item, "cancelled", MARKER)));
        // The status and the reason the transitions of an item take.
        absent(soft, "close an item into a marked status", mcpRaw("close",
            Map.of("address", item, "conflict_token", tokenOf(item), "status", MARKER)));
        absent(soft, "close an item into a marked identity", mcpRaw("close",
            Map.of("address", item, "conflict_token", tokenOf(item), "status", MARKER_UUID)));
        absent(soft, "start into a marked status", mcpRaw("start",
            Map.of("address", item, "conflict_token", tokenOf(item), "status", MARKER)));
        absent(soft, "return with a marked reason", mcpRaw("return",
            Map.of("address", item, "conflict_token", tokenOf(item), "reason", MARKER,
                "status", MARKER)));
        staleAbsent(soft, "submit with a marked token", mcpRaw("submit",
            Map.of("address", item, "conflict_token", MARKER_UUID)));
        absent(soft, "close an iteration with live memberships", mcpRaw("close",
            Map.of("address", iteration, "conflict_token", tokenOf(iteration),
                "produced", MARKER)));
        absent(soft, "plan an item twice", mcpRaw("plan",
            Map.of("address", membership, "conflict_token", tokenOf(iteration))));
        absent(soft, "an uncarried verb on a marked scope", mcpRaw("send",
            Map.of("scope", MARKER, "selector", Selector.ITEM)));
        absent(soft, "advance with a marked token", mcpRaw("advance",
            Map.of("scope", SCOPE, "selector", Selector.ITERATION, "conflict_token", MARKER)));

        soft.assertAll();
    }

    // ======================================================================
    // The REST surface
    // ======================================================================

    @Test
    void no_rest_call_repeats_a_marked_value() {
        SoftAssertions soft = new SoftAssertions();
        String itemPath = "/api/" + SCOPE + "/" + Selector.ITEM;

        absent(soft, "a body that is no JSON", post(itemPath, "{\"" + MARKER + "\": " + MARKER));
        absent(soft, "a field name", post(itemPath, Map.of("title", "x", MARKER, MARKER)));
        absent(soft, "a status", post(itemPath, Map.of("title", "x", "status", MARKER)));
        absent(soft, "a collection verb", post(itemPath + ":" + MARKER, Map.of()));
        absent(soft, "an item verb", post(itemPath + "/1:" + MARKER, Map.of()));
        absent(soft, "a body argument", post(itemPath + "/1:tag_attach", Map.of(MARKER, MARKER)));
        absent(soft, "a tag", post(itemPath + "/1:tag_attach", Map.of("tag", MARKER)));
        absent(soft, "a booking argument", post(itemPath + "/1:book", Map.of(MARKER, MARKER)));
        absent(soft, "a booked status", post(itemPath + "/1:book", Map.of(
            "instance", "https://instances.example/run/1", "entries", List.of(Map.of(
                "criterion", 1, "status", MARKER, "evidence", "a report")))));
        absent(soft, "a ledger option", given().queryParam("fulfilment", MARKER)
            .when().get(itemPath + "/1").then().extract().asString());
        absent(soft, "an option for cancelled edges", given().queryParam("cancelled", MARKER)
            .when().get(itemPath + "/1").then().extract().asString());
        absent(soft, "an unrelate reason", post(itemPath + "/1:unrelate", Map.of(
            "to_item", "worklist://" + SCOPE + "/item/2", "type", RELATION, "reason", MARKER)));
        absent(soft, "an edge", post(itemPath + "/1:relate", Map.of("to_item", MARKER,
            "type", MARKER)));
        staleAbsent(soft, "a stale token", given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + MARKER + "\"").body(Map.of("title", "y"))
            .when().patch(itemPath + "/1").then().extract().asString());
        absent(soft, "a query parameter name", given().queryParam(MARKER, MARKER)
            .when().get(itemPath).then().extract().asString());
        absent(soft, "a filter name", given().queryParam("filter." + MARKER, MARKER)
            .when().get(itemPath).then().extract().asString());
        absent(soft, "a control field as a filter key", given()
            .queryParam("filter.fields." + MARKER, "x")
            .when().get(itemPath).then().extract().asString());
        absent(soft, "a control field's filter value", given()
            .queryParam("filter.fields." + FIELD, MARKER)
            .when().get(itemPath).then().extract().asString());
        absent(soft, "a sort by a control field", given().queryParam("sort", "fields." + MARKER)
            .when().get(itemPath).then().extract().asString());
        absent(soft, "the cursor of a query", given().queryParam("after", MARKER)
            .when().get(itemPath).then().extract().asString());
        absent(soft, "the field of a history", given().queryParam("field", MARKER)
            .when().get(itemPath + "/3:history").then().extract().asString());
        absent(soft, "the cursor of a history", given().queryParam("field", FIELD)
            .queryParam("after", MARKER)
            .when().get(itemPath + "/3:history").then().extract().asString());
        absent(soft, "a surface header", given().header("Kumbuka-Surface", MARKER)
            .when().get(itemPath).then().extract().asString());
        absent(soft, "a scope", given().when().get("/api/" + MARKER + "/item/1")
            .then().extract().asString());
        absent(soft, "a view", given().when().get("/api/" + SCOPE + "/" + MARKER + "/1")
            .then().extract().asString());
        absent(soft, "a number", given().when().get(itemPath + "/" + MARKER)
            .then().extract().asString());

        soft.assertAll();
    }

    // ======================================================================
    // Every code a call can raise here, named
    // ======================================================================

    /**
     * Each code of the catalogue the staged scope can provoke on the wire,
     * raised with a marked value where the call has a place for one, and its
     * refusal held free of the marked values and of the tenant's vocabulary.
     * The code is named in each case, so that the refusal is the one the case
     * means and not merely some refusal.
     */
    @Test
    void every_code_a_call_here_can_raise_is_raised_and_repeats_no_marked_value() {
        SoftAssertions soft = new SoftAssertions();
        String itemPath = "/api/" + SCOPE + "/" + Selector.ITEM;
        String item = address(Selector.ITEM, 1);
        String other = address(Selector.ITEM, 2);
        String iteration = address(Selector.ITERATION, 1);
        String membership = "worklist://" + SCOPE + "/iteration/1/1";

        // The transport and the grammar of a call.
        raised(soft, "PAYLOAD_MALFORMED", "a body that is no JSON",
            post(itemPath, "{\"" + MARKER + "\": " + MARKER));
        raised(soft, "HEADER_INVALID", "a surface header", given()
            .header("Kumbuka-Surface", MARKER).when().get(itemPath).then().extract().asString());
        raised(soft, "VERB_NOT_CARRIED", "a method the route does not carry", given()
            .contentType(ContentType.JSON).body(Map.of("title", MARKER))
            .when().put(itemPath + "/1").then().extract().asString());
        raised(soft, "VERB_UNCARRIED", "a verb the scheme carries elsewhere",
            post(itemPath + "/1:send", Map.of()));
        raised(soft, "ADDRESS_TRUNCATED", "a verb of an object on a collection",
            post(itemPath + ":close", Map.of()));
        raised(soft, "SELECTOR_DECLARED_NOT_WRITTEN", "a create on the workstream view",
            post("/api/" + SCOPE + "/" + Selector.WORKSTREAM,
                Map.of("token", MARKER, "description", MARKER)));
        raised(soft, "ADDRESS_READ_ONLY", "a write through the moving pointer", given()
            .contentType(ContentType.JSON)
            .header("If-Match", "\"" + tokenOf(iteration) + "\"")
            .body(Map.of("motto", MARKER))
            .when().patch("/api/" + SCOPE + "/" + Selector.ITERATION + "/" + AddressParser.CURRENT)
            .then().extract().asString());
        raised(soft, "CONFLICT_TOKEN_MISSING", "a write without its token", given()
            .contentType(ContentType.JSON).body(Map.of("title", MARKER))
            .when().patch(itemPath + "/1").then().extract().asString());
        raised(soft, "ADDRESS_MALFORMED", "a scope that is no label", mcpRaw("query",
            Map.of("scope", MARKER.toUpperCase(Locale.ROOT), "selector", Selector.ITEM)));
        raised(soft, "NOT_FOUND", "a scope nobody published", mcpRaw("read",
            Map.of("address", "worklist://" + MARKER + "/item/1")));
        raised(soft, "ARGUMENT_UNKNOWN", "an invented argument", mcpRaw("read",
            Map.of("address", item, MARKER, MARKER)));
        raised(soft, "ARGUMENT_MISSING", "a query without its view", mcpRaw("query",
            Map.of("scope", SCOPE)));
        raised(soft, "ARGUMENT_INVALID", "entries that are no list", mcpRaw("book",
            Map.of("address", item, "instance", "https://instances.example/run/1",
                "entries", MARKER)));

        // The fields of a write.
        raised(soft, "FIELD_NOT_SETTABLE", "a create naming its creator",
            post(itemPath, Map.of("title", "x", "status", OPEN, "creator", MARKER)));
        raised(soft, "FIELD_RETRACTED", "the retracted workstream of a milestone",
            post("/api/" + SCOPE + "/" + Selector.MILESTONE,
                Map.of("title", "x", "workstream", MARKER)));
        raised(soft, "VALUE_UNDECLARED", "a status the scope does not declare",
            post(itemPath, Map.of("title", "x", "status", MARKER)));
        raised(soft, "INVALID_VALUE", "a criterion the item never issued",
            post(itemPath + "/1:book", Map.of("instance", "https://instances.example/run/1",
                "entries", List.of(Map.of("criterion", 9999, "status", "met",
                    "evidence", MARKER)))));

        // The state of an object.
        staleRaised(soft, "CONFLICT_TOKEN_STALE", "an update with a marked token", mcpRaw("update",
            Map.of("address", item, "conflict_token", MARKER, "fields", Map.of("title", "y"))));
        raised(soft, "MEMBERSHIP_PRESENT", "an item planned twice", mcpRaw("plan",
            Map.of("address", membership, "conflict_token", tokenOf(iteration))));
        raised(soft, "TRANSITION_REFUSED", "an open item submitted", mcpRaw("submit",
            Map.of("address", other, "conflict_token", tokenOf(other))));

        // The scope's state, and the caller's permissions in it.
        raised(soft, "SCOPE_LOCKED", "a create in a locked scope", mcpRaw("create",
            Map.of("scope", LOCKED, "selector", Selector.ITEM,
                "fields", Map.of("title", MARKER, "status", OPEN))));
        SurfaceFixture.asReader(identity);
        raised(soft, "SCOPE_READ_ONLY", "a create by a reader", mcpRaw("create",
            Map.of("scope", SCOPE, "selector", Selector.ITEM,
                "fields", Map.of("title", MARKER, "status", OPEN))));
        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, SurfaceFixture.ITEM_AUTHOR);
        raised(soft, "ROLE_INSUFFICIENT", "an iteration created by an item author",
            mcpRaw("create", Map.of("scope", SCOPE, "selector", Selector.ITERATION,
                "fields", Map.of("title", MARKER, "motto", "m", "description", "d"))));
        SurfaceFixture.asMember(identity);

        soft.assertAll();
    }

    // ======================================================================
    // Notices
    // ======================================================================

    /**
     * A planning answer carries no notice: the platform constants of planning
     * surface only as a refusal (TAR-0002 B11), so the warning that a planning
     * write once carried is gone. The notice that remains, {@code validate}'s
     * finding of a blocking cycle, is provoked instead, over items whose
     * titles carry the caller's marker and a relation type that carries the
     * tenant's, and its message repeats neither.
     */
    @Test
    void a_notice_repeats_nothing_the_caller_or_the_tenant_wrote() {
        // Open, so that it may enter an iteration (REA-0011 Annex A1).
        Map<String, Object> created = items.read(SCOPE_ID, ItemLifecycle.open(items, SCOPE_ID,
            Map.of("title", MARKER, "status", OPEN, "milestone", 1)));
        Object number = created.get("number");
        String iteration = address(Selector.ITERATION, 1);
        ExtractableResponse<Response> planned = given().contentType(ContentType.JSON)
            .body(rpcCall("plan", Map.of(
                "address", "worklist://" + SCOPE + "/iteration/1/" + number,
                "conflict_token", tokenOf(iteration))))
            .when().post("/mcp").then().statusCode(200).extract();
        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(planned.jsonPath().getBoolean("result.isError"))
            .as("the plan is admitted").isFalse();
        soft.assertThat(planned.jsonPath()
                .getList("result.structuredContent.fields.warnings", String.class))
            .as("and a planning answer carries no notice").isEmpty();

        // a blocks b over the tenant's blocking relation type, and b blocks a.
        UUID a = (UUID) created.get("id");
        Map<String, Object> other = items.read(SCOPE_ID, ItemLifecycle.open(items, SCOPE_ID,
            Map.of("title", MARKER + " too", "status", OPEN)));
        UUID b = (UUID) other.get("id");
        String addressOfA = address(Selector.ITEM, number);
        String addressOfB = address(Selector.ITEM, other.get("number"));
        items.relate(SCOPE_ID, a, addressOfB, RELATION, itemToken(a));
        items.relate(SCOPE_ID, b, addressOfA, RELATION, itemToken(b));
        try {
            ExtractableResponse<Response> validated = given().contentType(ContentType.JSON)
                .body(rpcCall("validate", Map.of("scope", SCOPE, "selector", Selector.ITEM)))
                .when().post("/mcp").then().statusCode(200).extract();
            List<String> messages = validated.jsonPath()
                .getList("result.structuredContent.fields.findings.message", String.class);
            soft.assertThat(messages).as("the notice of a blocking cycle is provoked")
                .isNotEmpty();
            for (String message : messages) {
                soft.assertThat(message).doesNotContainIgnoringCase(MARKER)
                    .doesNotContainIgnoringCase(TENANT);
            }
        } finally {
            // The scope is shared by every case of this class: the ring goes.
            items.unrelate(SCOPE_ID, a, addressOfB, RELATION, "the ring goes",
                ItemLifecycle.CALLER, itemToken(a));
            items.unrelate(SCOPE_ID, b, addressOfA, RELATION, "the ring goes",
                ItemLifecycle.CALLER, itemToken(b));
        }
        soft.assertAll();
    }

    private String itemToken(UUID item) {
        return (String) items.read(SCOPE_ID, item).get("conflict_token");
    }

    // ======================================================================
    // Checks and transports
    // ======================================================================

    private static void absent(SoftAssertions soft, String what, String answer) {
        soft.assertThat(answer).as("%s: the caller's marker is absent from the answer", what)
            .doesNotContainIgnoringCase(MARKER);
        soft.assertThat(answer).as("%s: the tenant's vocabulary is absent from the answer", what)
            .doesNotContainIgnoringCase(TENANT);
        soft.assertThat(answer).as("%s: the marked identity is absent from the answer", what)
            .doesNotContainIgnoringCase(MARKER_UUID);
    }

    /** The refusal of one case: the code it names, and none of the marked values. */
    private static void raised(SoftAssertions soft, String code, String what, String answer) {
        absent(soft, what, answer);
        soft.assertThat(refusalOf(answer)).as("%s: refused as %s; answered %s", what, code,
            answer).containsEntry("reason", code);
    }

    /** The refusal of a stale token: its code, and the marked values only where they may stand. */
    private static void staleRaised(SoftAssertions soft, String code, String what,
                                    String answer) {
        staleAbsent(soft, what, answer);
        soft.assertThat(refusalOf(answer)).as("%s: refused as %s; answered %s", what, code,
            answer).containsEntry("reason", code);
    }

    /**
     * A stale token's refusal carries the object as it stands under
     * {@code data.fields} (DEC-0041, C8.7): what a read of it answers, which
     * is outside R18 like any read. The tenant's vocabulary may stand there
     * and nowhere else; the caller's marker and the marked identity stand
     * nowhere, that object included.
     */
    private static void staleAbsent(SoftAssertions soft, String what, String answer) {
        soft.assertThat(answer).as("%s: the caller's marker is absent from the answer", what)
            .doesNotContainIgnoringCase(MARKER);
        soft.assertThat(answer).as("%s: the marked identity is absent from the answer", what)
            .doesNotContainIgnoringCase(MARKER_UUID);
        Map<String, Object> envelope = refusalOf(answer);
        soft.assertThat(envelope).as("%s: refused", what).containsKey("reason");
        soft.assertThat(withoutTheObject(envelope).toString())
            .as("%s: the tenant's vocabulary is absent outside the object", what)
            .doesNotContainIgnoringCase(TENANT);
    }

    /** The refusal envelope of an answer, over either transport. */
    private static Map<String, Object> refusalOf(String answer) {
        io.restassured.path.json.JsonPath json = new io.restassured.path.json.JsonPath(answer);
        Map<String, Object> structured = json.getMap("result.structuredContent");
        return structured != null ? structured : json.getMap("$");
    }

    /** The envelope with the object's fields taken out of {@code data}, and the text around it. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> withoutTheObject(Map<String, Object> envelope) {
        Map<String, Object> rest = new LinkedHashMap<>(envelope);
        if (rest.get("data") instanceof Map<?, ?> data) {
            Map<String, Object> members = new LinkedHashMap<>((Map<String, Object>) data);
            members.remove("fields");
            rest.put("data", members);
        }
        return rest;
    }

    private static Map<String, Object> with(Map<String, Object> base, String name, Object value) {
        Map<String, Object> fields = new LinkedHashMap<>(base);
        fields.put(name, value);
        return fields;
    }

    private static String address(String view, Object number) {
        return "worklist://" + SCOPE + "/" + view + "/" + number;
    }

    private static Map<String, Object> rpcCall(String tool, Map<String, Object> arguments) {
        return Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/call",
            "params", Map.of("name", tool, "arguments", arguments));
    }

    private static String rpc(Map<String, Object> envelope) {
        return given().contentType(ContentType.JSON).body(envelope)
            .when().post("/mcp").then().extract().asString();
    }

    private static String mcpRaw(String tool, Map<String, Object> arguments) {
        return rpc(rpcCall(tool, arguments));
    }

    private static String tokenOf(String address) {
        return given().contentType(ContentType.JSON)
            .body(rpcCall("read", Map.of("address", address)))
            .when().post("/mcp").then().statusCode(200)
            .extract().jsonPath().getString("result.structuredContent.fields.conflict_token");
    }

    private static String post(String path, Object body) {
        Object sent = body instanceof String text ? text : body;
        return given().contentType(ContentType.JSON).body(sent)
            .when().post(path).then().extract().asString();
    }

    // ======================================================================
    // Staging
    // ======================================================================

    private void stage() {
        SurfaceFixture.publishScope(LOCKED, LOCKED_ID, "project", true);
        settings.create(LOCKED_ID, Map.of());
        for (String view : Selector.VIEWS) {
            selectors.open(LOCKED_ID, view);
        }
        vocabulary.declareStatus(LOCKED_ID, OPEN, 1, true, false, false, false);
        workstreams.requireDefault(LOCKED_ID);

        SurfaceFixture.publishScope(SCOPE, SCOPE_ID, "project", false);
        settings.create(SCOPE_ID, Map.of());
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE_ID, view);
        }
        vocabulary.declareStatus(SCOPE_ID, OPEN, 1, true, false, false, false);
        vocabulary.declareStatus(SCOPE_ID, DONE, 2, false, false, true, true);
        workstreams.requireDefault(SCOPE_ID);
        workstreams.declare(SCOPE_ID, WORKSTREAM, "a workstream named by the tenant");
        Schemas.inForce(itemTypes, SCOPE_ID, TYPE, Schemas.version(
            List.of(Schemas.field(FIELD, "choice", false, false, FIELD)),
            List.of(Schemas.enumeration(FIELD, OPTION))));
        vocabulary.declareRelationType(SCOPE_ID, RELATION, true, 1);

        Map<String, Object> milestone = milestones.create(SCOPE_ID,
            Map.of("title", "goal", "kind", "milestone")).answer();
        List<Object> numbers = new ArrayList<>();
        // Open items: the first is planned and both are booked on, which a
        // draft refuses (REA-0011 Annex A1).
        for (int i = 0; i < 2; i++) {
            numbers.add(items.read(SCOPE_ID, ItemLifecycle.open(items, SCOPE_ID, Map.of(
                "title", "marked " + i, "status", OPEN,
                "milestone", milestone.get("number")))).get("number"));
        }
        ItemLifecycle.open(items, SCOPE_ID, Map.of("title", "marked and typed", "status", OPEN,
            "type", TYPE));
        iterations.create(SCOPE_ID, Map.of("title", "first", "motto", "m", "description", "d"));
        given().contentType(ContentType.JSON)
            .body(rpcCall("plan", Map.of(
                "address", "worklist://" + SCOPE + "/iteration/1/" + numbers.get(0),
                "conflict_token", tokenOf(address(Selector.ITERATION, 1)))))
            .when().post("/mcp").then().statusCode(200);
    }
}
