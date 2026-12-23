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
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The core projects the list of a field only where its type is one it
 * projects (REA-0027 D5, D24, D25; REA-0019 S3): with a type check that
 * admits a field of a type the store carries in the elements of a list and
 * not in the projection of the lists in force, enabled by the test profile
 * alone (REA-0026 D26), such a field marked many ({@code pinned}) is written
 * and read as a list and keeps no row in {@code item_field_member}, while a
 * text marked many on the same item ({@code tags}) stays projected.
 *
 * <p>Every row is read as the store holds it, against the real database under
 * the service's runtime role {@code kumbuka_worklist} with its tenant bound
 * and row level security forced; every expectation is a literal written here.
 *
 * <p>The probes: R1 an intake with two values of {@code pinned} is accepted,
 * the read of the item and {@code history} answer the two values in their
 * order, the list holds two elements and the projection none, and an update
 * that replaces the list leaves none either; R2 a filter and a sort by {@code
 * pinned} are refused as a filter and a sort by a field without a projection
 * are, naming no value sent -- a regression probe, green before the change.
 */
@QuarkusTest
@TestProfile(UnprojectedListIT.UnprojectedAdmitted.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class UnprojectedListIT {

    /** The profile that enables the type check admitting the unprojected type. */
    public static class UnprojectedAdmitted implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(UnprojectedTypeCheck.class);
        }
    }

    private static final String SLUG = "unprojected-list";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf51");
    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);
    private static final String TYPE = "pinboard";

    private static final String PINNED = "pinned";
    private static final String TAGS = "tags";

    private static final String FIRST = "zz-pinned-first-6627";
    private static final String SECOND = "zz-pinned-second-6627";
    private static final String THIRD = "zz-pinned-third-6627";

    /** Whether the type is declared and in force, once for the class. */
    private static boolean inForce;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    @BeforeEach
    void aScopeWithTheTypeInForce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
        vocabulary.declareStatus(SCOPE, "done", 2, false, false, true, true);
        workstreams.requireDefault(SCOPE);
        if (!inForce) {
            Map<String, Object> version = new LinkedHashMap<>();
            version.put("schema", List.of(
                ControlFields.field(PINNED, "versioned_ref", true, false, null),
                ControlFields.field(TAGS, "text", true, false, null)));
            version.put("enumerations", List.of());
            ControlFields.inForce(SLUG, TYPE, version);
            inForce = true;
        }
    }

    // =======================================================================
    // R1: the list of a field of an unprojected type
    // =======================================================================

    /**
     * An intake with two values of {@code pinned} is accepted; the read of
     * the item and {@code history} answer them in their order; the list of
     * the act holds two elements, the projection no row of {@code pinned} and
     * the two rows of {@code tags}. An update that replaces the list of
     * {@code pinned} writes its list and still leaves no row in the
     * projection.
     */
    @Test
    void r1_a_list_of_an_unprojected_type_is_written_and_read_and_keeps_no_projection()
            throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(PINNED, List.of(FIRST, SECOND));
        values.put(TAGS, List.of("x", "y"));
        Response item = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an intake", "type", TYPE, "values", values))
            .post(collection() + "?submit=true");
        assertThat(item.statusCode())
            .as("RED STATE expected before the change: the core projects the list of a type "
                + "the projection does not take, and the store refuses the act: %s",
                item.asString())
            .isEqualTo(201);
        String id = item.jsonPath().getString("fields.id");

        Response read = given().get(path(item));
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        assertThat(read.jsonPath().getList("fields.values." + PINNED))
            .as("the read answers the two values in their order")
            .containsExactly(FIRST, SECOND);
        assertThat(read.jsonPath().getList("fields.values." + TAGS))
            .containsExactly("x", "y");

        Response history = given().queryParam("field", PINNED).get(path(item) + ":history");
        assertThat(history.statusCode()).as(history.asString()).isEqualTo(200);
        assertThat(history.jsonPath().getList("objects.value"))
            .as("history answers the list the act wrote")
            .containsExactly(List.of(FIRST, SECOND));

        List<String> acts = rows("SELECT id FROM worklist.item_act WHERE item_id = ?::uuid "
            + "ORDER BY id", id);
        assertThat(acts).as("the intake is one act").hasSize(1);
        assertThat(elements(acts.get(0)))
            .as("the list of each field holds its elements, at the top, in their order")
            .containsExactly(
                "pinned 0 versioned_ref " + FIRST,
                "pinned 1 versioned_ref " + SECOND,
                "tags 0 text x",
                "tags 1 text y");
        assertThat(members(id))
            .as("the projection holds no row of pinned and the two rows of tags")
            .containsExactly("tags 0 text x", "tags 1 text y");

        String token = read.jsonPath().getString("conflict_token");
        Response updated = given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + token + "\"")
            .body(Map.of("values", Map.of(PINNED, List.of(THIRD))))
            .patch(path(item));
        assertThat(updated.statusCode()).as(updated.asString()).isEqualTo(200);
        assertThat(updated.jsonPath().getList("fields.values." + PINNED))
            .as("the update answers the list it wrote")
            .containsExactly(THIRD);
        assertThat(rows("SELECT id FROM worklist.item_act WHERE item_id = ?::uuid ORDER BY id",
            id)).as("the update is a second act").hasSize(2);
        assertThat(members(id))
            .as("after the update the projection still holds no row of pinned")
            .containsExactly("tags 0 text x", "tags 1 text y");
    }

    // =======================================================================
    // R2: a filter and a sort by it (regression probe)
    // =======================================================================

    /**
     * A filter by {@code pinned} is {@code ARGUMENT_INVALID} naming {@code
     * filter.fields.pinned}, a sort by it {@code SORT_UNDECLARED} naming
     * {@code sort} and the field it marks many; neither answer carries the
     * value sent.
     */
    @Test
    void r2_a_filter_and_a_sort_by_an_unprojected_field_are_refused_without_the_value() {
        Response filtered = given().queryParam("filter.fields." + PINNED, FIRST)
            .get(collection());
        assertThat(filtered.statusCode()).as(filtered.asString()).isEqualTo(400);
        assertThat(filtered.jsonPath().getString("reason")).isEqualTo("ARGUMENT_INVALID");
        assertThat(filtered.jsonPath().getList("data.offenders", String.class))
            .containsExactly("filter.fields." + PINNED);
        assertThat(filtered.asString()).as("no value sent").doesNotContain(FIRST);

        Response sorted = given().queryParam("sort", "fields." + PINNED).get(collection());
        assertThat(sorted.statusCode()).as(sorted.asString()).isEqualTo(400);
        assertThat(sorted.jsonPath().getString("reason")).isEqualTo("SORT_UNDECLARED");
        assertThat(sorted.jsonPath().getList("data.offenders", String.class))
            .containsExactly("sort", "fields." + PINNED);
    }

    // -----------------------------------------------------------------------

    private static String collection() {
        return "/api/" + SLUG + "/" + Selector.ITEM;
    }

    private static String path(Response item) {
        String address = item.jsonPath().getString("address");
        return collection() + "/" + address.substring(address.lastIndexOf('/') + 1);
    }

    /** The elements of the lists of an act as lines: field ordinal type value. */
    private static List<String> elements(String act) throws SQLException {
        return rows("SELECT f.name, e.ordinal, e.value_type, e.text_value "
            + "FROM worklist.item_field_list_element e "
            + "JOIN worklist.item_field_list l ON l.id = e.field_list_id "
            + "JOIN worklist.control_field f ON f.id = l.control_field_id "
            + "WHERE l.act_id = ? AND e.parent_element_id IS NULL ORDER BY l.id, e.ordinal",
            Long.parseLong(act));
    }

    /** The rows of the projection of the lists in force of an item: field ordinal type value. */
    private static List<String> members(String itemId) throws SQLException {
        return rows("SELECT field_name, ordinal, value_type, text_value "
            + "FROM worklist.item_field_member WHERE item_id = ?::uuid "
            + "ORDER BY field_name, ordinal", itemId);
    }

    /** The rows of a query as the runtime role reads them with the tenant bound, as lines. */
    private static List<String> rows(String sql, Object... parameters) throws SQLException {
        List<String> lines = new ArrayList<>();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (var st = c.prepareStatement(sql)) {
                for (int i = 0; i < parameters.length; i++) {
                    st.setObject(i + 1, parameters[i]);
                }
                try (ResultSet rs = st.executeQuery()) {
                    int columns = rs.getMetaData().getColumnCount();
                    while (rs.next()) {
                        List<String> line = new ArrayList<>();
                        for (int i = 1; i <= columns; i++) {
                            line.add(orDash(rs.getString(i)));
                        }
                        lines.add(String.join(" ", line));
                    }
                }
            }
            c.rollback();
        }
        return lines;
    }

    private static String orDash(@Nullable String value) {
        return value == null ? "-" : value;
    }
}
