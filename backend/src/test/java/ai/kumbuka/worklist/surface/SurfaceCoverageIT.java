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
import ai.kumbuka.worklist.domain.WorklistException;
import ai.kumbuka.worklist.platform.PlatformFixture;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The conformance probe, dynamic half: is every specified outward form
 * reachable, end to end, against a running service and a running database.
 *
 * <p>The static half checks closure — that no route exists which the
 * specification does not declare — by reading the annotations. It cannot check
 * the other direction, because a form is reachable or it is not and only a call
 * can say. So this class calls every one of them.
 *
 * <h2>What counts as reached</h2>
 *
 * <strong>Answered by the surface</strong>, not by the framework. A route the
 * framework never registered answers 404 with no body of ours; a verb whose arm
 * was never written answers 500. So every assertion below is on a status the
 * surface chose AND on the {@code reason} it carries — the second half is what
 * tells a framework 404 apart from a surface one.
 *
 * <p>The carried verbs are <strong>executed</strong> rather than probed for a
 * refusal. A verb that answered a typed refusal for every input would satisfy
 * a probe that only looked at the shape of the answer, and it would be a surface
 * that does nothing.
 *
 * <h2>Why the chain runs in one method</h2>
 *
 * The acts form one: an item is created as a draft, submitted, planned into an
 * iteration, its membership is read and changed, unplanned, the iteration is
 * closed, and the item is closed last. Split
 * across methods, each would have to stage the middle of the chain behind the
 * surface being probed — writing the rows directly, which is exactly the thing
 * the probe exists to avoid doing.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class SurfaceCoverageIT {

    private static final UUID SCOPE_ID = UUID.fromString(SubstrateDatabaseResource.SCOPE_ID);

    /** The forms this run reached, as {@code METHOD path}. */
    private final Set<String> reached = new LinkedHashSet<>();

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
        openTheScope();
    }

    // =======================================================================
    // The chain
    // =======================================================================

    @Test
    void every_specified_outward_form_is_reachable_and_answered_by_the_surface() {
        String status = actionableStatus();
        String closed = closedStatus();

        // ---- create, at collection depth -------------------------------
        ValidatableResponse created = call("POST", collection(Selector.ITEM), null,
            Map.of("title", "a coverage probe", "status", status))
            .statusCode(201);
        String itemAddress = created.extract().path("address");
        long itemNumber = numberOf(created);
        assertThat(created.extract().header("Location"))
            .as("create answers 201 with Location, built from the address the allocator "
                + "handed out and never echoed from the request")
            .endsWith("/" + Selector.ITEM + "/" + itemNumber);
        assertThat(itemAddress)
            .as("and the answer names the complete address, which is the one thing a "
                + "caller could not have predicted")
            .isEqualTo(SurfaceFixture.address(Selector.ITEM, itemNumber));

        // ---- query ------------------------------------------------------
        call("GET", collection(Selector.ITEM), null, null)
            .statusCode(200)
            .body("objects.size()", org.hamcrest.Matchers.greaterThan(0));

        // ---- read -------------------------------------------------------
        String itemToken = call("GET", item(Selector.ITEM, itemNumber), null, null)
            .statusCode(200)
            .extract().path("fields.conflict_token");

        // ---- update, with the token in the request line -----------------
        itemToken = call("PATCH", item(Selector.ITEM, itemNumber), itemToken,
            Map.of("title", "a coverage probe, renamed"))
            .statusCode(200)
            .body("fields.title", org.hamcrest.Matchers.is("a coverage probe, renamed"))
            .extract().path("fields.conflict_token");

        // ---- the transitions of an item: the draft is submitted -----------
        //
        // create made a draft (REA-0011 D12); submit makes it open, which is
        // what it has to be to be planned below.
        itemToken = call("POST", item(Selector.ITEM, itemNumber) + ":submit", itemToken, null)
            .statusCode(200)
            .body("fields.phase", org.hamcrest.Matchers.is("open"))
            .extract().path("fields.conflict_token");

        // A second draft, discarded: deleted, and its address names nothing.
        ValidatableResponse discardable = call("POST", collection(Selector.ITEM), null,
            Map.of("title", "a draft to discard", "status", status))
            .statusCode(201);
        long discardedNumber = numberOf(discardable);
        call("POST", item(Selector.ITEM, discardedNumber) + ":discard",
            discardable.extract().path("fields.conflict_token"), null)
            .statusCode(200);
        call("GET", item(Selector.ITEM, discardedNumber), null, null)
            .statusCode(404)
            .body("reason", org.hamcrest.Matchers.is("NOT_FOUND"));

        // ---- the goal axis: create and close ----------------------------
        ValidatableResponse milestone = call("POST", collection(Selector.MILESTONE), null,
            Map.of("title", "a coverage goal", "vision", "the north star"))
            .statusCode(201);
        long milestoneNumber = numberOf(milestone);
        String milestoneToken = milestone.extract().path("fields.conflict_token");

        // ---- the time axis: create --------------------------------------
        ValidatableResponse iteration = call("POST", collection(Selector.ITERATION), null,
            Map.of("title", "coverage", "motto", "coverage",
                "description", "what this iteration contains"))
            .statusCode(201);
        long iterationNumber = numberOf(iteration);
        String iterationToken = iteration.extract().path("fields.conflict_token");

        // ---- plan, which is the membership coming into being -------------
        //
        // The item is pointed at the milestone before it is planned; planning
        // itself sets no condition on the milestone. Assignment is `item.update`
        // against `milestone` — the item verb runs the existence check — and
        // the fixture below writes it over JDBC so the planning coverage does
        // not run the same check that the item probes cover.
        pointAtMilestone(itemAddress, milestoneNumber);

        iterationToken = call("POST", membership(iterationNumber, itemNumber), iterationToken,
            null)
            .statusCode(201)
            .extract().path("fields.conflict_token");

        // ---- read and update the membership -----------------------------
        call("GET", membership(iterationNumber, itemNumber), null, null)
            .statusCode(200)
            .body("fields.membership_status", org.hamcrest.Matchers.notNullValue());

        iterationToken = call("PATCH", membership(iterationNumber, itemNumber), iterationToken,
            Map.of("membership_status", "active"))
            .statusCode(200)
            .extract().path("fields.conflict_token");

        // ---- advance, the one carried transition on a truncated address --
        call("POST", collection(Selector.ITERATION) + ":advance", settingToken(), null)
            .statusCode(200)
            .body("fields.current_iteration", org.hamcrest.Matchers.notNullValue());

        // ---- the moving pointer: readable, and not writable ---------------
        call("GET", item(Selector.ITERATION, AddressParser.CURRENT), null, null)
            .statusCode(200)
            .body("address", org.hamcrest.Matchers.endsWith("/" + AddressParser.CURRENT));

        call("PATCH", item(Selector.ITERATION, AddressParser.CURRENT), iterationToken,
            Map.of("motto", "written through the pointer"))
            .statusCode(405)
            .header("Allow", org.hamcrest.Matchers.is("GET"))
            .body("reason", org.hamcrest.Matchers.is("ADDRESS_READ_ONLY"));

        // ---- unplan ------------------------------------------------------
        iterationToken = call("DELETE", membership(iterationNumber, itemNumber), iterationToken,
            null)
            .statusCode(200)
            .extract().path("fields.conflict_token");

        // ---- close, on both axes -----------------------------------------
        call("POST", item(Selector.ITERATION, iterationNumber) + ":close", iterationToken,
                Map.of("produced", "a test iteration outcome"))
            .statusCode(200)
            .body("fields.closed_at", org.hamcrest.Matchers.notNullValue());

        call("POST", item(Selector.MILESTONE, milestoneNumber) + ":close", milestoneToken, null)
            .statusCode(200)
            .body("fields.status", org.hamcrest.Matchers.is("closed"));

        // ---- validate, the scope walk at collection depth ----------------
        //
        // Reads the store and reports; mutates nothing. An empty findings
        // list is the shape a caller sees when the scope's checks accept —
        // the point here is that the collection form reaches the domain.
        call("POST", collection(Selector.ITEM) + ":validate", null, null)
            .statusCode(200)
            .body("fields.findings", org.hamcrest.Matchers.notNullValue())
            .body("fields.consistent", org.hamcrest.Matchers.notNullValue());

        // ---- relate and unrelate, at item depth --------------------------
        //
        // Reached, refused by the domain: the target is not a known item,
        // and the edge named is not one this scope carries. Both refusals
        // travel through the surface with the reason on the answer, which
        // is what the probe measures. The graph verbs' own semantics sit
        // in their own probe. The item token is unchanged by these calls:
        // the domain refuses before stamping.
        String missingAddress = "worklist://" + SurfaceFixture.SCOPE + "/item/9999999";
        String missingTypeName = "no-such-relation-type";
        call("POST", item(Selector.ITEM, itemNumber) + ":relate", itemToken,
            Map.of("to_item", missingAddress, "type", missingTypeName))
            .statusCode(404)
            .body("reason", org.hamcrest.Matchers.is("NOT_FOUND"));
        // For unrelate to reach the RELATION_UNKNOWN answer we need a
        // resolvable target — an item that exists — so that the not-found
        // is on the edge and not on the target. The declared type is
        // absent in the scope, so this is refused as VALUE_UNDECLARED at
        // the vocabulary check. Answered by the same domain refusal path.
        call("POST", item(Selector.ITEM, itemNumber) + ":unrelate", itemToken,
            Map.of("to_item", itemAddress, "type", missingTypeName, "reason", "a mistake"))
            .statusCode(422)
            .body("reason", org.hamcrest.Matchers.is("VALUE_UNDECLARED"));

        // ---- tag_attach and tag_detach, at item depth -----------------------
        //
        // Reached, refused by the domain: the token is one the scope's
        // vocabulary lacks. The semantics of the two sit in TaggingIT. Neither
        // presents a token, and neither moves the item's.
        call("POST", item(Selector.ITEM, itemNumber) + ":tag_attach", null,
            Map.of("tag", "no-such-tag"))
            .statusCode(422)
            .body("reason", org.hamcrest.Matchers.is("VALUE_UNDECLARED"));
        call("POST", item(Selector.ITEM, itemNumber) + ":tag_detach", null,
            Map.of("tag", "no-such-tag"))
            .statusCode(422)
            .body("reason", org.hamcrest.Matchers.is("VALUE_UNDECLARED"));

        // ---- book, at item depth -------------------------------------------
        //
        // Reached, refused by the domain: the identifier names no criterion
        // the item ever issued. The semantics sit in FulfilmentLedgerIT. It
        // presents no token, and refused it writes nothing.
        call("POST", item(Selector.ITEM, itemNumber) + ":book", null,
            Map.of("instance", "https://instances.example/run/1", "entries", List.of(
                Map.of("criterion", 9999, "status", "met", "evidence", "a report"))))
            .statusCode(422)
            .body("reason", org.hamcrest.Matchers.is("INVALID_VALUE"));

        // ---- addendum, at item depth ---------------------------------------
        //
        // Reached and carried out: the item is open, and an addendum stands
        // beside it. It presents no token, and the item's token stays, so the
        // calls below still present the one read before. The semantics sit in
        // ItemFieldClassIT.
        call("POST", item(Selector.ITEM, itemNumber) + ":addendum", null,
            Map.of("text", "a correction to the open item"))
            .statusCode(200)
            .body("fields.addenda[0].text",
                org.hamcrest.Matchers.is("a correction to the open item"));

        // ---- start and return, at item depth --------------------------------
        //
        // Reached, refused by the item's state: it carries no type, so it is
        // not started (TAR-0002 B18), and it is open, so it is not returned.
        // The semantics sit in the lifecycle probes. Refused, they write
        // nothing, and the item's token stays.
        call("POST", item(Selector.ITEM, itemNumber) + ":start", itemToken, null)
            .statusCode(409)
            .body("reason", org.hamcrest.Matchers.is("TRANSITION_REFUSED"));
        call("POST", item(Selector.ITEM, itemNumber) + ":return", itemToken,
            Map.of("reason", "it was never started"))
            .statusCode(409)
            .body("reason", org.hamcrest.Matchers.is("TRANSITION_REFUSED"));

        // ---- the seven the scheme does not carry --------------------------
        for (String verb : List.of("send", "append", "abandon", "block", "resume", "consume")) {
            call("POST", item(Selector.ITEM, itemNumber) + ":" + verb, null, null)
                .statusCode(422)
                .body("reason", org.hamcrest.Matchers.is("VERB_UNCARRIED"));
        }
        call("POST", collection(Selector.ITEM) + ":digest", null, null)
            .statusCode(422)
            .body("reason", org.hamcrest.Matchers.is("VERB_UNCARRIED"));

        // ---- and the refusal of a writing verb on a truncated address -----
        call("POST", collection(Selector.ITEM) + ":close", null, null)
            .statusCode(405)
            .header("Allow", org.hamcrest.Matchers.is("GET, POST"))
            .body("reason", org.hamcrest.Matchers.is("ADDRESS_TRUNCATED"));

        // ---- the verbs that left the surface are no verbs here --------------
        //
        // accept, withdraw, claim, release and claim_next: a colon naming no
        // verb of its depth, answered as any other spelling nothing carries.
        for (String retired : List.of("accept", "withdraw", "claim", "release")) {
            call("POST", item(Selector.ITEM, itemNumber) + ":" + retired, itemToken,
                    Map.of())
                .statusCode(405)
                .header("Allow", org.hamcrest.Matchers.is("GET, PATCH, POST"))
                .body("reason", org.hamcrest.Matchers.is("VERB_NOT_CARRIED"))
                .body("data.accepts", org.hamcrest.Matchers.not(
                    org.hamcrest.Matchers.hasItem(retired)));
        }
        call("POST", collection(Selector.ITEM) + ":claim_next", null, Map.of())
            .statusCode(405)
            .body("reason", org.hamcrest.Matchers.is("ADDRESS_TRUNCATED"));

        // ---- a verb aimed at the wrong kind of thing ----------------------
        call("POST", item(Selector.MILESTONE, milestoneNumber) + ":relate", milestoneToken,
            Map.of("to_item", itemAddress, "type", "carries"))
            .statusCode(422)
            .body("reason", org.hamcrest.Matchers.is("VERB_UNCARRIED"));

        // A transition of an item, aimed at a milestone: only items carry it.
        call("POST", item(Selector.MILESTONE, milestoneNumber) + ":submit", milestoneToken,
                null)
            .statusCode(422)
            .body("reason", org.hamcrest.Matchers.is("VERB_UNCARRIED"));

        call("POST", collection(Selector.ITEM) + ":advance", settingToken(), null)
            .statusCode(422)
            .body("reason", org.hamcrest.Matchers.is("VERB_UNCARRIED"));

        // ---- what the transport has to carry, and what the body has to say -
        call("PATCH", item(Selector.ITEM, itemNumber), null, Map.of("title", "no token"))
            .statusCode(428)
            .body("reason", org.hamcrest.Matchers.is("CONFLICT_TOKEN_MISSING"));

        call("PATCH", item(Selector.ITEM, itemNumber), "a token from nowhere",
            Map.of("title", "a stale write"))
            .statusCode(412)
            .body("reason", org.hamcrest.Matchers.is("CONFLICT_TOKEN_STALE"));

        call("POST", collection(Selector.ITEM), null, null)
            .statusCode(400)
            .body("reason", org.hamcrest.Matchers.is("ARGUMENT_MISSING"));

        // A well-formed but undeclared status name reaches the domain as a
        // VALUE_UNDECLARED refusal — Sprint 180.4 fixes the wire form as the
        // declared display name, so a name nobody declared is a rejection
        // of a scope's vocabulary rather than a surface-level payload fault.
        call("PATCH", item(Selector.ITEM, itemNumber), itemToken,
            Map.of("status", "not a status name here"))
            .statusCode(422)
            .body("reason", org.hamcrest.Matchers.is("VALUE_UNDECLARED"));

        // ---- the item closes through close, the last thing done to it ------
        //
        // A closed status is of another phase than the open item's, so update
        // refuses it by state (REA-0011 D11); the transition close takes it.
        call("PATCH", item(Selector.ITEM, itemNumber), itemToken, Map.of("status", closed))
            .statusCode(409)
            .body("reason", org.hamcrest.Matchers.is("TRANSITION_REFUSED"));
        call("POST", item(Selector.ITEM, itemNumber) + ":close", itemToken,
                Map.of("status", closed))
            .statusCode(200)
            .body("fields.status", org.hamcrest.Matchers.is("coverage-done"))
            .body("fields.phase", org.hamcrest.Matchers.is("closed"));

        // ---- the schema of an item type: declared, defined, put in force ---
        call("POST", collection(Selector.ITEM) + ":type_declare", null,
                Map.of("name", "coverage"))
            .statusCode(200)
            .body("fields.type", org.hamcrest.Matchers.is("coverage"));
        call("POST", collection(Selector.ITEM) + ":define", null,
                Map.of("type", "coverage", "fields", Map.of(
                    "schema", List.of(Map.of("name", "size", "type", "text", "many", false,
                        "required", false)),
                    "enumerations", List.of())))
            .statusCode(200)
            .body("fields.version", org.hamcrest.Matchers.is(1));
        call("POST", collection(Selector.ITEM) + ":activate", null,
                Map.of("type", "coverage", "version", 1))
            .statusCode(200)
            .body("fields.state", org.hamcrest.Matchers.is("active"));

        // ---- the history of a control field, a read at the item ------------
        //
        // Without its field the call is refused by the surface for the
        // argument it lacks, which is what reaching the form takes.
        call("GET", item(Selector.ITEM, itemNumber) + ":history", null, null)
            .statusCode(400)
            .body("reason", org.hamcrest.Matchers.is("ARGUMENT_MISSING"));

        // With its field, on an item of the type in force whose intake wrote
        // it, the call is carried out: one entry, the intake.
        long typed = numberOf(given().contentType(ContentType.JSON)
            .body(Map.of("title", "a typed coverage probe", "status", status,
                "type", "coverage", "values", Map.of("size", "large")))
            .when().post(collection(Selector.ITEM) + "?submit=true").then()
            .statusCode(201));
        given().queryParam("field", "size")
            .when().get(item(Selector.ITEM, typed) + ":history").then()
            .statusCode(200)
            .body("objects.size()", org.hamcrest.Matchers.is(1))
            .body("objects[0].act", org.hamcrest.Matchers.is(1))
            .body("objects[0].kind", org.hamcrest.Matchers.is("intake"))
            .body("objects[0].actor", org.hamcrest.Matchers.is(SurfaceFixture.MEMBER))
            .body("objects[0].at", org.hamcrest.Matchers.notNullValue())
            .body("objects[0].value", org.hamcrest.Matchers.is("large"));

        // ---- POST on an item address with no verb in it --------------------
        call("POST", item(Selector.ITEM, itemNumber), null, null)
            .statusCode(405)
            .header("Allow", org.hamcrest.Matchers.is("GET, PATCH, POST"))
            .body("reason", org.hamcrest.Matchers.is("VERB_NOT_CARRIED"))
            .body("data.accepts", org.hamcrest.Matchers.hasItems("read", "update", "close"));

        // ===================================================================
        // The coverage assertion itself
        // ===================================================================
        assertThat(reached)
            .as("every outward form the specification declares must have been called and "
                + "answered by the surface. A form nothing reaches is a verb no caller "
                + "can use, however carefully it was written")
            .containsAll(specifiedForms());
    }

    /**
     * The forms the specification declares, in the shape this probe records
     * them.
     *
     * <p>Template parameters are what is compared, not the values this run
     * happened to use: {@code /api/{scope}/{selector}/{id}} is the form, and the
     * probe called it with a scope, a view and a number. Comparing the
     * substituted strings would compare this run with itself.
     */
    private static Set<String> specifiedForms() {
        return VerbSurfaceSpecification.outwardForms().stream()
            .map(VerbSurfaceSpecification.Row::route)
            .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
    }

    // =======================================================================
    // Calling, and recording which form was called
    // =======================================================================

    /**
     * One call, recorded against the form it exercises.
     *
     * <p>The form is derived from the URI by putting the templates back — which
     * is the only way a probe can say "this call reached that specified row"
     * without the specification and the call sharing a variable.
     */
    private ValidatableResponse call(String method, String path, String token,
                                     Map<String, ?> body) {
        reached.add(method + " " + formOf(path));

        var request = given();
        if (token != null) {
            request = request.header("If-Match", token);
        }
        if (body != null) {
            request = request.contentType(ContentType.JSON).body(body);
        }

        return switch (method) {
            case "GET" -> request.when().get(path).then();
            case "POST" -> request.when().post(path).then();
            case "PATCH" -> request.when().patch(path).then();
            case "DELETE" -> request.when().delete(path).then();
            default -> throw new IllegalArgumentException(method);
        };
    }

    /**
     * The specified form a concrete URI exercises.
     *
     * <p>The scope and the view are put back as templates by position; the id
     * parts are recognised as numbers, and a colon verb is kept because it is
     * part of the form rather than a value in it. The one exception is the
     * refusal row, whose verb is itself a template: a colon verb at collection
     * depth that names no verb of that depth is {@code {verb}}, which is what
     * makes one row cover every such call.
     */
    private static String formOf(String path) {
        String[] parts = path.substring("/api/".length()).split("/");
        StringBuilder form = new StringBuilder("/api/{scope}");

        for (int i = 1; i < parts.length; i++) {
            String part = parts[i];
            if (i == 1) {
                form.append("/{selector}").append(colonOf(part, true));
            } else if (i == 2) {
                form.append("/{id}").append(colonOf(part, false));
            } else {
                form.append("/{member}");
            }
        }
        return form.toString();
    }

    /** The colon verb of a segment, as the form spells it. */
    private static String colonOf(String segment, boolean atCollection) {
        int at = segment.lastIndexOf(':');
        if (at < 0) {
            return "";
        }
        String verb = segment.substring(at + 1);
        boolean declared = ai.kumbuka.worklist.adapter.rest.CustomMethod
            .at(atCollection
                ? ai.kumbuka.worklist.adapter.rest.CustomMethod.Depth.COLLECTION
                : ai.kumbuka.worklist.adapter.rest.CustomMethod.Depth.ITEM)
            .stream().anyMatch(m -> m.verb().equals(verb));
        return ":" + (declared ? verb : "{verb}");
    }

    private static String collection(String view) {
        return SurfaceFixture.collection(view);
    }

    private static String item(String view, Object number) {
        return SurfaceFixture.item(view, number);
    }

    private static String membership(Object iteration, Object item) {
        return SurfaceFixture.membership(iteration, item);
    }

    private static long numberOf(ValidatableResponse response) {
        return ((Number) response.extract().path("fields.number")).longValue();
    }

    // =======================================================================
    // The vocabulary and the settings this scope needs before it holds anything
    // =======================================================================

    /**
     * The scope's settings row, written by the act that opens the scope.
     *
     * <p>Written through the service rather than the surface, because the
     * surface does not carry it: {@code scope_setting} has no view and is not
     * addressed. That is the ratified design and not a gap in this probe — but
     * it does mean a scope cannot be opened over the machine surface at all,
     * which is reported. The opening names no number, so a scope a probe
     * before this one opened has nothing to change.
     */
    private void openTheScope() {
        try {
            settings.create(SCOPE_ID, Map.of());
        } catch (WorklistException alreadyOpen) {
            if (alreadyOpen.reason() != WorklistException.Reason.SETTING_PRESENT) {
                throw alreadyOpen;
            }
        }
    }

    private String settingToken() {
        return (String) settings.read(SCOPE_ID).get("conflict_token");
    }

    private String actionableStatus() {
        return vocabulary.declareStatus(SCOPE_ID, "coverage-open", 1,
            true, false, false, false).name;
    }

    private String closedStatus() {
        return vocabulary.declareStatus(SCOPE_ID, "coverage-done", 2,
            false, false, true, true).name;
    }

    /**
     * Points an item at a milestone, over JDBC and under the runtime role.
     *
     * <p>The item verb {@code update} assigns {@code item.milestone_number} and
     * runs the existence check; this fixture writes it directly so the
     * planning-coverage case does not re-run the same guard the item probes
     * cover.
     */
    private void pointAtMilestone(String itemAddress, long milestoneNumber) {
        String number = itemAddress.substring(itemAddress.lastIndexOf('/') + 1);
        PlatformFixture.run(
            "SELECT set_config('app.tenant_id', '"
                + SubstrateDatabaseResource.TENANT_ID + "', false)",
            "UPDATE worklist.item SET milestone_number = " + milestoneNumber
                + " WHERE scope_id = '" + SCOPE_ID + "' AND number = " + number);
    }
}
