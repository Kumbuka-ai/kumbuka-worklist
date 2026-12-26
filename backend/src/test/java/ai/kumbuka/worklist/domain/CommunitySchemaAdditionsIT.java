/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.surface.CommunitySchemaAdditions;
import ai.kumbuka.worklist.surface.ControlFields;
import ai.kumbuka.worklist.surface.Mcp;
import ai.kumbuka.worklist.surface.SchemaAdditions;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.StoreRows;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The community build adds nothing to the declaration of {@code define} and
 * answers as it did before the build could (REA-0019 D18): the bean every
 * reader of the declaration is handed is {@link CommunitySchemaAdditions};
 * the document {@code GET /api/declaration} serves carries the version of the
 * document of the base, and as the version is the
 * hash over the whole canonical content but the version itself ({@link
 * ai.kumbuka.worklist.surface.DeclarationDocument}), the canonical content is
 * unchanged; the tool list describes {@code fields} of {@code define} as the document
 * does; and {@code define} answers an entry with a member nobody declares as
 * it did -- {@code CONTRACT_FIELD_UNDECLARED} at the entry, and {@code
 * CONTRACT_FIELD_MISTYPED} where the entry is of the type record, in the order
 * of the entries.
 *
 * <p>The version is a literal. It was read from the declaration file published
 * for 0.20.0 ({@code ai.kumbuka:kumbuka-worklist:0.20.0:json:declaration}); a
 * later change of the declaration moves it, and that change writes the new
 * literal here with its reason. Moved by the message of a refused write of a
 * control field whose value the read filter withholds, which the declaration
 * lists under {@code ROLE_INSUFFICIENT} beside the code's own and the one of a
 * refused listing (REA-0019 D21); the literal is the version the community
 * build of that change served in its pull request check. Against the real database under the runtime
 * role; a refused call is held to write nothing.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class CommunitySchemaAdditionsIT {

    private static final String SLUG = "community-additions";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf42");
    private static final String TYPE = "plainly";

    /** A member no build declares, which no answer may carry. */
    private static final String STRAY = "zz_stray_member_5521";

    /**
     * The version of the document of the base: that of 0.20.0, moved by the
     * message of a refused write under {@code ROLE_INSUFFICIENT}.
     */
    private static final String BASE_VERSION =
        "sha256:a2e4a43be9faffc268e77bc2a392cd32320685b22d66d4b8821bfb757eb88386";

    /** Whether the type is declared, once for the class. */
    private static boolean declared;

    @Inject SchemaAdditions additions;
    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;

    @BeforeEach
    void aScopeWithTheTypeDeclared() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        selectors.open(SCOPE, Selector.ITEM);
        if (!declared) {
            Response type = ControlFields.declare(SLUG, TYPE);
            assertThat(type.statusCode()).as(type.asString()).isEqualTo(200);
            declared = true;
        }
    }

    @Test
    void the_bean_injected_is_the_community_default_and_adds_nothing() {
        assertThat(ClientProxy.unwrap(additions).getClass())
            .isEqualTo(CommunitySchemaAdditions.class);
        assertThat(additions.members()).isEmpty();
        assertThat(additions.types()).isEmpty();
    }

    @Test
    void the_document_carries_the_version_of_the_base() {
        Response document = given().get("/api/declaration");
        assertThat(document.statusCode()).as(document.asString()).isEqualTo(200);

        assertThat(document.jsonPath().getString("version"))
            .as("the version of the document of the base")
            .isEqualTo(BASE_VERSION);
        assertThat(document.header("ETag")).contains(BASE_VERSION);

        String fields = document.jsonPath().getString("calls.find { it.call == "
            + "'worklist_define' }.arguments.find { it.name == 'fields' }.description");
        Response tools = Mcp.rpc("tools/list", Map.of());
        assertThat(tools.jsonPath().getString("result.tools.find { it.name == "
                + "'worklist_define' }.inputSchema.properties.fields.description"))
            .as("the tool list describes fields of define as the document does")
            .isEqualTo(fields);
    }

    @Test
    void a_member_nobody_declares_is_refused_as_it_was_in_the_order_of_the_entries() {
        Map<String, Long> before = StoreRows.counts();

        assertRefused(version(withStray("loose", "text")), "CONTRACT_FIELD_UNDECLARED",
            "fields.schema[0]");
        assertRefused(version(withStray("box", "record")), "CONTRACT_FIELD_MISTYPED",
            "fields.schema[0]");
        assertRefused(version(withStray("loose", "text"),
                ControlFields.field("box", "record", false, false, null)),
            "CONTRACT_FIELD_UNDECLARED", "fields.schema[0]");
        assertRefused(version(ControlFields.field("box", "record", false, false, null),
                withStray("loose", "text")),
            "CONTRACT_FIELD_MISTYPED", "fields.schema[0]");
        assertRefused(version(ControlFields.field("plain", "text", false, false, null),
                withStray("loose", "text")),
            "CONTRACT_FIELD_UNDECLARED", "fields.schema[1]");

        assertThat(StoreRows.counts()).as("no refused define wrote anything").isEqualTo(before);
    }

    private void assertRefused(Map<String, Object> version, String reason, String path) {
        Response overRest = ControlFields.define(SLUG, TYPE, version);
        assertThat(overRest.statusCode()).as(overRest.asString()).isEqualTo(400);
        assertThat(overRest.jsonPath().getString("reason")).as(overRest.asString())
            .isEqualTo(reason);
        assertThat(overRest.jsonPath().getList("data.offenders", String.class))
            .containsExactly(path);
        assertThat(overRest.asString()).as("no name sent").doesNotContain(STRAY);

        Response overMcp = Mcp.call("worklist_define",
            Map.of("scope", SLUG, "type", TYPE, "fields", version));
        assertThat(Mcp.reason(overMcp)).as(overMcp.asString()).isEqualTo(reason);
        assertThat(overMcp.jsonPath().getList("result.structuredContent.data.offenders",
                String.class))
            .containsExactly(path);
        assertThat(overMcp.asString()).as("no name sent").doesNotContain(STRAY);
    }

    private static Map<String, Object> withStray(String name, String type) {
        Map<String, Object> entry = ControlFields.field(name, type, false, false, null);
        entry.put(STRAY, true);
        return entry;
    }

    @SafeVarargs
    private static Map<String, Object> version(Map<String, Object>... entries) {
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("schema", List.of(entries));
        version.put("enumerations", List.of());
        return version;
    }
}
