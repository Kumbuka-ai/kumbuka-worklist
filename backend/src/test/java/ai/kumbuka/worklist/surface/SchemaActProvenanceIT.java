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
import ai.kumbuka.worklist.realm.TestSubjectToken;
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
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Who declared, defined and activated, and by which permission an act on an
 * item was taken (REA-0019 D12; ADR-0022/C2, C5): every committed {@code
 * type_declare}, {@code define} and {@code activate}, over REST and over MCP,
 * appends exactly one row to {@code item_type_act}, carrying the subject of
 * the token, the permission the call was checked for and the path, at the
 * next place of the acts of the type; a refused call and a repeated
 * declaration append none; and every act on the control fields of an item
 * records the permission its call was checked for.
 *
 * <p>The rows are read by SQL under the runtime role {@code kumbuka_worklist}
 * with row level security forced, around the ORM, so that what is compared is
 * what the store holds. Every expectation is a literal written here from
 * REA-0019 D12 and the declared doors of the calls; nothing is read from the
 * service to form one. Every case works in a scope of its own.
 *
 * <h2>The red probe</h2>
 *
 * With the table in place and the line in {@code ItemTypeService} that
 * appends an act taken out, every case of the three calls turns red at its
 * first count of the acts: the store holds none.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class SchemaActProvenanceIT {

    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);

    /** The subject of the token every call here carries, unless a case changes it. */
    private static final String SUBJECT = "probe-subject";

    private static final String SCHEMA_MANAGE = "worklist.schema.manage";
    private static final String ITEM_CREATE = "worklist.item.create";
    private static final String ITEM_UPDATE = "worklist.item.update";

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
        slug = SurfaceFixture.publishScope("acts-" + scope.toString().substring(0, 8), scope,
            "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(scope, view);
        }
        vocabulary.declareStatus(scope, "open", 1, true, false, false, false);
        vocabulary.declareStatus(scope, "doing", 2, true, true, false, false);
        workstreams.requireDefault(scope);
    }

    // ====================================================================
    // Each call on a schema appends one act
    // ====================================================================

    @Test
    void type_declare_define_and_activate_over_rest_each_append_one_act() throws SQLException {
        assertThat(rest("type_declare", Map.of("name", "story")).statusCode()).isEqualTo(200);
        assertThat(acts("story")).as("type_declare appended its act")
            .containsExactly(act(1, "declare", null));
        assertThat(atOf("story", 1)).as("at the instant it wrote into created_at of the type")
            .isEqualTo(column("SELECT created_at FROM worklist.item_type "
                + "WHERE scope_id = ? AND name = 'story'"));

        assertThat(rest("define", Map.of("type", "story", "fields", version("size")))
            .statusCode()).isEqualTo(200);
        assertThat(acts("story")).as("define appended its act, naming version 1")
            .containsExactly(act(1, "declare", null), act(2, "define", 1));
        assertThat(atOf("story", 2)).as("at the instant it wrote into created_at of the version")
            .isEqualTo(versionColumn("story", 1, "created_at"));

        assertThat(rest("activate", Map.of("type", "story", "version", 1)).statusCode())
            .isEqualTo(200);
        assertThat(acts("story")).as("activate appended its act, naming version 1")
            .containsExactly(act(1, "declare", null), act(2, "define", 1),
                act(3, "activate", 1));
        assertThat(atOf("story", 3)).as("at the instant it wrote into activated_at")
            .isEqualTo(versionColumn("story", 1, "activated_at"));
    }

    @Test
    void type_declare_define_and_activate_over_mcp_each_append_one_act() throws SQLException {
        Mcp.answer(Mcp.call("worklist_type_declare", Map.of("scope", slug, "name", "epic")));
        assertThat(acts("epic")).as("type_declare appended its act")
            .containsExactly(act(1, "declare", null));

        Mcp.answer(Mcp.call("worklist_define",
            Map.of("scope", slug, "type", "epic", "fields", version("size"))));
        assertThat(acts("epic")).as("define appended its act, naming version 1")
            .containsExactly(act(1, "declare", null), act(2, "define", 1));

        Mcp.answer(Mcp.call("worklist_activate",
            Map.of("scope", slug, "type", "epic", "version", 1)));
        assertThat(acts("epic")).as("activate appended its act, naming version 1")
            .containsExactly(act(1, "declare", null), act(2, "define", 1),
                act(3, "activate", 1));
    }

    /**
     * The acts name the version they wrote or put in force, so a second
     * version takes acts of its own at the next places of the type.
     */
    @Test
    void a_second_version_takes_the_next_places_and_names_its_own_version() throws SQLException {
        inForce("story");
        assertThat(rest("define", Map.of("type", "story", "fields", version("effort")))
            .statusCode()).isEqualTo(200);
        assertThat(rest("activate", Map.of("type", "story", "version", 2)).statusCode())
            .isEqualTo(200);
        assertThat(acts("story")).containsExactly(act(1, "declare", null), act(2, "define", 1),
            act(3, "activate", 1), act(4, "define", 2), act(5, "activate", 2));
    }

    // ====================================================================
    // What appends no act
    // ====================================================================

    /**
     * A declaration of a name the scope declares already writes nothing; a
     * define the check refuses, a define and an activate without the
     * permission, and an activate by an identity that is no person are
     * refused and append no act, over REST and over MCP.
     */
    @Test
    void a_repeated_declare_and_a_refused_call_append_no_act() throws SQLException {
        assertThat(rest("type_declare", Map.of("name", "story")).statusCode()).isEqualTo(200);
        assertThat(rest("type_declare", Map.of("name", "story")).statusCode())
            .as("a repeated declaration is answered").isEqualTo(200);
        Mcp.answer(Mcp.call("worklist_type_declare", Map.of("scope", slug, "name", "story")));
        assertThat(acts("story")).as("a repeated declaration appends no act")
            .containsExactly(act(1, "declare", null));

        Map<String, Object> mistyped = Map.of("schema", List.of(Map.of("name", "colour",
            "type", "colour", "many", false, "required", false)), "enumerations", List.of());
        assertThat(rest("define", Map.of("type", "story", "fields", mistyped)).statusCode())
            .as("a define the check refuses").isEqualTo(400);
        assertThat(Mcp.reason(Mcp.call("worklist_define",
            Map.of("scope", slug, "type", "story", "fields", mistyped))))
            .isEqualTo("CONTRACT_FIELD_MISTYPED");
        assertThat(acts("story")).as("a refused define appends no act")
            .containsExactly(act(1, "declare", null));

        assertThat(rest("define", Map.of("type", "story", "fields", version("size")))
            .statusCode()).isEqualTo(200);
        for (String kind : List.of("technical", "internal")) {
            identity.setTestIdentity(TestSubjectToken.identity(SurfaceFixture.MEMBER,
                Set.of(SurfaceFixture.OWNER), kind));
            assertThat(rest("activate", Map.of("type", "story", "version", 1)).statusCode())
                .as("activate by a %s identity", kind).isEqualTo(403);
            assertThat(Mcp.reason(Mcp.call("worklist_activate",
                Map.of("scope", slug, "type", "story", "version", 1))))
                .as("over MCP, by a %s identity", kind).isEqualTo("ROLE_INSUFFICIENT");
        }
        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, SurfaceFixture.ITEM_AUTHOR);
        assertThat(rest("define", Map.of("type", "story", "fields", version("effort")))
            .jsonPath().getString("reason")).as("define without worklist.schema.manage")
            .isEqualTo("ROLE_INSUFFICIENT");
        assertThat(rest("activate", Map.of("type", "story", "version", 1))
            .jsonPath().getString("reason")).as("activate without worklist.schema.manage")
            .isEqualTo("ROLE_INSUFFICIENT");
        assertThat(rest("type_declare", Map.of("name", "epic"))
            .jsonPath().getString("reason")).as("type_declare without worklist.schema.manage")
            .isEqualTo("ROLE_INSUFFICIENT");

        SurfaceFixture.asMember(identity);
        assertThat(acts("story")).as("only the declaration and the one taken define")
            .containsExactly(act(1, "declare", null), act(2, "define", 1));
        assertThat(count("SELECT count(*) FROM worklist.item_type_act WHERE scope_id = ?"))
            .as("and no act anywhere else in the scope").isEqualTo(2);
    }

    // ====================================================================
    // The mark of a version a provisioning wrote
    // ====================================================================

    @Test
    void a_version_define_writes_is_no_seed() throws SQLException {
        inForce("story");
        assertThat(versionColumn("story", 1, "seed")).as("a version define wrote")
            .isEqualTo("f");
    }

    // ====================================================================
    // The permission an act on an item records
    // ====================================================================

    /**
     * Every act on the control fields of an item records the permission its
     * call was checked for: an intake {@code worklist.item.create}, a submit,
     * an update and a change of type {@code worklist.item.update}, as their
     * declared doors name them; the path {@code interface}, no owner and no
     * authentication level.
     */
    @Test
    void an_act_on_an_item_records_the_permission_its_call_was_checked_for() throws SQLException {
        inForce("story");
        inForce("bug");

        Response intake = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an intake", "type", "story", "values", Map.of("size", "S")))
            .post(collection() + "?submit=true");
        assertThat(intake.statusCode()).as(intake.asString()).isEqualTo(201);
        String intaken = intake.jsonPath().getString("fields.id");
        assertThat(itemActs(intaken)).as("the intake, over REST")
            .containsExactly(itemAct("intake", ITEM_CREATE));

        Response draft = given().contentType(ContentType.JSON)
            .body(Map.of("title", "a draft", "type", "story", "values", Map.of("size", "M")))
            .post(collection());
        assertThat(draft.statusCode()).as(draft.asString()).isEqualTo(201);
        Response submitted = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(draft.jsonPath().getString("conflict_token")))
            .post(path(draft) + ":submit");
        assertThat(submitted.statusCode()).as(submitted.asString()).isEqualTo(200);
        String id = draft.jsonPath().getString("fields.id");
        assertThat(itemActs(id)).as("the submit, over REST")
            .containsExactly(itemAct("submit", ITEM_UPDATE));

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
        assertThat(itemActs(id)).as("the update and the change of type, over REST")
            .containsExactly(itemAct("submit", ITEM_UPDATE), itemAct("update", ITEM_UPDATE),
                itemAct("retype", ITEM_UPDATE));

        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_create", Map.of(
            "scope", slug, "selector", Selector.ITEM,
            "fields", Map.of("title", "a draft over MCP", "type", "story",
                "values", Map.of("size", "S")))));
        Map<String, Object> submittedOverMcp = Mcp.answer(Mcp.call("worklist_submit", Map.of(
            "address", overMcp.get("address"), "conflict_token", overMcp.get("conflict_token"))));
        Mcp.answer(Mcp.call("worklist_update", Map.of("address", overMcp.get("address"),
            "conflict_token", submittedOverMcp.get("conflict_token"),
            "fields", Map.of("values", Map.of("size", "M")))));
        @SuppressWarnings("unchecked")
        String mcpId = String.valueOf(((Map<String, Object>) overMcp.get("fields")).get("id"));
        assertThat(itemActs(mcpId)).as("the submit and the update, over MCP")
            .containsExactly(itemAct("submit", ITEM_UPDATE), itemAct("update", ITEM_UPDATE));
    }

    // ====================================================================
    // Mechanics
    // ====================================================================

    private Response rest(String call, Map<String, Object> body) {
        return given().contentType(ContentType.JSON).body(body)
            .post("/api/" + slug + "/" + Selector.ITEM + ":" + call);
    }

    private void inForce(String type) {
        assertThat(rest("type_declare", Map.of("name", type)).statusCode()).isEqualTo(200);
        assertThat(rest("define", Map.of("type", type, "fields", version("size")))
            .statusCode()).isEqualTo(200);
        assertThat(rest("activate", Map.of("type", type, "version", 1)).statusCode())
            .isEqualTo(200);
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
     * An act on a schema as {@link #acts} reads it: its place, its kind, the
     * number of its version or {@code -}, the subject of the token, the
     * permission {@code worklist.schema.manage}, the path {@code interface}, no
     * owner and no authentication level.
     */
    private static String act(int sequence, String kind, Integer version) {
        return String.join(" | ", String.valueOf(sequence), kind,
            version == null ? "-" : String.valueOf(version), SUBJECT, SCHEMA_MANAGE,
            "interface", "-", "-");
    }

    /** The acts on the schema of a type of this scope, by their place. */
    private List<String> acts(String type) throws SQLException {
        return rows("SELECT a.sequence, a.kind, coalesce(v.version::text, '-'), "
            + "a.actor_subject, a.permission, a.path, coalesce(a.actor_owner_subject, '-'), "
            + "coalesce(a.authentication_level, '-') FROM worklist.item_type_act a "
            + "JOIN worklist.item_type t ON t.id = a.item_type_id "
            + "LEFT JOIN worklist.type_schema_version v ON v.id = a.definition_version_id "
            + "WHERE a.scope_id = ? AND t.name = '" + type + "' ORDER BY a.sequence", 8);
    }

    /** An act on an item as {@link #itemActs} reads it. */
    private static String itemAct(String kind, String permission) {
        return String.join(" | ", kind, SUBJECT, permission, "interface", "-", "-");
    }

    /** The acts on an item of this scope, in the order they were written. */
    private List<String> itemActs(String itemId) throws SQLException {
        return rows("SELECT kind, actor_subject, permission, path, "
            + "coalesce(actor_owner_subject, '-'), coalesce(authentication_level, '-') "
            + "FROM worklist.item_act WHERE scope_id = ? AND item_id = '" + itemId
            + "'::uuid ORDER BY id", 6);
    }

    private String atOf(String type, int sequence) throws SQLException {
        return column("SELECT a.at FROM worklist.item_type_act a "
            + "JOIN worklist.item_type t ON t.id = a.item_type_id "
            + "WHERE a.scope_id = ? AND t.name = '" + type + "' AND a.sequence = " + sequence);
    }

    private String versionColumn(String type, int version, String column) throws SQLException {
        return column("SELECT v." + column + " FROM worklist.type_schema_version v "
            + "JOIN worklist.item_type t ON t.id = v.item_type_id "
            + "WHERE v.scope_id = ? AND t.name = '" + type + "' AND v.version = " + version);
    }

    private String column(String query) throws SQLException {
        List<String> rows = rows(query, 1);
        assertThat(rows).as(query).hasSize(1);
        return rows.get(0);
    }

    private long count(String query) throws SQLException {
        return Long.parseLong(column(query));
    }

    /**
     * The rows a query of this scope answers under the runtime role bound to
     * the tenant, each as its columns joined by {@code " | "}; the query takes
     * the scope as its one parameter.
     */
    private List<String> rows(String query, int columns) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement(query)) {
                st.setObject(1, scope);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        String[] row = new String[columns];
                        for (int i = 0; i < columns; i++) {
                            row[i] = rs.getString(i + 1);
                        }
                        rows.add(String.join(" | ", Arrays.asList(row)));
                    }
                }
            }
            c.rollback();
        }
        return rows;
    }
}
