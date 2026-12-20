/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.domain.ScopeSettingService;
import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.SelectorRegistry;
import ai.kumbuka.worklist.domain.VocabularyRegistry;
import ai.kumbuka.worklist.domain.WorklistException;
import ai.kumbuka.worklist.domain.WorkstreamService;
import ai.kumbuka.worklist.platform.PlatformFixture;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every call is checked once, before its door opens: does it hold the
 * permission the door declares, and is the scope it addresses one it may
 * address. Probed end to end, on both surfaces, with the roles a token carries
 * and the scopes the substrate gives the subject.
 *
 * <p>The expectations are the permission catalogue's (A.3.3, A.4.2, A.4.3,
 * A.6.2) and the service contract's (C8.7), written here:
 *
 * <ul>
 *   <li>{@code worklist-reader} alone reads every view -- read, query,
 *       validate -- and is refused every write with {@code SCOPE_READ_ONLY},
 *       and nothing is written;</li>
 *   <li>{@code worklist-item-author} creates an item and changes it, and is
 *       refused the create of an iteration and a plan with
 *       {@code ROLE_INSUFFICIENT};</li>
 *   <li>{@code worklist-planner} creates an iteration, plans an item into it
 *       and closes it, and is refused the create of an item with
 *       {@code ROLE_INSUFFICIENT};</li>
 *   <li>a caller holding only roles of other services, or only {@code admin}
 *       and {@code member}, sees no scope of the worklist:
 *       {@code NOT_FOUND};</li>
 *   <li>a scope outside the set is answered byte for byte as a scope that does
 *       not exist, and its reason stands in the log;</li>
 *   <li>in a locked scope the permission is decided first: the item author is
 *       refused by the lock, the reader by its permissions;</li>
 *   <li>the calls an answer offers follow the permissions: a reader is offered
 *       reading calls alone, an owner the writing calls too;</li>
 *   <li>the roles of the agent controller read with query and read.</li>
 * </ul>
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class PermissionCheckIT {

    private static final String SCOPE = "permission-check";
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-0000-0000-0000000005c1");

    private static final String LOCKED = "permission-check-locked";
    private static final UUID LOCKED_ID = UUID.fromString("00000000-0000-0000-0000-0000000005c2");

    /** A scope of another tenant: it exists, and is in no scope set of this tenant's callers. */
    private static final String OUTSIDE = "permission-check-elsewhere";
    private static final String OTHER_TENANT = "00000000-0000-0000-0000-0000000005ee";
    private static final String OUTSIDE_ID = "00000000-0000-0000-0000-0000000005c3";

    private static final String OPEN = "pc-open";

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;
    @Inject ScopeSettingService settings;

    @BeforeEach
    void stage() {
        SurfaceFixture.stage();
        SurfaceFixture.publishScope(SCOPE, SCOPE_ID, "project", false);
        SurfaceFixture.publishScope(LOCKED, LOCKED_ID, "project", true);
        PlatformFixture.run(
            "SELECT set_config('app.tenant_id', '" + OTHER_TENANT + "', false)",
            "INSERT INTO public.scope (id, tenant_id, slug, kind, locked) SELECT '" + OUTSIDE_ID
                + "', '" + OTHER_TENANT + "', '" + OUTSIDE + "', 'project', false "
                + "WHERE NOT EXISTS (SELECT 1 FROM public.scope WHERE id = '" + OUTSIDE_ID + "')",
            "RESET app.tenant_id");
        open(SCOPE_ID);
        open(LOCKED_ID);
    }

    // ======================================================================
    // worklist-reader alone
    // ======================================================================

    @Test
    void a_reader_reads_every_view_and_is_refused_every_write() {
        SurfaceFixture.asMember(identity);
        String item = created(createOverRest(Selector.ITEM, itemFields("a readable item")));
        String iteration = created(createOverRest(Selector.ITERATION, iterationFields()));
        String itemToken = tokenOf(item);
        String iterationToken = tokenOf(iteration);
        int items = count(Selector.ITEM);

        SurfaceFixture.asReader(identity);
        assertThat(given().get(path(item)).statusCode()).as("read").isEqualTo(200);
        assertThat(given().get(collection(Selector.ITEM)).statusCode()).as("query").isEqualTo(200);
        assertThat(given().get(collection(Selector.ITERATION)).statusCode())
            .as("query of another view").isEqualTo(200);
        assertThat(given().contentType(ContentType.JSON).body("{}")
            .post(collection(Selector.ITEM) + ":validate").statusCode())
            .as("validate").isEqualTo(200);
        assertThat(answered(Mcp.call("worklist_read", Map.of("address", item))))
            .as("read over MCP").isTrue();
        assertThat(answered(Mcp.call("worklist_query", Map.of("scope", SCOPE,
            "selector", Selector.ITEM)))).as("query over MCP").isTrue();
        assertThat(answered(Mcp.call("worklist_validate", Map.of("scope", SCOPE,
            "selector", Selector.ITEM)))).as("validate over MCP").isTrue();

        List<Response> writes = List.of(
            createOverRest(Selector.ITEM, itemFields("never")),
            createOverRest(Selector.ITERATION, iterationFields()),
            json(itemToken).body(Map.of("title", "never")).patch(path(item)),
            json(null).body(Map.of("tag", "never")).post(path(item) + ":tag_attach"),
            json(iterationToken).post(path(iteration) + "/" + number(item)),
            json(iterationToken).body(Map.of("produced", "never"))
                .post(path(iteration) + ":close"));
        for (Response write : writes) {
            assertRefused(write, 403, "SCOPE_READ_ONLY");
        }
        assertThat(Mcp.reason(Mcp.call("worklist_create", Map.of("scope", SCOPE,
            "selector", Selector.ITEM, "fields", itemFields("never")))))
            .as("create over MCP").isEqualTo("SCOPE_READ_ONLY");
        assertThat(Mcp.reason(Mcp.call("worklist_update", Map.of("address", item,
            "conflict_token", itemToken, "fields", Map.of("title", "never")))))
            .as("update over MCP").isEqualTo("SCOPE_READ_ONLY");

        SurfaceFixture.asMember(identity);
        assertThat(count(Selector.ITEM)).as("no item was created").isEqualTo(items);
        assertThat(given().get(path(item)).jsonPath().getString("fields.title"))
            .as("and the item stands as it was: no door the reader was refused opened")
            .isEqualTo("a readable item");
        assertThat(tokenOf(iteration)).as("and the iteration too").isEqualTo(iterationToken);
    }

    // ======================================================================
    // worklist-item-author
    // ======================================================================

    @Test
    void an_item_author_creates_and_changes_an_item_and_plans_nothing() {
        SurfaceFixture.asMember(identity);
        String iteration = created(createOverRest(Selector.ITERATION, iterationFields()));
        String iterationToken = tokenOf(iteration);

        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, SurfaceFixture.ITEM_AUTHOR);
        Response created = createOverRest(Selector.ITEM, itemFields("an authored item"));
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        String item = created.jsonPath().getString("address");
        Response changed = json(created.jsonPath().getString("conflict_token"))
            .body(Map.of("title", "an authored item, changed")).patch(path(item));
        assertThat(changed.statusCode()).as(changed.asString()).isEqualTo(200);
        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_create", Map.of(
            "scope", SCOPE, "selector", Selector.ITEM, "fields", itemFields("over MCP"))));
        assertThat(Mcp.answer(Mcp.call("worklist_update", Map.of(
                "address", overMcp.get("address"),
                "conflict_token", overMcp.get("conflict_token"),
                "fields", Map.of("title", "over MCP, changed")))).get("address"))
            .isEqualTo(overMcp.get("address"));

        assertRefused(createOverRest(Selector.ITERATION, iterationFields()), 403,
            "ROLE_INSUFFICIENT");
        assertRefused(json(iterationToken).post(path(iteration) + "/" + number(item)), 403,
            "ROLE_INSUFFICIENT");
        assertThat(Mcp.reason(Mcp.call("worklist_create", Map.of("scope", SCOPE,
            "selector", Selector.ITERATION, "fields", iterationFields()))))
            .isEqualTo("ROLE_INSUFFICIENT");
        assertThat(Mcp.reason(Mcp.call("worklist_plan", Map.of(
            "address", iteration + "/" + number(item), "conflict_token", iterationToken))))
            .isEqualTo("ROLE_INSUFFICIENT");

        SurfaceFixture.asMember(identity);
        assertThat(given().get(path(item)).jsonPath().getString("fields.title"))
            .isEqualTo("an authored item, changed");
        assertThat(tokenOf(iteration)).as("the iteration was not planned into")
            .isEqualTo(iterationToken);
    }

    // ======================================================================
    // worklist-planner
    // ======================================================================

    @Test
    void a_planner_creates_plans_and_closes_an_iteration_and_files_no_item() {
        SurfaceFixture.asMember(identity);
        String item = created(submittedOverRest(itemFields("a planned item")));
        int items = count(Selector.ITEM);

        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, SurfaceFixture.PLANNER);
        Response iteration = createOverRest(Selector.ITERATION, iterationFields());
        assertThat(iteration.statusCode()).as(iteration.asString()).isEqualTo(201);
        String at = iteration.jsonPath().getString("address");
        Response planned = json(iteration.jsonPath().getString("conflict_token"))
            .post(path(at) + "/" + number(item));
        assertThat(planned.statusCode()).as(planned.asString()).isEqualTo(201);
        Response done = json(planned.jsonPath().getString("conflict_token"))
            .body(Map.of("membership_status", "done")).patch(path(at) + "/" + number(item));
        assertThat(done.statusCode()).as(done.asString()).isEqualTo(200);
        Response closed = json(done.jsonPath().getString("conflict_token"))
            .body(Map.of("produced", "the planned item")).post(path(at) + ":close");
        assertThat(closed.statusCode()).as(closed.asString()).isEqualTo(200);

        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_create", Map.of(
            "scope", SCOPE, "selector", Selector.ITERATION, "fields", iterationFields())));
        assertThat(String.valueOf(overMcp.get("address"))).as("an iteration over MCP")
            .contains("/" + Selector.ITERATION + "/");

        assertRefused(createOverRest(Selector.ITEM, itemFields("never")), 403,
            "ROLE_INSUFFICIENT");
        assertThat(Mcp.reason(Mcp.call("worklist_create", Map.of("scope", SCOPE,
            "selector", Selector.ITEM, "fields", itemFields("never")))))
            .isEqualTo("ROLE_INSUFFICIENT");

        SurfaceFixture.asMember(identity);
        assertThat(count(Selector.ITEM)).as("no item was filed").isEqualTo(items);
        assertThat(AnswerChecks.steps(given().get(path(at)).jsonPath().get("next")))
            .as("and the iteration is closed: even its owner is offered the read alone")
            .containsExactlyElementsOf(NextSteps.of(at, List.of("read " + at)));
    }

    // ======================================================================
    // No permission of the worklist
    // ======================================================================

    @Test
    void a_caller_without_a_role_of_the_worklist_sees_no_scope_of_it() {
        SurfaceFixture.asMember(identity);
        String item = created(createOverRest(Selector.ITEM, itemFields("hidden")));
        String nowhere = given().get("/api/permission-check-nowhere/" + Selector.ITEM + "/1")
            .asString();

        List<String[]> callers = List.of(
            new String[] {"memory-reader", "dispatch-reader"},
            new String[] {"admin", "member"},
            new String[] {"administration"});
        for (String[] roles : callers) {
            SurfaceFixture.as(identity, SurfaceFixture.MEMBER, roles);
            String who = String.join(", ", roles);
            Response read = given().get(path(item));
            assertRefused(read, 404, "NOT_FOUND");
            assertThat(read.asString()).as("%s: as a scope that does not exist", who)
                .isEqualTo(nowhere);
            assertRefused(createOverRest(Selector.ITEM, itemFields("never")), 404, "NOT_FOUND");
            assertThat(Mcp.reason(Mcp.call("worklist_read", Map.of("address", item))))
                .as("%s over MCP", who).isEqualTo("NOT_FOUND");
            assertThat(Mcp.reason(Mcp.call("worklist_query", Map.of("scope", SCOPE,
                "selector", Selector.ITEM)))).as("%s: query over MCP", who).isEqualTo("NOT_FOUND");
        }
    }

    // ======================================================================
    // The scope set
    // ======================================================================

    @Test
    void a_scope_outside_the_set_is_answered_as_a_scope_that_does_not_exist() {
        SurfaceFixture.asMember(identity);
        List<String> logged = new ArrayList<>();
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord line) {
                logged.add(line.getMessage() + " " + Arrays.toString(line.getParameters()));
            }

            @Override
            public void flush() {
                // Every line is kept as it is published; nothing is buffered.
            }

            @Override
            public void close() {
                // The handler holds no resource; it is removed below.
            }
        };
        Logger security = Logger.getLogger("ai.kumbuka.security");
        security.addHandler(capture);
        try {
            Response outside = given().get("/api/" + OUTSIDE + "/" + Selector.ITEM + "/1");
            Response unknown = given().get("/api/permission-check-nowhere/" + Selector.ITEM
                + "/1");
            Response absent = given().get("/api/" + SCOPE + "/" + Selector.ITEM + "/999999");

            for (Response answer : List.of(outside, unknown, absent)) {
                assertRefused(answer, 404, "NOT_FOUND");
            }
            assertThat(outside.asString())
                .as("the same status and the same body, byte for byte")
                .isEqualTo(unknown.asString())
                .isEqualTo(absent.asString())
                .doesNotContain(OUTSIDE);
            assertThat(given().get("/api/" + OUTSIDE + "/" + Selector.ITEM).asString())
                .as("a query on it as well").isEqualTo(absent.asString());

            Response overMcp = Mcp.call("worklist_read", Map.of("address",
                "worklist://" + OUTSIDE + "/" + Selector.ITEM + "/1"));
            Response nothing = Mcp.call("worklist_read", Map.of("address",
                "worklist://" + SCOPE + "/" + Selector.ITEM + "/999999"));
            assertThat(Mcp.refusal(overMcp)).isEqualTo(Mcp.refusal(nothing));
        } finally {
            security.removeHandler(capture);
        }
        assertThat(logged)
            .as("the reason stands in the log, with the slug that was addressed")
            .anyMatch(line -> line.contains("scope-outside-set") && line.contains(OUTSIDE));
    }

    // ======================================================================
    // The lock, after the permission
    // ======================================================================

    @Test
    void in_a_locked_scope_the_permission_is_decided_before_the_lock() {
        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, SurfaceFixture.ITEM_AUTHOR);
        assertRefused(createOverRest(LOCKED, Selector.ITEM, itemFields("never")), 409,
            "SCOPE_LOCKED");
        assertThat(Mcp.reason(Mcp.call("worklist_create", Map.of("scope", LOCKED,
            "selector", Selector.ITEM, "fields", itemFields("never")))))
            .isEqualTo("SCOPE_LOCKED");
        Response open = createOverRest(Selector.ITEM, itemFields("admitted"));
        assertThat(open.statusCode())
            .as("the same call in an open scope is admitted: the permission is held, and the "
                + "lock alone refused it: %s", open.asString())
            .isEqualTo(201);

        SurfaceFixture.asReader(identity);
        assertRefused(createOverRest(LOCKED, Selector.ITEM, itemFields("never")), 403,
            "SCOPE_READ_ONLY");
        assertThat(Mcp.reason(Mcp.call("worklist_create", Map.of("scope", LOCKED,
            "selector", Selector.ITEM, "fields", itemFields("never")))))
            .isEqualTo("SCOPE_READ_ONLY");
    }

    // ======================================================================
    // The transitions of an item
    // ======================================================================

    /**
     * Until each transition has a permission of its own, {@code submit}
     * declares {@code worklist.item.update} and {@code discard}, which deletes
     * the draft, {@code worklist.item.withdraw}: the item author submits a
     * draft and may not discard one, the planner discards it.
     */
    @Test
    void an_item_author_submits_a_draft_and_only_a_planner_discards_one() {
        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, SurfaceFixture.ITEM_AUTHOR);
        Response submittedDraft = createOverRest(Selector.ITEM, itemFields("to submit"));
        Response submitted = json(submittedDraft.jsonPath().getString("conflict_token"))
            .post(path(created(submittedDraft)) + ":submit");
        assertThat(submitted.statusCode()).as(submitted.asString()).isEqualTo(200);
        Response discardedDraft = createOverRest(Selector.ITEM, itemFields("to discard"));
        String draft = created(discardedDraft);
        String draftToken = discardedDraft.jsonPath().getString("conflict_token");

        assertRefused(json(draftToken).post(path(draft) + ":discard"), 403,
            "ROLE_INSUFFICIENT");
        assertThat(Mcp.reason(Mcp.call("worklist_discard", Map.of("address", draft,
            "conflict_token", draftToken)))).as("discard over MCP")
            .isEqualTo("ROLE_INSUFFICIENT");

        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, SurfaceFixture.PLANNER);
        Response discarded = json(draftToken).post(path(draft) + ":discard");
        assertThat(discarded.statusCode()).as(discarded.asString()).isEqualTo(200);
    }

    // ======================================================================
    // The calls an answer offers
    // ======================================================================

    @Test
    void the_calls_an_answer_offers_follow_the_permissions() {
        SurfaceFixture.asMember(identity);
        String item = created(submittedOverRest(itemFields("offered")));
        List<AnswerChecks.Step> asOwner = AnswerChecks.steps(given().get(path(item))
            .jsonPath().get("next"));

        SurfaceFixture.asReader(identity);
        List<AnswerChecks.Step> asReader = AnswerChecks.steps(given().get(path(item))
            .jsonPath().get("next"));
        List<AnswerChecks.Step> overMcp = AnswerChecks.steps(Mcp.call("worklist_read",
            Map.of("address", item)).jsonPath().get("result.structuredContent.next"));

        assertThat(asReader).as("the reader is offered reading calls alone")
            .containsExactlyElementsOf(NextSteps.of(item, List.of("read " + item)));
        assertThat(overMcp).as("over MCP too")
            .containsExactlyElementsOf(NextSteps.of(item, List.of("worklist_read " + item)));
        assertThat(asOwner).as("the owner is offered the writing calls too")
            .containsAll(NextSteps.of(item, List.of("read " + item, "update " + item,
                "tag_attach " + item, "book " + item)));
    }

    // ======================================================================
    // The agent controller
    // ======================================================================

    @Test
    void the_roles_of_the_agent_controller_read_and_query() {
        SurfaceFixture.asMember(identity);
        String item = created(createOverRest(Selector.ITEM, itemFields("read by an agent")));

        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, "dispatch-reader", "memory-reader",
            SurfaceFixture.READER);
        Response read = given().get(path(item));
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        assertThat(given().get(collection(Selector.ITEM)).statusCode()).isEqualTo(200);
        assertThat(answered(Mcp.call("worklist_read", Map.of("address", item)))).isTrue();
        assertThat(answered(Mcp.call("worklist_query", Map.of("scope", SCOPE,
            "selector", Selector.ITEM)))).isTrue();
        assertThat(AnswerChecks.steps(read.jsonPath().get("next")))
            .as("the answer offers what the agent may do, and that is reading")
            .containsExactlyElementsOf(NextSteps.of(item, List.of("read " + item)));
    }

    // ------------------------------------------------------------------

    /** The views, a status and the default workstream of a scope, and its settings. */
    private void open(UUID id) {
        for (String view : Selector.VIEWS) {
            selectors.open(id, view);
        }
        if (vocabulary.statusByName(id, OPEN).isEmpty()) {
            vocabulary.declareStatus(id, OPEN, 1, true, false, false, false);
        }
        workstreams.requireDefault(id);
        try {
            settings.create(id, Map.of());
        } catch (WorklistException alreadyThere) {
            assertThat(alreadyThere.reason()).isEqualTo(WorklistException.Reason.SETTING_PRESENT);
        }
    }

    private static Map<String, Object> itemFields(String title) {
        return Map.of("title", title, "status", OPEN);
    }

    private static Map<String, Object> iterationFields() {
        return Map.of("title", "an iteration", "motto", "plan", "description", "planned");
    }

    private static Response createOverRest(String view, Map<String, Object> fields) {
        return createOverRest(SCOPE, view, fields);
    }

    private static Response createOverRest(String scope, String view, Map<String, Object> fields) {
        return given().contentType(ContentType.JSON).body(fields)
            .post("/api/" + scope + "/" + view);
    }

    /** An item created over REST and submitted in the same act: open from the first answer. */
    private static Response submittedOverRest(Map<String, Object> fields) {
        return given().contentType(ContentType.JSON).body(fields)
            .post(Submitted.restCreate(collection(Selector.ITEM)));
    }

    /** The complete address a create answered with; the create must have been carried out. */
    private static String created(Response answer) {
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(201);
        return answer.jsonPath().getString("address");
    }

    /** A JSON request, with the conflict token as If-Match where one is given. */
    private static RequestSpecification json(String token) {
        RequestSpecification request = given().contentType(ContentType.JSON);
        return token == null ? request : request.header("If-Match", token);
    }

    private static String tokenOf(String address) {
        return given().get(path(address)).jsonPath().getString("conflict_token");
    }

    private static int count(String view) {
        return given().queryParam("page_size", 200).get(collection(view)).jsonPath()
            .getList("objects").size();
    }

    private static boolean answered(Response call) {
        return !call.jsonPath().getBoolean("result.isError");
    }

    private static String collection(String view) {
        return "/api/" + SCOPE + "/" + view;
    }

    private static String path(String address) {
        return "/api/" + address.substring("worklist://".length());
    }

    private static String number(String address) {
        return address.substring(address.lastIndexOf('/') + 1);
    }

    private static void assertRefused(Response answer, int status, String reason) {
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(status);
        assertThat(answer.jsonPath().getString("reason")).as(answer.asString())
            .isEqualTo(reason);
    }
}
