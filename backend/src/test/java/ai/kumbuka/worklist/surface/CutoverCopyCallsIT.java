/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.tenancy.CutoverStoreResource;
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
import org.testcontainers.containers.Container;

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
 * R9, the counter-probe of D6 after the copy of the cut-over: on a scope the
 * copy carried (one scope of the stock of {@code CutoverStock}, renamed, the
 * store line built by the service at its start, the copy run with psql as the
 * migrator), create, submit, update, retype, type_declare, define and
 * activate are called over REST and over MCP. Every act they write names the
 * permission its call was checked for -- an intake, a submit, an update and a
 * retype on an item, a declare, a define and an activate on a schema; the
 * create of a draft writes no act -- and none of them writes the kind or the
 * path {@code import}. An update that names the kind and the path {@code
 * import} is refused over both channels. The acts of the copy are, after all
 * these calls, the rows the copy wrote.
 *
 * <p>The acts are read by SQL under the runtime role with the tenant bound.
 * Every expectation is a literal: the kinds and permissions of the calls as
 * the declared doors name them ({@code SchemaActProvenanceIT} holds the same
 * doors on a scope without a copy), the acts of the copy as the order names
 * them, the counts as the calls below make them.
 */
@QuarkusTest
@QuarkusTestResource(value = CutoverStoreResource.class, restrictToAnnotatedClass = true)
class CutoverCopyCallsIT {

    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);
    private static final UUID SCOPE = CutoverStoreResource.SCOPE;

    @Inject TestIdentityAssociation identity;

    private static String slug;

    @BeforeEach
    void theCopiedScope() throws Exception {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        if (slug == null) {
            Container.ExecResult copy = CutoverStoreResource.copy("cutover-operator");
            assertThat(copy.getExitCode()).as("the copy ran: " + copy.getStderr()).isZero();
            slug = SurfaceFixture.publishScope("copied-c9", SCOPE, "project", false);
        }
    }

    @Test
    void every_call_after_the_copy_names_its_permission_and_none_writes_import()
            throws SQLException {
        List<String> copyActs = rows(COPY_ACTS);
        List<String> copyTypeActs = rows(COPY_TYPE_ACTS);
        assertThat(rows("SELECT a.kind || ' ' || a.path || ' ' || a.actor_subject || ' ' "
                + "|| coalesce(a.permission, '-') || ' ' || i.number FROM worklist.item_act a "
                + "JOIN worklist.item i ON i.id = a.item_id WHERE a.scope_id = ? "
                + "ORDER BY i.number"))
            .as("the copy wrote one act import per item with a carried value, without "
                + "permission")
            .containsExactly("import import cutover-operator - 2",
                "import import cutover-operator - 6", "import import cutover-operator - 8",
                "import import cutover-operator - 9", "import import cutover-operator - 10");
        assertThat(rows("SELECT t.name || ' ' || a.sequence || ' ' || a.kind || ' ' || a.path "
                + "|| ' ' || coalesce(a.permission, '-') FROM worklist.item_type_act a "
                + "JOIN worklist.item_type t ON t.id = a.item_type_id WHERE a.scope_id = ? "
                + "ORDER BY t.name"))
            .as("and one act import per item type")
            .containsExactly("bug 1 import import -", "item 1 import import -",
                "story 1 import import -");

        // REST: type_declare of a new type; define and activate a version 2 of a copied type.
        assertThat(rest("type_declare", Map.of("name", "task")).statusCode()).isEqualTo(200);
        assertThat(rest("define", Map.of("type", "story", "fields", version("size")))
            .statusCode()).isEqualTo(200);
        assertThat(rest("activate", Map.of("type", "story", "version", 2)).statusCode())
            .isEqualTo(200);
        // REST: an intake, a create and its submit, an update and a retype of copied items.
        Response intake = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an intake after the copy", "type", "story",
                "values", Map.of("size", "S")))
            .post(collection() + "?submit=true");
        assertThat(intake.statusCode()).as(intake.asString()).isEqualTo(201);
        Response draft = given().contentType(ContentType.JSON)
            .body(Map.of("title", "a draft after the copy", "type", "story",
                "values", Map.of("size", "M")))
            .post(collection());
        assertThat(draft.statusCode()).as(draft.asString()).isEqualTo(201);
        Response submitted = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(draft.jsonPath().getString("conflict_token")))
            .post(path(draft) + ":submit");
        assertThat(submitted.statusCode()).as(submitted.asString()).isEqualTo(200);
        Response updated = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(token(2)))
            .body(Map.of("values", Map.of("summary", "changed after the copy")))
            .patch(collection() + "/2");
        assertThat(updated.statusCode()).as(updated.asString()).isEqualTo(200);
        Response retyped = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(token(9)))
            .body(Map.of("type", "story", "values", Map.of("size", "L")))
            .patch(collection() + "/9");
        assertThat(retyped.statusCode()).as(retyped.asString()).isEqualTo(200);

        // MCP: the same calls on another type and other copied items.
        Mcp.answer(Mcp.call("worklist_type_declare", Map.of("scope", slug, "name", "epic")));
        Mcp.answer(Mcp.call("worklist_define",
            Map.of("scope", slug, "type", "bug", "fields", version("size"))));
        Mcp.answer(Mcp.call("worklist_activate", Map.of("scope", slug, "type", "bug",
            "version", 2)));
        Map<String, Object> created = Mcp.answer(Mcp.call("worklist_create", Map.of(
            "scope", slug, "selector", Selector.ITEM,
            "fields", Map.of("title", "a draft over MCP after the copy", "type", "bug",
                "values", Map.of("size", "S")))));
        Mcp.answer(Mcp.call("worklist_submit", Map.of(
            "address", created.get("address"), "conflict_token", created.get("conflict_token"))));
        Mcp.answer(Mcp.call("worklist_update", Map.of(
            "address", "worklist://" + slug + "/item/6", "conflict_token", token(6),
            "fields", Map.of("values", Map.of("legacy", "changed over MCP")))));
        Mcp.answer(Mcp.call("worklist_update", Map.of(
            "address", "worklist://" + slug + "/item/2", "conflict_token", token(2),
            "fields", Map.of("type", "bug", "values", Map.of("size", "M")))));

        // A call that names the kind or the path import.
        Response naming = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(token(6)))
            .body(Map.of("values", Map.of("legacy", "naming import"), "kind", "import",
                "path", "import"))
            .patch(collection() + "/6");
        assertThat(naming.statusCode()).as("a REST update naming the kind and the path import "
            + "is refused: " + naming.asString()).isEqualTo(400);
        Response namingOverMcp = Mcp.call("worklist_update", Map.of(
            "address", "worklist://" + slug + "/item/6", "conflict_token", token(6),
            "fields", Map.of("values", Map.of("legacy", "naming import over MCP"),
                "kind", "import", "path", "import")));
        assertThat(namingOverMcp.jsonPath().getBoolean("result.isError"))
            .as("and so is an update over MCP: " + namingOverMcp.asString()).isTrue();

        assertThat(rows("SELECT a.kind || ' ' || a.path || ' ' || coalesce(a.permission, '-') "
                + "FROM worklist.item_act a WHERE a.scope_id = ? AND a.kind <> 'import' "
                + "ORDER BY a.id"))
            .as("every act on an item since the copy names its permission: intake, submit, "
                + "update and retype over REST; submit, update and retype over MCP")
            .containsExactly("intake interface worklist.item.create",
                "submit interface worklist.item.update",
                "update interface worklist.item.update",
                "retype interface worklist.item.update",
                "submit interface worklist.item.update",
                "update interface worklist.item.update",
                "retype interface worklist.item.update");
        assertThat(rows("SELECT a.kind || ' ' || a.path || ' ' || coalesce(a.permission, '-') "
                + "FROM worklist.item_type_act a WHERE a.scope_id = ? AND a.kind <> 'import' "
                + "ORDER BY a.id"))
            .as("and every act on a schema: declare, define and activate over each channel")
            .containsExactly("declare interface worklist.schema.manage",
                "define interface worklist.schema.manage",
                "activate interface worklist.schema.manage",
                "declare interface worklist.schema.manage",
                "define interface worklist.schema.manage",
                "activate interface worklist.schema.manage");
        assertThat(rows("SELECT count(*) FROM worklist.item_act WHERE scope_id = ? "
                + "AND (kind = 'import' OR path = 'import')"))
            .as("the acts import on items are still the five of the copy").containsExactly("5");
        assertThat(rows("SELECT count(*) FROM worklist.item_type_act WHERE scope_id = ? "
                + "AND (kind = 'import' OR path = 'import')"))
            .as("and on schemas the three of the copy").containsExactly("3");
        assertThat(rows(COPY_ACTS)).as("each of them as the copy wrote it").isEqualTo(copyActs)
            .hasSize(5);
        assertThat(rows(COPY_TYPE_ACTS)).isEqualTo(copyTypeActs).hasSize(3);
    }

    /** Every column of the acts import on items of the scope, one line per act. */
    private static final String COPY_ACTS = "SELECT a::text FROM worklist.item_act a "
        + "WHERE a.scope_id = ? AND a.kind = 'import' ORDER BY a.id";

    /** Every column of the acts import on schemas of the scope, one line per act. */
    private static final String COPY_TYPE_ACTS = "SELECT a::text FROM worklist.item_type_act a "
        + "WHERE a.scope_id = ? AND a.kind = 'import' ORDER BY a.id";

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

    private static String collection() {
        return "/api/" + slug + "/" + Selector.ITEM;
    }

    private static String path(Response item) {
        String address = item.jsonPath().getString("address");
        return collection() + "/" + address.substring(address.lastIndexOf('/') + 1);
    }

    /** The conflict token of a copied item, as a read over REST answers it. */
    private static String token(int number) {
        Response read = given().get(collection() + "/" + number);
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        return read.jsonPath().getString("conflict_token");
    }

    private static String quoted(String token) {
        return "\"" + token + "\"";
    }

    /**
     * The first column of the rows a query of the copied scope answers under
     * the runtime role bound to the tenant; the query takes the scope as its
     * one parameter.
     */
    private static List<String> rows(String query) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement(query)) {
                st.setObject(1, SCOPE);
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
