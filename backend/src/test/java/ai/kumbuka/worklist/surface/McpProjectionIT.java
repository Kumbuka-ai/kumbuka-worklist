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
import io.restassured.path.json.JsonPath;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * The MCP exposition: a projection that omits and adds nothing.
 *
 * <p>What the static probe already establishes is that the tool list IS the
 * carried verb set — read from the same specification the REST half is read
 * from, and not from the routes. What only a call can establish is the two
 * halves below.
 *
 * <p><strong>The projection reaches the same acts.</strong> An object created
 * over MCP is readable over MCP at the address the answer named, which is what
 * "calls the surface rather than reimplementing it" looks like from outside.
 *
 * <p><strong>An omitted verb is answered by name.</strong> A verb absent from
 * {@code tools/list} still answers the typed refusal the REST surface gives,
 * and the two classes stay apart. An unknown-tool reply would send a caller
 * looking for a spelling; a category error tells them the act does not exist
 * here, and the unbuilt one tells them it is coming.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class McpProjectionIT {

    private static final UUID SCOPE_ID = UUID.fromString(SubstrateDatabaseResource.SCOPE_ID);

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject ai.kumbuka.worklist.domain.ScopeSettingService settings;

    @BeforeEach
    void stage() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE_ID, view);
        }
    }

    @Test
    void the_server_announces_itself_and_lists_the_carried_verbs() {
        rpc("initialize", Map.of())
            .body("result.protocolVersion", is("2025-06-18"))
            .body("result.serverInfo.name", is("kumbuka-worklist"));

        List<String> tools = rpc("tools/list", Map.of())
            .extract().path("result.tools.name");

        assertThat(tools)
            .as("MCP omits and never adds: the tool list is the carried verb set exactly, "
                + "and the verbs this scheme does not carry are absent from it")
            .containsExactlyInAnyOrderElementsOf(
                VerbSurfaceSpecification.verbsOf(VerbSurfaceSpecification.CARRIED).stream()
                    .map(verb -> "worklist_" + verb).toList());
    }

    /**
     * The tool list projects the declaration (C4.7): a closed set carries every
     * value the declaration names, the sort carries the pattern of its values,
     * the {@code rank} of the two planning axes and a control field of an item,
     * {@code fields.<name>}, among them (REA-0019 D7), and the view stays open,
     * whose unknown value the service refuses in its own check order. A bound
     * travels as JSON Schema spells it (C5.4). Written by hand, so that a value
     * the declaration gains or loses cannot reach the tool list unnoticed.
     */
    @Test
    void the_tool_list_closes_the_sort_with_its_pattern_and_leaves_the_view_open() {
        JsonPath list = rpc("tools/list", Map.of()).extract().jsonPath();
        String query = "result.tools.find { it.name == 'worklist_query' }.inputSchema.properties.";

        assertThat(list.getString(query + "sort.pattern"))
            .as("the assistant surface sorts by every declared sort, rank and a control "
                + "field included")
            .isEqualTo("^(id|created_at|rank|fields\\.[a-z][a-z0-9_]{0,62})$");
        assertThat(list.<Object>get(query + "sort.enum"))
            .as("an open set enumerates no value beside its pattern").isNull();
        String history = "result.tools.find { it.name == 'worklist_history' }.inputSchema.";
        assertThat(list.getList(history + "required", String.class))
            .as("the history of a field takes the item and the field")
            .containsExactly("address", "field");
        assertThat(list.getInt(history + "properties.page_size.maximum")).isEqualTo(200);
        assertThat(list.getInt(query + "page_size.minimum")).isEqualTo(1);
        assertThat(list.getInt(query + "page_size.maximum")).isEqualTo(200);
        assertThat(list.getList(query + "direction.enum", String.class))
            .containsExactly("asc", "desc");
        assertThat(list.getString(query + "selector.type"))
            .as("the path reaches the view argument, so its open set below is read, not missed")
            .isEqualTo("string");
        assertThat(list.getMap("result.tools.find { it.name == 'worklist_create' }"
                + ".inputSchema.properties"))
            .as("the assistant surface creates and submits in two acts (TAR-0002 B12): the "
                + "create tool carries no submit")
            .containsKey("fields")
            .doesNotContainKey("submit");
        for (String tool : list.getList("result.tools.name", String.class)) {
            assertThat(list.<Object>get("result.tools.find { it.name == '" + tool
                    + "' }.inputSchema.properties.selector.enum"))
                .as("%s leaves the view open in its schema", tool)
                .isNull();
        }
    }

    @Test
    void an_object_created_over_mcp_is_readable_over_mcp_at_the_address_it_answered() {
        String status = vocabulary
            .declareStatus(SCOPE_ID, "mcp-open", 1, true, false, false, false).name;

        String address = call("create", Map.of(
            "scope", SurfaceFixture.SCOPE,
            "selector", Selector.ITEM,
            "fields", Map.of("title", "an mcp probe", "status", status)))
            .body("result.isError", is(false))
            .extract().path("result.structuredContent.address");

        assertThat(address)
            .as("the answer carries the complete address, scheme included: over MCP there "
                + "is no request line for one to travel in, so it travels in the body")
            .startsWith(AddressParser.SCHEME + "://" + SurfaceFixture.SCOPE + "/"
                + Selector.ITEM + "/");

        call("read", Map.of("address", address))
            .body("result.isError", is(false))
            .body("result.structuredContent.fields.title", is("an mcp probe"));
    }

    /**
     * The whole chain over MCP, which is the only way "it reaches the same acts"
     * is a measurement rather than a claim.
     *
     * <p>One method for the same reason the REST coverage probe uses one: the
     * acts form a chain, and splitting it would mean staging the middle of it
     * behind the surface being probed.
     */
    @Test
    void every_declared_tool_reaches_its_act() {
        String status = vocabulary
            .declareStatus(SCOPE_ID, "mcp-chain-open", 3, true, false, false, false).name;
        String closed = vocabulary
            .declareStatus(SCOPE_ID, "mcp-chain-done", 4, false, false, true, true).name;
        String running = vocabulary
            .declareStatus(SCOPE_ID, "mcp-chain-running", 5, false, true, false, false).name;
        openTheScope();

        // The item type and its schema, through the three schema calls of the
        // item collection (REA-0019 D7): declared, a version defined, and that
        // version put in force by a person.
        call("type_declare", Map.of("scope", SurfaceFixture.SCOPE, "name", "task"))
            .body("result.isError", is(false))
            .body("result.structuredContent.fields.type", is("task"));
        int version = call("define", Map.of("scope", SurfaceFixture.SCOPE, "type", "task",
                "fields", Map.of("schema", List.of(Map.of("name", "estimate", "type", "text",
                    "many", false, "required", false)), "enumerations", List.of())))
            .body("result.isError", is(false))
            .body("result.structuredContent.fields.state", is("draft"))
            .extract().path("result.structuredContent.fields.version");
        call("activate", Map.of("scope", SurfaceFixture.SCOPE, "type", "task",
                "version", version))
            .body("result.isError", is(false))
            .body("result.structuredContent.fields.version", is(version))
            .body("result.structuredContent.fields.state", is("active"));

        // create makes a draft (REA-0011 D12); submit is a second act on MCP.
        String item = created(Selector.ITEM, Map.of("title", "an mcp chain", "status", status));
        String itemToken = call("submit", Map.of("address", item,
                "conflict_token", tokenOf(item)))
            .body("result.isError", is(false))
            .body("result.structuredContent.fields.phase", is("open"))
            .extract().path("result.structuredContent.fields.conflict_token");

        // The item is open: its content is frozen, so update writes a planning
        // field and the correction of its content is an addendum (REA-0011
        // D13). The addendum presents no token and leaves the item's as it is.
        itemToken = call("update", Map.of("address", item, "conflict_token", itemToken,
            "fields", Map.of("contributor", List.of("an mcp contributor"))))
            .body("result.structuredContent.fields.contributor[0]", is("an mcp contributor"))
            .extract().path("result.structuredContent.fields.conflict_token");
        call("addendum", Map.of("address", item, "text", "an mcp chain, corrected"))
            .body("result.isError", is(false))
            .body("result.structuredContent.fields.addenda[0].text", is("an mcp chain, corrected"))
            .body("result.structuredContent.fields.conflict_token", is(itemToken));

        call("query", Map.of("scope", SurfaceFixture.SCOPE, "selector", Selector.ITEM))
            .body("result.isError", is(false))
            .body("result.structuredContent.objects.size()",
                org.hamcrest.Matchers.greaterThan(0));

        String milestone = created(Selector.MILESTONE,
            Map.of("title", "an mcp goal", "vision", "the north star"));
        String iteration = created(Selector.ITERATION,
            Map.of("title", "mcp", "motto", "mcp",
                "description", "what this iteration contains"));

        pointAtMilestone(item, milestone);

        String membership = iteration + "/" + numberOf(item);
        String iterationToken = call("plan",
            Map.of("address", membership, "conflict_token", tokenOf(iteration)))
            .body("result.isError", is(false))
            .extract().path("result.structuredContent.fields.conflict_token");

        call("read", Map.of("address", membership))
            .body("result.structuredContent.fields.membership_status",
                org.hamcrest.Matchers.notNullValue());

        iterationToken = call("update", Map.of("address", membership,
            "conflict_token", iterationToken,
            "fields", Map.of("membership_status", "active")))
            .body("result.isError", is(false))
            .extract().path("result.structuredContent.fields.conflict_token");

        call("advance", Map.of("scope", SurfaceFixture.SCOPE,
            "selector", Selector.ITERATION, "conflict_token", settingToken()))
            .body("result.isError", is(false));

        iterationToken = call("unplan",
            Map.of("address", membership, "conflict_token", iterationToken))
            .body("result.isError", is(false))
            .extract().path("result.structuredContent.fields.conflict_token");

        call("close", Map.of("address", iteration, "conflict_token", iterationToken,
                "produced", "a test iteration outcome"))
            .body("result.structuredContent.fields.closed_at",
                org.hamcrest.Matchers.notNullValue());
        call("close", Map.of("address", milestone, "conflict_token", tokenOf(milestone)))
            .body("result.structuredContent.fields.status", is("closed"));

        // The item's phase moves through the transitions (REA-0011 D1): it
        // takes a type, starts, returns with a reason, and closes.
        itemToken = call("update", Map.of("address", item, "conflict_token", itemToken,
            "fields", Map.of("type", "task", "values", Map.of("estimate", "two days"))))
            .body("result.isError", is(false))
            .extract().path("result.structuredContent.fields.conflict_token");

        // The type brought the item its first act, which wrote the estimate:
        // its history holds that act alone (REA-0019 D7).
        List<Map<String, Object>> history = call("history", Map.of("address", item,
                "field", "estimate"))
            .body("result.isError", is(false))
            .extract().path("result.structuredContent.objects");
        assertThat(history).as("one entry, the act of the type").hasSize(1);
        Map<String, Object> entry = history.get(0);
        assertThat(entry).containsEntry("act", 1).containsEntry("kind", "retype")
            .containsEntry("actor", SurfaceFixture.MEMBER).containsEntry("value", "two days");
        assertThat(Instant.parse(String.valueOf(entry.get("at"))))
            .as("the time of the act, an instant").isNotNull();
        itemToken = call("start", Map.of("address", item, "conflict_token", itemToken,
                "status", running))
            .body("result.isError", is(false))
            .body("result.structuredContent.fields.phase", is("in_progress"))
            .body("result.structuredContent.fields.status", is("mcp-chain-running"))
            .extract().path("result.structuredContent.fields.conflict_token");
        itemToken = call("return", Map.of("address", item, "conflict_token", itemToken,
                "reason", "back to the pool", "status", status))
            .body("result.isError", is(false))
            .body("result.structuredContent.fields.phase", is("open"))
            .extract().path("result.structuredContent.fields.conflict_token");
        call("close", Map.of("address", item, "conflict_token", itemToken,
                "status", closed))
            .body("result.isError", is(false))
            .body("result.structuredContent.fields.phase", is("closed"))
            .body("result.structuredContent.fields.status", is("mcp-chain-done"))
            .body("result.structuredContent.fields.close_date",
                org.hamcrest.Matchers.notNullValue());

        // A draft is discarded: deleted, and its address names nothing.
        String draft = created(Selector.ITEM, Map.of("title", "an mcp draft", "status", status));
        call("discard", Map.of("address", draft, "conflict_token", tokenOf(draft)))
            .body("result.isError", is(false));
        call("read", Map.of("address", draft))
            .body("result.isError", is(true))
            .body("result.structuredContent.reason", is("NOT_FOUND"));
    }

    /**
     * The protocol's own faults, which are not refusals of a verb.
     *
     * <p>A JSON-RPC error says the call could not be made; every refusal in this
     * service is a call that was made and answered. Answering a refused verb as
     * a protocol error would tell a client to fix its transport when what it has
     * to fix is its expectation.
     */
    @Test
    void a_protocol_fault_is_a_json_rpc_error_and_a_refused_verb_is_not() {
        given().contentType(ContentType.JSON)
            .body(Map.of("jsonrpc", "1.0", "id", 1, "method", "tools/list"))
            .when().post("/mcp").then()
            .statusCode(200)
            .body("error.code", is(-32602));

        rpc("tools/frobnicate", Map.of())
            .body("error.code", is(-32601))
            .body("error.message", org.hamcrest.Matchers.containsString("tools/call"));

        // A notification carries no id and takes no answer. Answering one is a
        // protocol error on our side, not a courtesy.
        given().contentType(ContentType.JSON)
            .body(Map.of("jsonrpc", "2.0", "method", "tools/list"))
            .when().post("/mcp").then()
            .statusCode(202);
    }

    @Test
    void an_argument_the_schema_declares_required_is_refused_when_it_is_absent() {
        call("read", Map.of())
            .body("result.isError", is(true))
            .body("result.structuredContent.reason", is("ARGUMENT_MISSING"));

        call("create", Map.of("scope", SurfaceFixture.SCOPE))
            .body("result.isError", is(true))
            .body("result.structuredContent.reason", is("ARGUMENT_MISSING"));
    }

    @Test
    void a_verb_the_scheme_does_not_carry_is_answered_by_name_and_not_as_an_unknown_tool() {
        call("send", Map.of("address", SurfaceFixture.address(Selector.ITEM, 1)))
            .body("result.isError", is(true))
            .body("result.structuredContent.reason", is("VERB_UNCARRIED"));
    }

    // The counter-probe against an unbuilt verb answered by name lived here
    // before SPRINT_171.2 built the verbs that were then unbuilt and left the
    // class empty — the TSV under test/resources says so plainly. A probe
    // against VERB_UNBUILT now has no verb to point at; it will come back
    // when the surface has a planned-but-not-yet-built verb again, and stays
    // absent until then.

    /**
     * A tool this server does not have is a fault of the protocol, -32602, and
     * the answer names the tools it has (C4.3).
     */
    @Test
    void a_tool_this_server_does_not_have_is_a_malformed_call_and_says_so() {
        rpc("tools/call", Map.of("name", "frobnicate",
                "arguments", Map.of("address", SurfaceFixture.address(Selector.ITEM, 1))))
            .body("error.code", is(-32602))
            .body("error.data.accepts", org.hamcrest.Matchers.hasItem("worklist_read"))
            .body("$", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasKey("result")));
    }

    /**
     * The graph verbs and validate, exercised end to end over MCP.
     *
     * <p>The chain probe above walks the object lifecycle. This one walks the
     * graph verbs and validate, each one reached through the MCP adapter, its
     * projection of the surface, and the domain behind it.
     *
     * <p>Two items and one declared relation type are the whole of the
     * setup — the smallest scope in which relate and unrelate have a target.
     */
    @Test
    void the_graph_verbs_and_validate_reach_their_acts_over_mcp() {
        String status = vocabulary
            .declareStatus(SCOPE_ID, "carrier-open", 3, true, false, false, false).name;
        String relationTypeName = vocabulary
            .declareRelationType(SCOPE_ID, "carrier-relates", false, 1).name;

        String first = created(Selector.ITEM,
            Map.of("title", "the source", "status", status));
        String second = created(Selector.ITEM,
            Map.of("title", "the target", "status", status));

        // ---- relate + unrelate, at item depth ------------------------------
        String firstToken = tokenOf(first);
        firstToken = call("relate",
                Map.of("address", first,
                    "conflict_token", firstToken,
                    "to_item", second,
                    "type", relationTypeName))
            .body("result.isError", is(false))
            .extract().path("result.structuredContent.fields.conflict_token");
        call("unrelate",
                Map.of("address", first,
                    "conflict_token", firstToken,
                    "to_item", second,
                    "type", relationTypeName,
                    "reason", "the edge was a mistake"))
            .body("result.isError", is(false))
            .body("result.structuredContent.fields.cancelled_relations_count", is(1));

        // ---- validate: the scope walk at collection depth ------------------
        //
        // No cycles were asserted, so the report is empty and the store is
        // consistent. The point here is that the tool reaches its act and
        // answers under the projection this exposition holds.
        call("validate", Map.of("scope", SurfaceFixture.SCOPE, "selector", Selector.ITEM))
            .body("result.isError", is(false))
            .body("result.structuredContent.fields.findings",
                org.hamcrest.Matchers.notNullValue())
            .body("result.structuredContent.fields.consistent",
                org.hamcrest.Matchers.is(true));
    }

    /**
     * The check order reaches this exposition too.
     *
     * <p>Both adapters call one surface, so the order cannot drift between them
     * — but "cannot" is a claim about the construction, and this is the call
     * that shows it holding. A stranger asking about a scope they may not see
     * gets the not-found class, not the vocabulary refusal, over MCP as over
     * HTTP.
     */
    @Test
    void the_check_order_is_the_same_one_the_rest_surface_runs() {
        SurfaceFixture.asStranger(identity);

        call("send", Map.of("address", SurfaceFixture.address(Selector.ITEM, 1)))
            .body("result.isError", is(true))
            .body("result.structuredContent.reason", is("NOT_FOUND"));
    }

    /** One object, created over MCP, as its complete address. */
    private String created(String view, Map<String, Object> fields) {
        return call("create", Map.of(
            "scope", SurfaceFixture.SCOPE, "selector", view, "fields", fields))
            .body("result.isError", is(false))
            .extract().path("result.structuredContent.address");
    }

    private String tokenOf(String address) {
        return call("read", Map.of("address", address))
            .extract().path("result.structuredContent.fields.conflict_token");
    }

    /** The number part of an address, which is its last segment. */
    private static String numberOf(String address) {
        return address.substring(address.lastIndexOf('/') + 1);
    }

    /**
     * The scope's settings row, written by the act that opens the scope.
     *
     * <p>Written through the service because the surface does not carry it:
     * {@code scope_setting} has no view and is not addressed. A scope therefore
     * cannot be opened over the machine surface at all, which is reported rather
     * than worked around here. The opening names no number, so a scope opened
     * by an earlier run has nothing to change.
     */
    private void openTheScope() {
        try {
            settings.create(SCOPE_ID, Map.of());
        } catch (ai.kumbuka.worklist.domain.WorklistException alreadyOpen) {
            if (alreadyOpen.reason()
                    != ai.kumbuka.worklist.domain.WorklistException.Reason.SETTING_PRESENT) {
                throw alreadyOpen;
            }
        }
    }

    private String settingToken() {
        return (String) settings.read(SCOPE_ID).get("conflict_token");
    }

    /**
     * Points an item at a milestone, over JDBC and under the runtime role.
     *
     * <p>{@code item.update} against {@code milestone} is the settable path
     * and it runs the existence check; this fixture writes the column
     * directly so the projection case does not run the same guard the item
     * probes cover.
     */
    private static void pointAtMilestone(String itemAddress, String milestoneAddress) {
        ai.kumbuka.worklist.platform.PlatformFixture.run(
            "SELECT set_config('app.tenant_id', '"
                + SubstrateDatabaseResource.TENANT_ID + "', false)",
            "UPDATE worklist.item SET milestone_number = " + numberOf(milestoneAddress)
                + " WHERE scope_id = '" + SCOPE_ID + "' AND number = "
                + numberOf(itemAddress));
    }

    private static ValidatableResponse call(String tool, Map<String, Object> arguments) {
        return rpc("tools/call", Map.of("name", tool, "arguments", arguments));
    }

    private static ValidatableResponse rpc(String method, Map<String, Object> params) {
        return given()
            .contentType(ContentType.JSON)
            .body(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params))
            .when().post("/mcp")
            .then()
            .statusCode(200);
    }
}
