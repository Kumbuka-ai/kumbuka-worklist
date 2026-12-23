/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.surface.ControlFields;
import ai.kumbuka.worklist.surface.Mcp;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.StoreRows;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The build test of the members and types a build adds to the declaration of
 * {@code define} (REA-0019 D18; REA-0026 D26): under a profile that enables
 * {@link AddedSchemaMembers} -- the optional member {@code origin}, an object,
 * and the type {@code tree} -- and the recording type check {@link
 * ReplacedTypeCheck}, the declaration document, the tool list and the
 * description of {@code fields} of {@code define} name both; an added member
 * a caller sends reaches the type check unread under its name, and a member
 * that neither the core nor the build declares reaches no check and is
 * refused by the core as {@code CONTRACT_FIELD_UNDECLARED} at the path of its
 * entry.
 *
 * <p>Runs against a real PostgreSQL under the runtime role, through the REST
 * surface and the assistant surface. Every expectation of what the build adds
 * is a literal written here, from the order; that the tool list describes
 * {@code fields} as the document does is held beside them as their agreement,
 * not in their place. The community side of the same questions is held by
 * {@link CommunitySchemaAdditionsIT}.
 */
@QuarkusTest
@TestProfile(SchemaAdditionsIT.Added.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class SchemaAdditionsIT {

    private static final String SLUG = "schema-additions";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf41");
    private static final String TYPE = "sourced";

    /** A member no build declares, which no answer and no check may meet. */
    private static final String STRAY = "zz_stray_member_5521";

    /** The version of the community document at the base, which this build must not serve. */
    private static final String COMMUNITY_VERSION =
        "sha256:e1b365891a12fe508d48ef423fdc30c5a719cabc6dcab38922a2f3015c424ce2";

    /** The profile that enables the added members and the recording type check. */
    public static class Added implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(AddedSchemaMembers.class, ReplacedTypeCheck.class);
        }
    }

    /** Whether the type is declared, once for the class. */
    private static boolean declared;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject ReplacedTypeCheck typeCheck;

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
        typeCheck.reset();
    }

    // -----------------------------------------------------------------------
    // R1: the declaration names what the build adds
    // -----------------------------------------------------------------------

    @Test
    void r1_the_document_the_tool_list_and_the_description_of_fields_name_the_additions() {
        Response document = given().get("/api/declaration");
        assertThat(document.statusCode()).as(document.asString()).isEqualTo(200);
        String fields = document.jsonPath().getString("calls.find { it.call == "
            + "'worklist_define' }.arguments.find { it.name == 'fields' }.description");

        assertThat(fields)
            .as("RED STATE before the change: the description of fields of define is the "
                + "fixed text of the core and names neither the added type nor the added member")
            .contains("tree: A field whose value is a tree of nodes.")
            .contains("origin (object, optional): Where the field was taken from.");
        assertThat(fields.indexOf("tree:")).as("the types stand before the members")
            .isLessThan(fields.indexOf("origin ("));
        assertThat(document.jsonPath().getString("version"))
            .as("the version is taken over the document with the additions")
            .isNotEqualTo(COMMUNITY_VERSION);

        Response tools = Mcp.rpc("tools/list", Map.of());
        String listed = tools.jsonPath().getString("result.tools.find { it.name == "
            + "'worklist_define' }.inputSchema.properties.fields.description");
        assertThat(listed)
            .as("RED STATE before the change: the tool list names neither addition")
            .contains("tree: A field whose value is a tree of nodes.")
            .contains("origin (object, optional): Where the field was taken from.");
        assertThat(listed).as("the tool list describes fields of define as the document does")
            .isEqualTo(fields);
    }

    // -----------------------------------------------------------------------
    // R2: the form check of define
    // -----------------------------------------------------------------------

    @Test
    void r2_an_added_member_reaches_the_type_check_unread_under_its_name() {
        Map<String, Object> entry = ControlFields.field("plain", "text", false, false, null);
        entry.put("origin", Map.of("from", "elsewhere"));

        ControlFields.define(SLUG, TYPE, version(entry));

        assertThat(typeCheck.definitionCalls()).as("define asked the type check once")
            .singleElement()
            .extracting(SchemaDraft::added)
            .isEqualTo(List.of(Map.of("origin", Map.of("from", "elsewhere"))));
    }

    @Test
    void r2_a_member_nobody_declares_is_refused_by_the_core_and_reaches_no_check() {
        Map<String, Object> stray = ControlFields.field("plain", "text", false, false, null);
        stray.put(STRAY, true);
        Map<String, Object> both = ControlFields.field("other", "text", false, false, null);
        both.put("origin", Map.of("from", "elsewhere"));
        both.put(STRAY, true);
        Map<String, Long> before = StoreRows.counts();

        for (Map<String, Object> entry : List.of(stray, both)) {
            Response overRest = ControlFields.define(SLUG, TYPE, version(entry));
            assertThat(overRest.statusCode()).as(overRest.asString()).isEqualTo(400);
            assertThat(overRest.jsonPath().getString("reason"))
                .isEqualTo("CONTRACT_FIELD_UNDECLARED");
            assertThat(overRest.jsonPath().getList("data.offenders", String.class))
                .as("the entry by its position").containsExactly("fields.schema[0]");
            assertThat(overRest.asString()).as("no name sent").doesNotContain(STRAY);

            Response overMcp = Mcp.call("worklist_define",
                Map.of("scope", SLUG, "type", TYPE, "fields", version(entry)));
            assertThat(Mcp.reason(overMcp)).isEqualTo("CONTRACT_FIELD_UNDECLARED");
            assertThat(overMcp.jsonPath().getList("result.structuredContent.data.offenders",
                    String.class))
                .containsExactly("fields.schema[0]");
            assertThat(overMcp.asString()).doesNotContain(STRAY);
        }
        assertThat(StoreRows.counts()).as("no refused define wrote anything").isEqualTo(before);

        assertThat(typeCheck.definitionCalls())
            .as("RED STATE before the change: the member nobody declares arrives at the type "
                + "check among the added members of its entry")
            .flatExtracting(SchemaDraft::added)
            .allSatisfy(added -> assertThat(added).doesNotContainKey(STRAY));
        assertThat(typeCheck.definitionCalls())
            .as("the added member beside it still arrives")
            .flatExtracting(SchemaDraft::added)
            .contains(Map.of("origin", Map.of("from", "elsewhere")));

        // In the case both the community default the double answers with
        // refuses the entry itself, for its added member, with the same code
        // at the same path. Armed to refuse only a later entry, the check
        // refuses nothing at the first, so its refusal is the core's alone.
        typeCheck.reset();
        typeCheck.armDefinition(new DefinitionRefusal(FieldRefusal.Code.CONTRACT_FIELD_MISTYPED,
            1));
        Map<String, Object> twoEntries = new LinkedHashMap<>();
        twoEntries.put("schema", List.of(both,
            ControlFields.field("later", "text", false, false, null)));
        twoEntries.put("enumerations", List.of());
        Response coreAlone = ControlFields.define(SLUG, TYPE, twoEntries);
        assertThat(coreAlone.statusCode()).as(coreAlone.asString()).isEqualTo(400);
        assertThat(coreAlone.jsonPath().getString("reason"))
            .as("the core refuses the member nobody declares where the check refuses nothing")
            .isEqualTo("CONTRACT_FIELD_UNDECLARED");
        assertThat(coreAlone.jsonPath().getList("data.offenders", String.class))
            .as("at the entry that carries it, before the check's refusal of the later entry")
            .containsExactly("fields.schema[0]");
        assertThat(coreAlone.asString()).as("no name sent").doesNotContain(STRAY);
        assertThat(typeCheck.definitionCalls()).as("the check was asked")
            .singleElement()
            .extracting(SchemaDraft::added)
            .isEqualTo(List.of(Map.of("origin", Map.of("from", "elsewhere")), Map.of()));
        assertThat(StoreRows.counts()).as("nor did this one write anything").isEqualTo(before);
    }

    private static Map<String, Object> version(Map<String, Object> entry) {
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("schema", List.of(entry));
        version.put("enumerations", List.of());
        return version;
    }
}
