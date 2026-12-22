/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.surface.ControlFields;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.Db;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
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
 * The two projections of the values in force, {@code item_field_value} and
 * {@code item_field_member}, are the acts folded (REA-0026 D16; DEC-0056/C10;
 * REA-0019 S4): after two acts on one field the projection holds the value of
 * the second and the history read holds both, and both projections rebuilt from
 * the acts equal what the service projected, row for row, for every type of the
 * community part as a single value and as a list.
 *
 * <p>The rebuild is written here in SQL and shares no code with the service:
 * the value in force of a field of an item is the value the act with the
 * highest id of the item wrote for it, and its list in force the list that act
 * wrote; the members are the elements of that list, each at its place, with the
 * copies of the type, the number of the item and the name of the field. Every
 * statement reads as the runtime role {@code kumbuka_worklist} under its tenant
 * binding, with row level security forced, never as the owner of the schema.
 *
 * <p>The type {@code projected} declares one field of a single value and one
 * list of each type of the community part. Item P1 writes every field twice,
 * the second time with other values and an empty list of refs; P2 writes a few
 * once; P3 writes none.
 *
 * <p>RED STATE, planted on every build: a projected value moved by the runtime
 * role, which holds UPDATE on the projected columns, makes the rebuild differ
 * within that transaction, which is then rolled back; so does a member of a
 * list in force the runtime role deletes, the one change it may make to the
 * members. Before the history read,
 * the case of the two acts fails at the history.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ControlFieldProjectionIT {

    private static final String SLUG = "control-field-projection";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf15");
    private static final String TYPE = "projected";

    /** The types of the community part, in the order of DEC-0060/C1. */
    private static final List<String> TYPES = List.of("boolean", "number", "date", "text",
        "choice", "ref", "secret_ref");

    /** The items, by title, staged once for the class. */
    private static Map<String, String> addresses;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    @BeforeEach
    void threeItems() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
        workstreams.requireDefault(SCOPE);
        if (addresses != null) {
            return;
        }
        ControlFields.inForce(SLUG, TYPE, projected());
        Map<String, String> staged = new LinkedHashMap<>();
        staged.put("P1", intake("P1", first()));
        updated(staged.get("P1"), second());
        staged.put("P2", intake("P2", values("one_number", 7, "many_text", List.of("q"))));
        staged.put("P3", intake("P3", values()));
        addresses = staged;
    }

    @Test
    void after_two_acts_on_a_field_the_projection_holds_the_second_and_the_history_both() {
        String p1 = addresses.get("P1");
        Response read = given().get(path(p1));
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        Map<String, Object> answered = read.jsonPath().getMap("fields.values");
        assertThat(String.valueOf(answered.get("one_number"))).as("the value of the second act")
            .isEqualTo("2.5");
        assertThat(answered.get("many_text")).isEqualTo(List.of("c"));
        assertThat(answered.get("many_ref")).as("an empty list in force is an empty list")
            .isEqualTo(List.of());

        for (String type : TYPES) {
            for (String field : List.of("one_" + type, "many_" + type)) {
                Response history = given().queryParam("field", field).get(path(p1) + ":history");
                assertThat(history.statusCode()).as("%s: %s", field, history.asString())
                    .isEqualTo(200);
                assertThat(history.jsonPath().getList("objects.kind", String.class))
                    .as("%s: both acts, the intake first", field)
                    .containsExactly("intake", "update");
            }
        }
        assertThat(given().queryParam("field", "one_number").get(path(p1) + ":history")
                .jsonPath().getList("objects.value").stream().map(String::valueOf).toList())
            .as("the history of one field holds both values, oldest first")
            .containsExactly("1", "2.5");
    }

    @Test
    void both_projections_rebuilt_from_the_acts_equal_what_the_service_projected() throws Exception {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenant());
            for (String title : addresses.keySet()) {
                UUID item = itemId(c, title);
                assertThat(rebuiltValues(c, item)).as("the values of %s folded", title)
                    .isEqualTo(projectedValues(c, item));
                assertThat(rebuiltMembers(c, item)).as("the members of %s folded", title)
                    .isEqualTo(projectedMembers(c, item));
            }
            UUID p1 = itemId(c, "P1");
            assertThat(projectedValues(c, p1)).as("one value in force per single field of P1")
                .hasSize(TYPES.size());
            assertThat(projectedMembers(c, p1)).extracting(row -> row.split(" ")[0])
                .as("the members of the lists of the second act, none of the empty list of refs")
                .containsExactly("many_boolean", "many_number", "many_number", "many_date",
                    "many_text", "many_choice", "many_secret_ref");
            assertThat(projectedValues(c, itemId(c, "P3"))).as("no act wrote a value of P3")
                .isEmpty();
            c.rollback();
        }
    }

    @Test
    void a_projected_value_moved_in_the_store_makes_the_rebuild_differ() throws Exception {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenant());
            UUID p1 = itemId(c, "P1");
            assertThat(rebuiltValues(c, p1)).isEqualTo(projectedValues(c, p1));
            try (PreparedStatement moved = c.prepareStatement("UPDATE worklist.item_field_value "
                    + "SET number_value = 99 WHERE item_id = ? AND field_name = 'one_number'")) {
                moved.setObject(1, p1);
                assertThat(moved.executeUpdate()).isEqualTo(1);
            }
            assertThat(rebuiltValues(c, p1))
                .as("RED STATE, planted: a value no act wrote is a difference")
                .isNotEqualTo(projectedValues(c, p1));
            c.rollback();
            assertThat(rebuiltValues(c, p1)).as("and rolled back, none")
                .isEqualTo(projectedValues(c, p1));
            c.rollback();
        }
    }

    @Test
    void a_member_taken_out_of_the_store_makes_the_rebuild_of_the_members_differ()
            throws Exception {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenant());
            UUID p1 = itemId(c, "P1");
            assertThat(rebuiltMembers(c, p1)).isEqualTo(projectedMembers(c, p1));
            // The runtime role holds no UPDATE on the members, only INSERT and
            // DELETE: the drift it can make is a member missing.
            try (PreparedStatement taken = c.prepareStatement("DELETE FROM "
                    + "worklist.item_field_member WHERE item_id = ? "
                    + "AND field_name = 'many_number' AND ordinal = (SELECT min(ordinal) "
                    + "FROM worklist.item_field_member WHERE item_id = ? "
                    + "AND field_name = 'many_number')")) {
                taken.setObject(1, p1);
                taken.setObject(2, p1);
                assertThat(taken.executeUpdate()).isEqualTo(1);
            }
            assertThat(rebuiltMembers(c, p1))
                .as("RED STATE, planted: a member the list in force holds and the store lacks "
                    + "is a difference")
                .isNotEqualTo(projectedMembers(c, p1));
            c.rollback();
            assertThat(rebuiltMembers(c, p1)).as("and rolled back, none")
                .isEqualTo(projectedMembers(c, p1));
            c.rollback();
        }
    }

    // -----------------------------------------------------------------------
    // The projections, and their rebuild
    // -----------------------------------------------------------------------

    /** The one value column of a row, as text, a number without trailing zeros. */
    private static final String VALUE = "coalesce(x.boolean_value::text, "
        + "trim_scale(x.number_value)::text, x.date_value::text, x.text_value, "
        + "x.choice_value_id::text)";

    /** The rows of item_field_value of the item, as {@code name value / copies}. */
    private static List<String> projectedValues(Connection c, UUID item) throws SQLException {
        return lines(c, "SELECT x.field_name AS name, " + VALUE + " AS value, x.field_value_id, "
            + "x.act_id, x.control_field_id, x.item_type_id, x.item_number, x.choice_ordinal "
            + "FROM worklist.item_field_value x WHERE x.item_id = ? "
            + "ORDER BY x.control_field_id", item);
    }

    /**
     * The values in force rebuilt from the acts: per field not marked many, the
     * value of the act with the highest id that wrote one, with the copies.
     */
    private static List<String> rebuiltValues(Connection c, UUID item) throws SQLException {
        return lines(c, "SELECT DISTINCT ON (x.control_field_id) f.name AS name, " + VALUE
            + " AS value, x.id AS field_value_id, a.id AS act_id, x.control_field_id, "
            + "i.item_type_id, i.number AS item_number, ev.ordinal AS choice_ordinal "
            + "FROM worklist.field_value x JOIN worklist.item_act a ON a.id = x.act_id "
            + "JOIN worklist.item i ON i.id = a.item_id "
            + "JOIN worklist.control_field f ON f.id = x.control_field_id "
            + "LEFT JOIN worklist.enumeration_value ev ON ev.id = x.choice_value_id "
            + "WHERE a.item_id = ? ORDER BY x.control_field_id, a.id DESC", item);
    }

    /** The rows of item_field_member of the item, by field and place. */
    private static List<String> projectedMembers(Connection c, UUID item) throws SQLException {
        return lines(c, "SELECT x.field_name AS name, x.ordinal, x.value_type, " + VALUE
            + " AS value, x.field_list_id, x.control_field_id, x.item_type_id, x.item_number "
            + "FROM worklist.item_field_member x WHERE x.item_id = ? "
            + "ORDER BY x.control_field_id, x.ordinal", item);
    }

    /**
     * The members rebuilt from the acts: per field marked many, the elements of
     * the list the act with the highest id wrote for it, with the copies.
     */
    private static List<String> rebuiltMembers(Connection c, UUID item) throws SQLException {
        return lines(c, "WITH in_force AS (SELECT DISTINCT ON (l.control_field_id) l.id, "
            + "l.control_field_id FROM worklist.item_field_list l "
            + "JOIN worklist.item_act a ON a.id = l.act_id WHERE a.item_id = ? "
            + "ORDER BY l.control_field_id, a.id DESC) "
            + "SELECT f.name AS name, x.ordinal, x.value_type, " + VALUE + " AS value, "
            + "x.field_list_id, x.control_field_id, i.item_type_id, i.number AS item_number "
            + "FROM in_force l JOIN worklist.item_field_list_element x ON x.field_list_id = l.id "
            + "JOIN worklist.control_field f ON f.id = l.control_field_id "
            + "JOIN worklist.item i ON i.id = ? "
            + "WHERE x.parent_element_id IS NULL ORDER BY x.control_field_id, x.ordinal",
            item, item);
    }

    /** Every row of a statement, its columns joined by a blank, in its order. */
    private static List<String> lines(Connection c, String sql, Object... parameters)
            throws SQLException {
        List<String> lines = new ArrayList<>();
        try (PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                s.setObject(i + 1, parameters[i]);
            }
            try (ResultSet rs = s.executeQuery()) {
                int columns = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    List<String> line = new ArrayList<>();
                    for (int column = 1; column <= columns; column++) {
                        line.add(String.valueOf(rs.getObject(column)));
                    }
                    lines.add(String.join(" ", line));
                }
            }
        }
        return lines;
    }

    private static UUID itemId(Connection c, String title) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                "SELECT id FROM worklist.item WHERE scope_id = ? AND title = ?")) {
            s.setObject(1, SCOPE);
            s.setString(2, title);
            try (ResultSet rs = s.executeQuery()) {
                assertThat(rs.next()).as("the item %s, read as the runtime role", title).isTrue();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static UUID tenant() {
        return UUID.fromString(ConfigProvider.getConfig()
            .getValue("worklist.tenant-id", String.class));
    }

    // -----------------------------------------------------------------------
    // The type and the acts
    // -----------------------------------------------------------------------

    private static Map<String, Object> projected() {
        List<Map<String, Object>> schema = new ArrayList<>();
        for (String type : TYPES) {
            String enumeration = "choice".equals(type) ? "level" : null;
            schema.add(ControlFields.field("one_" + type, type, false, false, enumeration));
            schema.add(ControlFields.field("many_" + type, type, true, false, enumeration));
        }
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("schema", schema);
        version.put("enumerations", List.of(Map.of("name", "level",
            "values", List.of("low", "mid", "high"))));
        return version;
    }

    /** The values of the intake of P1: every field. */
    private static Map<String, Object> first() {
        return values("one_boolean", true, "one_number", 1, "one_date", "2026-01-01",
            "one_text", "a", "one_choice", "low", "one_ref", "document://acme/1",
            "one_secret_ref", "vault:one",
            "many_boolean", List.of(true), "many_number", List.of(1),
            "many_date", List.of("2026-01-01"), "many_text", List.of("a", "b"),
            "many_choice", List.of("low"), "many_ref", List.of("document://acme/1"),
            "many_secret_ref", List.of("vault:one"));
    }

    /** The values of the update of P1: every field again, other values. */
    private static Map<String, Object> second() {
        return values("one_boolean", false, "one_number", 2.5, "one_date", "2026-02-02",
            "one_text", "b", "one_choice", "high", "one_ref", "document://acme/2",
            "one_secret_ref", "vault:two",
            "many_boolean", List.of(false), "many_number", List.of(2, 3),
            "many_date", List.of("2026-02-02"), "many_text", List.of("c"),
            "many_choice", List.of("mid"), "many_ref", List.of(),
            "many_secret_ref", List.of("vault:two"));
    }

    private static String intake(String title, Map<String, Object> values) {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", title, "type", TYPE, "values", values))
            .post("/api/" + SLUG + "/" + Selector.ITEM + "?submit=true");
        assertThat(created.statusCode()).as("%s: %s", title, created.asString()).isEqualTo(201);
        return created.jsonPath().getString("address");
    }

    private static void updated(String address, Map<String, Object> values) {
        String token = given().get(path(address)).jsonPath().getString("conflict_token");
        Response updated = given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + token + "\"")
            .body(Map.of("values", values))
            .patch(path(address));
        assertThat(updated.statusCode()).as(updated.asString()).isEqualTo(200);
    }

    private static String path(String address) {
        return "/api/" + SLUG + "/" + Selector.ITEM + "/"
            + address.substring(address.lastIndexOf('/') + 1);
    }

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return values;
    }
}
