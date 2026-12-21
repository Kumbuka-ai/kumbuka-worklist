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
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The check of a write of control fields, refused: a missing required field,
 * an unknown field, a value of another type, a value outside its enumeration,
 * a single value to a list field and a list to a single-valued field, each with
 * a typed refusal of its own that names the field by {@code
 * fields.values.<field>} and the item by its address, and carries no value
 * (DEC-0060/C5, DEC-0056/C21; REA-0019 D7, D8). Each case over REST and over
 * MCP, at the submit of a draft, which writes the first act with every field of
 * its workspace.
 *
 * <p>The values sent are sentinels no other text of the service holds, so that
 * an answer or a log line that carries one is found by the sentinel alone. A
 * capture of every log line written across all the cases holds none of them.
 *
 * <h2>The red probe</h2>
 *
 * Against the service before the control fields, the setup fails: {@code
 * type_declare} is no call of the item collection, and the REST surface answers
 * it as a verb it does not carry. With the check in place, a type check that
 * admits every value turns each case red at its reason, where the submit is
 * carried out.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ControlFieldRefusalIT {

    /**
     * The category of the service's own loggers. application.properties holds
     * it at INFO, and the line of a refusal is DEBUG: the capture lowers it to
     * DEBUG for the calls it captures and restores it afterwards. The
     * categories of the persistence provider and the driver stay at INFO, as
     * application.properties holds them, because they write values at DEBUG.
     */
    private static final String SERVICE_CATEGORY = "ai.kumbuka.worklist";

    private static final String SLUG = "control-field-refusals";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf01");

    /** Every value a case sends, each one no other text of the service holds. */
    private static final List<String> SENTINELS = List.of("sentinel-alpha", "sentinel-bravo",
        "sentinel-charlie", "sentinel-delta", "sentinel-echo", "sentinel-foxtrot");

    /** Whether the type is declared and its first version in force, once for the class. */
    private static boolean inForce;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    /** A case: the values a draft carries, and the refusal its submit meets. */
    private record Case(String name, Map<String, Object> values, String reason, String field) {
    }

    @BeforeEach
    void aScopeWithTheDefectInForce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
        vocabulary.declareStatus(SCOPE, "doing", 2, true, true, false, false);
        vocabulary.declareStatus(SCOPE, "done", 3, false, false, true, true);
        workstreams.requireDefault(SCOPE);
        if (!inForce) {
            ControlFields.inForce(SLUG, ControlFields.DEFECT, ControlFields.defect());
            inForce = true;
        }
    }

    /** The six refusals of the check, each with the values that meet it. */
    private static List<Case> cases() {
        List<Case> cases = new ArrayList<>();
        cases.add(new Case("a missing required field", values("note", "sentinel-alpha"),
            "CONTRACT_FIELD_MISSING", "severity"));
        cases.add(new Case("an unknown field", values("severity", "low",
            "sentinel_field", "sentinel-bravo"), "CONTRACT_FIELD_UNDECLARED", null));
        cases.add(new Case("a value of another type", values("severity", "low",
            "due", "sentinel-charlie"), "CONTRACT_FIELD_MISTYPED", "due"));
        cases.add(new Case("a value outside its enumeration", values("severity",
            "sentinel-delta"), "CONTRACT_VALUE_UNENUMERATED", "severity"));
        cases.add(new Case("a single value to a list field", values("severity", "low",
            "labels", "sentinel-echo"), "CONTRACT_FIELD_MISTYPED", "labels"));
        cases.add(new Case("a list to a single-valued field", values("severity", "low",
            "note", List.of("sentinel-foxtrot")), "CONTRACT_FIELD_MISTYPED", "note"));
        return cases;
    }

    // ====================================================================
    // REST
    // ====================================================================

    @Test
    void each_refusal_over_rest_names_the_field_and_the_item_and_carries_no_value() {
        for (Case refused : cases()) {
            Response created = given().contentType(ContentType.JSON)
                .body(Map.of("title", "a draft meeting " + refused.name(),
                    "type", ControlFields.DEFECT, "values", refused.values()))
                .post("/api/" + SLUG + "/" + Selector.ITEM);
            assertThat(created.statusCode()).as("a draft takes its values unchecked: %s",
                created.asString()).isEqualTo(201);
            String address = created.jsonPath().getString("address");
            String path = "/api/" + SLUG + "/" + Selector.ITEM + "/" + numberOf(address);

            Response submitted = given().contentType(ContentType.JSON)
                .header("If-Match", "\"" + created.jsonPath().getString("conflict_token") + "\"")
                .post(path + ":submit");

            assertThat(submitted.statusCode()).as("%s over REST: %s", refused.name(),
                submitted.asString()).isEqualTo(400);
            assertThat(submitted.jsonPath().getString("reason")).as(refused.name())
                .isEqualTo(refused.reason());
            assertRefusal(refused, submitted.jsonPath().getMap("data"), address,
                submitted.asString());
            assertThat(given().get(path).jsonPath().getString("fields.phase"))
                .as("the refused submit wrote nothing: %s stays a draft", refused.name())
                .isEqualTo("draft");
        }
    }

    // ====================================================================
    // MCP
    // ====================================================================

    @Test
    void each_refusal_over_mcp_names_the_field_and_the_item_and_carries_no_value() {
        for (Case refused : cases()) {
            Map<String, Object> created = Mcp.answer(Mcp.call("worklist_create", Map.of(
                "scope", SLUG, "selector", Selector.ITEM,
                "fields", Map.of("title", "a draft meeting " + refused.name(),
                    "type", ControlFields.DEFECT, "values", refused.values()))));
            String address = String.valueOf(created.get("address"));

            Response submitted = Mcp.call("worklist_submit", Map.of("address", address,
                "conflict_token", created.get("conflict_token")));

            assertThat(Mcp.reason(submitted)).as("%s over MCP: %s", refused.name(),
                submitted.asString()).isEqualTo(refused.reason());
            @SuppressWarnings("unchecked")
            Map<String, Object> data = (Map<String, Object>) Mcp.refusal(submitted).get("data");
            assertRefusal(refused, data, address, submitted.asString());
        }
    }

    // ====================================================================
    // The log
    // ====================================================================

    @Test
    void a_log_capture_across_every_refusal_holds_no_line_carrying_a_value() {
        List<String> lines = captured(() -> {
            each_refusal_over_rest_names_the_field_and_the_item_and_carries_no_value();
            each_refusal_over_mcp_names_the_field_and_the_item_and_carries_no_value();
        });
        assertThat(lines).as("lines were written while the cases ran").isNotEmpty();
        for (Case refused : cases()) {
            assertThat(lines).as("the capture saw the service's line of the refusal of %s, "
                    + "\"refusal: %s\"", refused.name(), refused.reason())
                .anyMatch(line -> line.contains("refusal: " + refused.reason()));
        }
        for (String sentinel : SENTINELS) {
            assertThat(lines).as("no log line carries the value %s", sentinel)
                .noneMatch(line -> line.contains(sentinel));
        }
    }

    // ====================================================================
    // Mechanics
    // ====================================================================

    /**
     * What every refusal of the check holds: the item by its address, the
     * field by its path -- for an unknown field the fields the version
     * declares instead, since the unknown name is the caller's -- and no value
     * and no name the caller sent, anywhere in the answer.
     */
    private static void assertRefusal(Case refused, Map<String, Object> data, String address,
                                      String answer) {
        assertThat(data).as("%s carries its data: %s", refused.name(), answer).isNotNull();
        assertThat(data.get("address")).as("%s names the item", refused.name())
            .isEqualTo(address);
        @SuppressWarnings("unchecked")
        List<String> offenders = (List<String>) data.get("offenders");
        if (refused.field() != null) {
            assertThat(offenders).as("%s names the field by its path", refused.name())
                .containsExactly("fields.values." + refused.field());
        } else {
            assertThat(offenders).as("%s names the fields the version declares", refused.name())
                .containsExactlyInAnyOrder("fields.values.severity", "fields.values.note",
                    "fields.values.labels", "fields.values.due");
        }
        for (String sentinel : SENTINELS) {
            assertThat(answer).as("%s carries no value", refused.name()).doesNotContain(sentinel);
        }
        assertThat(answer).as("%s carries no name the caller sent", refused.name())
            .doesNotContain("sentinel_field");
    }

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return values;
    }

    private static String numberOf(String address) {
        return address.substring(address.lastIndexOf('/') + 1);
    }

    /**
     * Every line any logger writes while the action runs, as the line prints
     * it: the service's own at DEBUG and above, where the line of a refusal
     * stands, and every other at the level its category is configured at.
     */
    private static List<String> captured(Runnable action) {
        List<String> lines = new CopyOnWriteArrayList<>();
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord logged) {
                lines.add(logged instanceof ExtLogRecord ext ? ext.getFormattedMessage()
                    : String.valueOf(logged.getMessage()));
                if (logged.getThrown() != null) {
                    lines.add(String.valueOf(logged.getThrown()));
                }
            }

            @Override
            public void flush() {
                // nothing buffered
            }

            @Override
            public void close() {
                // nothing held
            }
        };
        Logger root = Logger.getLogger("");
        Logger service = Logger.getLogger(SERVICE_CATEGORY);
        Level rootBefore = root.getLevel();
        Level serviceBefore = service.getLevel();
        capture.setLevel(Level.ALL);
        root.addHandler(capture);
        root.setLevel(Level.ALL);
        service.setLevel(Level.FINE);
        try {
            action.run();
        } finally {
            service.setLevel(serviceBefore);
            root.setLevel(rootBefore);
            root.removeHandler(capture);
        }
        return List.copyOf(lines);
    }
}
