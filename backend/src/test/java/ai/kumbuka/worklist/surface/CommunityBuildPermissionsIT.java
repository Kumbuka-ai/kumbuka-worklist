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
 * document published for 0.20.0, moved by the message of a refused write of a
 * control field whose value the read filter withholds, listed under {@code
 * ROLE_INSUFFICIENT} (REA-0019 D21), and by the passages of the descriptions
 * of {@code fields} and {@code filter} that name the due date of an item and
 * its filters: the document the community build serves unchanged by any
 * build. That moved literal was taken from the version the community build of
 * the change that added the due date served in its pull request check, so it
 * only reports a later change of the declaration; the check that nothing but
 * that message and those passages moved since 0.20.0 is
 * {@code CommunitySchemaAdditionsIT}.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class CommunityBuildPermissionsIT {

    /**
     * The version of the document of 0.20.0, moved by the message of a refused
     * write and by the description of the due date and its filters.
     */
    private static final String BASE_VERSION =
        "sha256:1e2e502a6c35fabf92ae47663c15a5302c66acbe876de5949130d14a2f3586e8";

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
