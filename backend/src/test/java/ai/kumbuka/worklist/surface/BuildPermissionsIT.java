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
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The build test of the permissions a build checks without a call of its own
 * and the forms it may answer in place of a value (REA-0019 D19): under a
 * profile that enables {@link NamedPermissionsAdditions}, the document {@code
 * GET /api/declaration} serves and the answer to {@code tools/list} carry
 * both, and the version of the document is not the community one.
 *
 * <p>Runs the service as built, against a real PostgreSQL under the runtime
 * role. Every expectation is a literal written here from the order. The
 * community side is held by {@link CommunityBuildPermissionsIT}.
 */
@QuarkusTest
@TestProfile(BuildPermissionsIT.Named.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class BuildPermissionsIT {

    /** The version of the community document, which this build must not serve. */
    private static final String COMMUNITY_VERSION =
        "sha256:a2e4a43be9faffc268e77bc2a392cd32320685b22d66d4b8821bfb757eb88386";

    /** The profile that enables the double naming a permission and a form. */
    public static class Named implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(NamedPermissionsAdditions.class);
        }
    }

    @Inject TestIdentityAssociation identity;

    @BeforeEach
    void aMember() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
    }

    @Test
    void the_document_carries_the_permission_and_the_form() {
        Response document = given().get("/api/declaration");
        assertThat(document.statusCode()).as(document.asString()).isEqualTo(200);

        assertThat(document.jsonPath().getList("permissions", String.class))
            .as("RED STATE before the change: the document carries no permission of a build")
            .containsExactly("elsewhere.value.reveal");
        assertThat(document.jsonPath().getList("value_forms"))
            .isEqualTo(List.of(Map.of("form", Map.of("withheld", true),
                "description", "A value withheld from this caller.")));
        assertThat(document.jsonPath().getString("version"))
            .as("the version is taken over the document with both")
            .isNotEqualTo(COMMUNITY_VERSION);
    }

    @Test
    void the_tool_list_carries_the_permission_and_the_form() {
        Response tools = Mcp.rpc("tools/list", Map.of());
        assertThat(tools.statusCode()).as(tools.asString()).isEqualTo(200);

        assertThat(tools.jsonPath().getList("result.permissions", String.class))
            .as("RED STATE before the change: the tool list carries no permission of a build")
            .containsExactly("elsewhere.value.reveal");
        assertThat(tools.jsonPath().getList("result.value_forms"))
            .isEqualTo(List.of(Map.of("form", Map.of("withheld", true),
                "description", "A value withheld from this caller.")));
        assertThat(tools.jsonPath().getList("result.tools")).as("and every tool").isNotEmpty();
    }
}
