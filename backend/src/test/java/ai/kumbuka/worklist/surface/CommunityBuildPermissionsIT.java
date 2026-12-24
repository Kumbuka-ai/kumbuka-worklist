/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The community side of the permissions and forms of a build (REA-0019 D19):
 * the community build names none, so the document {@code GET
 * /api/declaration} serves carries neither member and keeps the version of
 * the base, and the answer to {@code tools/list} carries the tools alone.
 *
 * <p>Runs the service as built, without a profile, against a real
 * PostgreSQL under the runtime role. The version is the literal of the
 * document published for 0.20.0, which the community build serves unchanged.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class CommunityBuildPermissionsIT {

    /** The version of the document published for 0.20.0. */
    private static final String BASE_VERSION =
        "sha256:e1b365891a12fe508d48ef423fdc30c5a719cabc6dcab38922a2f3015c424ce2";

    @Inject TestIdentityAssociation identity;

    @BeforeEach
    void aMember() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
    }

    @Test
    void the_community_document_carries_neither_member_and_keeps_its_version() {
        Response document = given().get("/api/declaration");
        assertThat(document.statusCode()).as(document.asString()).isEqualTo(200);

        Map<String, Object> served = document.jsonPath().getMap("");
        assertThat(served).doesNotContainKeys("permissions", "value_forms");
        assertThat(document.jsonPath().getString("version")).isEqualTo(BASE_VERSION);
    }

    @Test
    void the_community_tool_list_carries_the_tools_alone() {
        Response tools = Mcp.rpc("tools/list", Map.of());
        assertThat(tools.statusCode()).as(tools.asString()).isEqualTo(200);

        assertThat(tools.jsonPath().getMap("result").keySet()).containsExactly("tools");
    }
}
