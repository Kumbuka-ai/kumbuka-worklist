/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.contract;

import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.SelectorRegistry;
import ai.kumbuka.worklist.domain.VocabularyRegistry;
import ai.kumbuka.worklist.domain.WorkstreamService;
import ai.kumbuka.worklist.fixture.LogLines;
import ai.kumbuka.worklist.surface.Mcp;
import ai.kumbuka.worklist.surface.PlatformLog;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.LogRecord;
import java.util.regex.Pattern;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code UNEXPECTED_FAILURE} raised on the wire by a create (C8.3, DEC-0043
 * R13): a part of the service fails where nobody foresaw it, and each surface
 * answers the code with a fresh reference under {@code data.reference} that
 * stands in the ERROR line, and nothing of what failed.
 *
 * <p>The failing part is the service's clock, the test's {@link FailingClock}:
 * a create under an idempotency key reads it to decide whether the key still
 * speaks for an earlier call, so the failure lands inside a verb, behind the
 * scope and the permission check. The conformance kit raises the code on a
 * read with the database stopped (wire.UnexpectedFailureProbe); this class
 * holds the write path and is the test the profile registers for the code
 * with {@code RefusalCoverageProbe}.
 *
 * <p>Disarmed, the same create is carried out and answers its object, so
 * neither case can pass on a service whose clock does not fail.
 */
@QuarkusTest
@TestProfile(FailingClock.Profile.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class FailingClockCreateIT {

    private static final String SCOPE = "unexpected-failure-probe";
    private static final UUID SCOPE_ID = UUID.fromString("4f2a6c8e-1b3d-4e5f-9a7b-0c2d4e6f8a1b");
    private static final Pattern UUID_FORM =
        Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private static boolean staged;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;
    @Inject FailingClock clock;

    @BeforeEach
    void stageOnce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        if (!staged) {
            SurfaceFixture.publishScope(SCOPE, SCOPE_ID, "project", false);
            selectors.open(SCOPE_ID, Selector.ITEM);
            vocabulary.declareStatus(SCOPE_ID, "open", 1, true, false, false, false);
            workstreams.requireDefault(SCOPE_ID);
            staged = true;
        }
    }

    @AfterEach
    void disarm() {
        clock.disarm();
    }

    @Test
    void a_rest_create_whose_clock_fails_answers_unexpected_failure_500_with_a_logged_reference() {
        List<Response> answers = new ArrayList<>();
        List<LogRecord> lines = LogLines.of(PlatformLog.class, () -> {
            clock.arm();
            answers.add(given().contentType(ContentType.JSON)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of("title", "a create whose clock fails", "status", "open"))
                .post("/api/" + SCOPE + "/" + Selector.ITEM));
            clock.disarm();
        });

        Response answer = answers.get(0);
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(500);
        assertThat(answer.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
        assertThat(answer.jsonPath().getString("message")).isNotBlank();
        String reference = answer.jsonPath().getString("data.reference");
        assertThat(reference).as("a fresh UUID under data.reference").matches(UUID_FORM);
        assertThat(answer.jsonPath().getMap("data")).as("data carries no offenders")
            .doesNotContainKeys("offenders", "accepts");
        assertThat(answer.asString()).as("nothing of what failed")
            .doesNotContain("armed to fail").doesNotContain("Exception");
        assertLoggedOnce(lines, reference);
    }

    @Test
    void an_mcp_create_whose_clock_fails_answers_a_tool_error_unexpected_failure_with_a_logged_reference() {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("scope", SCOPE);
        arguments.put("selector", Selector.ITEM);
        arguments.put("fields", Map.of("title", "a create whose clock fails", "status", "open"));
        arguments.put("idempotency_key", UUID.randomUUID().toString());
        List<Response> answers = new ArrayList<>();
        List<LogRecord> lines = LogLines.of(PlatformLog.class, () -> {
            clock.arm();
            answers.add(Mcp.call("worklist_create", arguments));
            clock.disarm();
        });

        Response answer = answers.get(0);
        Map<String, Object> refusal = Mcp.refusal(answer);
        assertThat(refusal.get("reason")).as(answer.asString()).isEqualTo("UNEXPECTED_FAILURE");
        assertThat(String.valueOf(refusal.get("message"))).isNotBlank();
        String reference = answer.jsonPath().getString("result.structuredContent.data.reference");
        assertThat(reference).as("a fresh UUID under data.reference").matches(UUID_FORM);
        assertThat(answer.jsonPath().getString("result.structuredContent.data.attempted"))
            .as("the call it was").isEqualTo("worklist_create");
        assertThat(answer.asString()).as("nothing of what failed")
            .doesNotContain("armed to fail").doesNotContain("Exception");
        assertLoggedOnce(lines, reference);
    }

    /** The reference stands in exactly one line the service wrote, at ERROR. */
    private static void assertLoggedOnce(List<LogRecord> lines, String reference) {
        List<LogRecord> naming = lines.stream()
            .filter(line -> LogLines.text(line).contains(reference))
            .toList();
        assertThat(naming).as("one log line names the reference").hasSize(1);
        assertThat(naming.get(0).getLevel().getName()).isIn("SEVERE", "ERROR");
    }
}
