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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The write path of the control fields (REA-0019 S3, D7, D8), over REST and
 * over MCP: the submit of a draft and an intake (a call of REST alone) each
 * write the item's first act with its values; every later write of values is an act of its own; a
 * closed item takes no write; an empty list is a value; and a field of a type
 * the community build does not carry is refused at the write, whatever the
 * version declares.
 *
 * <p>The acts are counted by SQL under the service's own role, around the ORM,
 * so that what is compared is what the store holds. The expectations are
 * written from REA-0019 D7 and D8 and nothing is read from the service to form
 * them.
 *
 * <h2>The red probe</h2>
 *
 * Against the service before the control fields, every case fails at its
 * setup: {@code type_declare} is no call of the item collection. With the
 * write path in place and the act of an update left out, the case of the later
 * write turns red at the count of the acts.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ControlFieldWritePathIT {

    private static final String SLUG = "control-field-writes";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf02");
    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);

    /** A type whose version in force declares a field of the enterprise type record. */
    private static final String RECORDED = "recorded";

    /** Whether the types are declared and in force, once for the class. */
    private static boolean inForce;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    @BeforeEach
    void aScopeWithItsTypesInForce() throws SQLException {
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
            recordedInForce();
            inForce = true;
        }
    }

    // ====================================================================
    // The first act: submit and intake
    // ====================================================================

    @Test
    void the_submit_of_a_draft_writes_its_values_as_the_first_act_over_rest() throws SQLException {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", "a draft to submit", "type", ControlFields.DEFECT,
                "values", values("severity", "low", "note", "a first note")))
            .post(collection());
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        String id = created.jsonPath().getString("fields.id");
        assertThat(acts(id)).as("a draft writes no act").isEmpty();

        Response submitted = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(created.jsonPath().getString("conflict_token")))
            .post(path(created) + ":submit");
        assertThat(submitted.statusCode()).as(submitted.asString()).isEqualTo(200);

        assertThat(acts(id)).as("the submit is the item's first act").containsExactly("submit");
        assertThat(given().get(path(created)).jsonPath().getMap("fields.values"))
            .isEqualTo(values("severity", "low", "note", "a first note"));
    }

    @Test
    void the_submit_of_a_draft_writes_its_values_as_the_first_act_over_mcp() throws SQLException {
        Map<String, Object> created = Mcp.answer(Mcp.call("worklist_create", Map.of(
            "scope", SLUG, "selector", Selector.ITEM,
            "fields", Map.of("title", "a draft to submit", "type", ControlFields.DEFECT,
                "values", values("severity", "high")))));
        String id = String.valueOf(fields(created).get("id"));

        Map<String, Object> submitted = Mcp.answer(Mcp.call("worklist_submit", Map.of(
            "address", created.get("address"), "conflict_token", created.get("conflict_token"))));

        assertThat(acts(id)).as("the submit is the item's first act").containsExactly("submit");
        assertThat(fields(submitted).get("values")).isEqualTo(values("severity", "high"));
    }

    /**
     * The intake is a call of REST alone: MCP carries no {@code submit} on
     * create, and an assistant creates and submits in two acts, the second of
     * which is the case over MCP above.
     */
    @Test
    void an_intake_writes_its_values_as_the_first_act_over_rest() throws SQLException {
        Response overRest = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an intake", "type", ControlFields.DEFECT,
                "values", values("severity", "low", "due", "2026-12-24")))
            .post(collection() + "?submit=true");
        assertThat(overRest.statusCode()).as(overRest.asString()).isEqualTo(201);
        assertThat(acts(overRest.jsonPath().getString("fields.id")))
            .as("an intake is the item's first act").containsExactly("intake");
        assertThat(overRest.jsonPath().getMap("fields.values"))
            .isEqualTo(values("severity", "low", "due", "2026-12-24"));
    }

    // ====================================================================
    // A later write is an act of its own
    // ====================================================================

    @Test
    void a_later_write_of_values_is_an_act_of_its_own_over_rest() throws SQLException {
        Response item = intake(values("severity", "low"));
        String id = item.jsonPath().getString("fields.id");

        Response updated = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(item.jsonPath().getString("conflict_token")))
            .body(Map.of("values", values("severity", "high", "note", "raised")))
            .patch(path(item));
        assertThat(updated.statusCode()).as(updated.asString()).isEqualTo(200);

        assertThat(acts(id)).as("the update wrote an act beside the intake")
            .containsExactly("intake", "update");
        assertThat(updated.jsonPath().getMap("fields.values"))
            .isEqualTo(values("severity", "high", "note", "raised"));
    }

    @Test
    void a_later_write_of_values_is_an_act_of_its_own_over_mcp() throws SQLException {
        Response item = intake(values("severity", "low"));
        String id = item.jsonPath().getString("fields.id");

        Map<String, Object> updated = Mcp.answer(Mcp.call("worklist_update", Map.of(
            "address", item.jsonPath().getString("address"),
            "conflict_token", item.jsonPath().getString("conflict_token"),
            "fields", Map.of("values", values("severity", "low", "labels", List.of("ui"))))));

        assertThat(acts(id)).as("the update wrote an act beside the intake")
            .containsExactly("intake", "update");
        assertThat(fields(updated).get("values"))
            .isEqualTo(values("severity", "low", "labels", List.of("ui")));
    }

    // ====================================================================
    // A closed item takes no write
    // ====================================================================

    @Test
    void a_closed_item_takes_no_write_of_values_over_rest_and_mcp() throws SQLException {
        Response item = intake(values("severity", "low"));
        String id = item.jsonPath().getString("fields.id");
        Response closed = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(item.jsonPath().getString("conflict_token")))
            .body(Map.of("status", "done"))
            .post(path(item) + ":close");
        assertThat(closed.statusCode()).as(closed.asString()).isEqualTo(200);
        String token = closed.jsonPath().getString("conflict_token");

        Response overRest = given().contentType(ContentType.JSON)
            .header("If-Match", quoted(token))
            .body(Map.of("values", values("severity", "high")))
            .patch(path(item));
        assertThat(overRest.statusCode()).as(overRest.asString()).isEqualTo(409);
        assertThat(overRest.jsonPath().getString("reason")).isEqualTo("TRANSITION_REFUSED");

        Response overMcp = Mcp.call("worklist_update", Map.of(
            "address", item.jsonPath().getString("address"), "conflict_token", token,
            "fields", Map.of("values", values("severity", "high"))));
        assertThat(Mcp.reason(overMcp)).isEqualTo("TRANSITION_REFUSED");

        assertThat(acts(id)).as("neither refused write left an act").containsExactly("intake");
        assertThat(given().get(path(item)).jsonPath().getMap("fields.values"))
            .isEqualTo(values("severity", "low"));
    }

    // ====================================================================
    // An empty list is a value
    // ====================================================================

    @Test
    void an_empty_list_is_written_and_read_back_as_a_value_over_rest_and_mcp() {
        Response overRest = intake(values("severity", "low", "labels", List.of()));
        assertThat(overRest.jsonPath().getList("fields.values.labels"))
            .as("an empty list is a value, not a field left out").isEmpty();
        assertThat(overRest.jsonPath().getMap("fields.values")).containsKey("labels");

        Response overMcp = submittedOverMcp(ControlFields.DEFECT,
            values("severity", "low", "labels", List.of()));
        @SuppressWarnings("unchecked")
        Map<String, Object> written = (Map<String, Object>) fields(Mcp.answer(overMcp))
            .get("values");
        assertThat(written).containsEntry("labels", List.of());
    }

    // ====================================================================
    // A field of an enterprise type is refused at the write
    // ====================================================================

    /**
     * {@code define} refuses a field of the type record in the community
     * build; the version here was planted around it, so that what is measured
     * is the check of the write and not the check of the definition.
     */
    @Test
    void a_record_field_is_refused_at_the_write_over_rest_and_mcp() {
        Map<String, Object> written = values("blob", Map.of("part", "a part"));

        Response overRest = given().contentType(ContentType.JSON)
            .body(Map.of("title", "a record", "type", RECORDED, "values", written))
            .post(collection() + "?submit=true");
        assertThat(overRest.statusCode()).as(overRest.asString()).isEqualTo(400);
        assertThat(overRest.jsonPath().getString("reason")).isEqualTo("CONTRACT_FIELD_MISTYPED");
        assertThat(overRest.jsonPath().getList("data.offenders", String.class))
            .containsExactly("fields.values.blob");
        assertThat(overRest.asString()).as("the refusal carries no value")
            .doesNotContain("a part");

        Response overMcp = submittedOverMcp(RECORDED, written);
        assertThat(Mcp.reason(overMcp)).isEqualTo("CONTRACT_FIELD_MISTYPED");
        assertThat(overMcp.asString()).as("the refusal carries no value").doesNotContain("a part");
    }

    // ====================================================================
    // Mechanics
    // ====================================================================

    private static String collection() {
        return "/api/" + SLUG + "/" + Selector.ITEM;
    }

    private static String path(Response item) {
        String address = item.jsonPath().getString("address");
        return collection() + "/" + address.substring(address.lastIndexOf('/') + 1);
    }

    private static String quoted(String token) {
        return "\"" + token + "\"";
    }

    private static Response intake(Map<String, Object> values) {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an intake", "type", ControlFields.DEFECT, "values", values))
            .post(collection() + "?submit=true");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created;
    }

    /** A draft of the type with the values, created and submitted over MCP: the submit's answer. */
    private static Response submittedOverMcp(String type, Map<String, Object> values) {
        Map<String, Object> created = Mcp.answer(Mcp.call("worklist_create", Map.of(
            "scope", SLUG, "selector", Selector.ITEM,
            "fields", Map.of("title", "a draft", "type", type, "values", values))));
        return Mcp.call("worklist_submit", Map.of("address", created.get("address"),
            "conflict_token", created.get("conflict_token")));
    }

    /** The kinds of the item's acts in the order they were written. */
    private static List<String> acts(String itemId) throws SQLException {
        List<String> kinds = new ArrayList<>();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (var st = c.prepareStatement("SELECT kind FROM worklist.item_act "
                    + "WHERE item_id = ?::uuid ORDER BY id")) {
                st.setString(1, itemId);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        kinds.add(rs.getString(1));
                    }
                }
            }
            c.rollback();
        }
        return kinds;
    }

    /**
     * Declares the type {@code recorded}, defines a version with one text
     * field, plants a field {@code blob} of the type record into that draft
     * under the service's role, and puts the version in force.
     */
    private static void recordedInForce() throws SQLException {
        Response declared = ControlFields.declare(SLUG, RECORDED);
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);
        Response defined = ControlFields.define(SLUG, RECORDED, Map.of(
            "schema", List.of(ControlFields.field("note", "text", false, false, null)),
            "enumerations", List.of()));
        assertThat(defined.statusCode()).as(defined.asString()).isEqualTo(200);
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (var st = c.prepareStatement("""
                    INSERT INTO worklist.control_field
                        (tenant_id, scope_id, definition_version_id, name, type, many, required)
                    SELECT v.tenant_id, v.scope_id, v.id, 'blob', 'record', false, false
                      FROM worklist.type_schema_version v
                      JOIN worklist.item_type t ON t.id = v.item_type_id
                     WHERE v.scope_id = ? AND t.name = ? AND v.version = 1
                    """)) {
                st.setObject(1, SCOPE);
                st.setString(2, RECORDED);
                assertThat(st.executeUpdate()).as("the record field was planted").isEqualTo(1);
            }
            c.commit();
        }
        Response activated = ControlFields.activate(SLUG, RECORDED, 1);
        assertThat(activated.statusCode()).as(activated.asString()).isEqualTo(200);
    }

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return values;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fields(Map<String, Object> answer) {
        return (Map<String, Object>) answer.get("fields");
    }
}
