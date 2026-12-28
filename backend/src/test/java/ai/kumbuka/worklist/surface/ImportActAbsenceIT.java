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
import ai.kumbuka.worklist.tenancy.Db;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * R6, the counter-probe of the act kind {@code import}: the store admits the
 * kind and the path {@code import} since V8, and no call writes either. After
 * create, submit, update, retype, type_declare, define and activate over REST
 * and over MCP, the acts of the scope carry the kinds and the path the calls
 * write, and none carries the kind or the path {@code import}.
 *
 * <p>The acts are read by SQL under the runtime role with the tenant bound.
 * The kinds and the path expected are literals from the order and the
 * declared doors of the calls.
 *
 * <p>This probe was green before V8 as well: no call wrote {@code import}
 * then, and the check of the store refused it. It holds that V8 widened the
 * store and nothing else; {@code architecture.ImportActLiteralTest} holds the
 * same of the source.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ImportActAbsenceIT {

    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    private UUID scope;
    private String slug;

    @BeforeEach
    void aScopeOfItsOwn() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        scope = UUID.randomUUID();
        slug = SurfaceFixture.publishScope("imports-" + scope.toString().substring(0, 8), scope,
            "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(scope, view);
        }
        vocabulary.declareStatus(scope, "open", 1, true, false, false, false);
        workstreams.requireDefault(scope);
    }

    @Test
    void no_call_over_rest_or_mcp_writes_the_kind_or_the_path_import() throws SQLException {
        // REST: type_declare, define and activate of two types.
        for (String type : List.of("story", "bug")) {
            assertThat(rest("type_declare", Map.of("name", type)).statusCode()).isEqualTo(200);
            assertThat(rest("define", Map.of("type", type, "fields", version("size")))
                .statusCode()).isEqualTo(200);
            assertThat(rest("activate", Map.of("type", type, "version", 1)).statusCode())
                .isEqualTo(200);
        }
        // REST: create and submit in one (intake), create, submit, update, retype.
        Response intake = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an intake", "type", "story", "values", Map.of("size", "S")))
            .post(collection() + "?submit=true");
        assertThat(intake.statusCode()).as(intake.asString()).isEqualTo(201);
        Response draft = given().contentType(ContentType.JSON)
            .body(Map.of("title", "a draft", "type", "story", "values", Map.of("size", "M")))
            .post(collection());
        assertThat(draft.statusCode()).as(draft.asString()).isEqualTo(201);
        Response submitted = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(draft.jsonPath().getString("conflict_token")))
            .post(path(draft) + ":submit");
        assertThat(submitted.statusCode()).as(submitted.asString()).isEqualTo(200);
        Response updated = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(submitted.jsonPath().getString("conflict_token")))
            .body(Map.of("values", Map.of("size", "L")))
            .patch(path(draft));
        assertThat(updated.statusCode()).as(updated.asString()).isEqualTo(200);
        Response retyped = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(updated.jsonPath().getString("conflict_token")))
            .body(Map.of("type", "bug", "values", Map.of("size", "S")))
            .patch(path(draft));
        assertThat(retyped.statusCode()).as(retyped.asString()).isEqualTo(200);

        // MCP: the same calls on two other types.
        for (String type : List.of("epic", "task")) {
            Mcp.answer(Mcp.call("worklist_type_declare", Map.of("scope", slug, "name", type)));
            Mcp.answer(Mcp.call("worklist_define",
                Map.of("scope", slug, "type", type, "fields", version("size"))));
            Mcp.answer(Mcp.call("worklist_activate",
                Map.of("scope", slug, "type", type, "version", 1)));
        }
        Map<String, Object> created = Mcp.answer(Mcp.call("worklist_create", Map.of(
            "scope", slug, "selector", Selector.ITEM,
            "fields", Map.of("title", "a draft over MCP", "type", "epic",
                "values", Map.of("size", "S")))));
        Map<String, Object> submittedOverMcp = Mcp.answer(Mcp.call("worklist_submit", Map.of(
            "address", created.get("address"), "conflict_token", created.get("conflict_token"))));
        Map<String, Object> updatedOverMcp = Mcp.answer(Mcp.call("worklist_update", Map.of(
            "address", created.get("address"),
            "conflict_token", submittedOverMcp.get("conflict_token"),
            "fields", Map.of("values", Map.of("size", "M")))));
        Mcp.answer(Mcp.call("worklist_update", Map.of("address", created.get("address"),
            "conflict_token", updatedOverMcp.get("conflict_token"),
            "fields", Map.of("type", "task", "values", Map.of("size", "L")))));

        assertThat(rows("SELECT count(*) FROM worklist.item_act WHERE scope_id = ?"))
            .as("seven acts on items: intake, submit, update and retype over REST; submit, "
                + "update and retype over MCP, whose create writes none")
            .containsExactly("7");
        assertThat(rows("SELECT count(*) FROM worklist.item_type_act WHERE scope_id = ?"))
            .as("twelve acts on schemas: declare, define and activate of two types over each "
                + "channel")
            .containsExactly("12");
        assertThat(rows("SELECT DISTINCT kind FROM worklist.item_act WHERE scope_id = ? "
                + "ORDER BY 1"))
            .as("the acts on items carry the kinds the calls write")
            .containsExactly("intake", "retype", "submit", "update");
        assertThat(rows("SELECT DISTINCT path FROM worklist.item_act WHERE scope_id = ?"))
            .as("on the path the calls came by").containsExactly("interface");
        assertThat(rows("SELECT DISTINCT kind FROM worklist.item_type_act WHERE scope_id = ? "
                + "ORDER BY 1"))
            .as("the acts on schemas carry the kinds the calls write")
            .containsExactly("activate", "declare", "define");
        assertThat(rows("SELECT DISTINCT path FROM worklist.item_type_act WHERE scope_id = ?"))
            .as("on the path the calls came by").containsExactly("interface");
        assertThat(rows("SELECT count(*) FROM worklist.item_act WHERE scope_id = ? "
                + "AND (kind = 'import' OR path = 'import')"))
            .as("no act on an item carries the kind or the path import").containsExactly("0");
        assertThat(rows("SELECT count(*) FROM worklist.item_type_act WHERE scope_id = ? "
                + "AND (kind = 'import' OR path = 'import')"))
            .as("nor any act on a schema").containsExactly("0");
    }

    // ====================================================================
    // Mechanics
    // ====================================================================

    private Response rest(String call, Map<String, Object> body) {
        return given().contentType(ContentType.JSON).body(body)
            .post(collection() + ":" + call);
    }

    /** A version with one optional text field of the name given. */
    private static Map<String, Object> version(String field) {
        return Map.of("schema", List.of(Map.of("name", field, "type", "text", "many", false,
            "required", false)), "enumerations", List.of());
    }

    private String collection() {
        return "/api/" + slug + "/" + Selector.ITEM;
    }

    private String path(Response item) {
        String address = item.jsonPath().getString("address");
        return collection() + "/" + address.substring(address.lastIndexOf('/') + 1);
    }

    private static String quoted(String token) {
        return "\"" + token + "\"";
    }

    /**
     * The first column of the rows a query of this scope answers under the
     * runtime role bound to the tenant; the query takes the scope as its one
     * parameter.
     */
    private List<String> rows(String query) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement(query)) {
                st.setObject(1, scope);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        rows.add(rs.getString(1));
                    }
                }
            }
            c.rollback();
        }
        return rows;
    }
}
