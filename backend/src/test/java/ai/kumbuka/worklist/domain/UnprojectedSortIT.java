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
import io.quarkus.test.junit.TestProfile;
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
 * A sort by a field no version projects names the field (REA-0027 D5, D24,
 * D25; REA-0019 S3): with the type check of {@link UnprojectedListIT}, which
 * admits a field of a type the projection does not take, enabled by the test
 * profile alone (REA-0026 D26), a sort by such a field without {@code many}
 * is {@code SORT_UNDECLARED} naming {@code sort} and the field, as the sort
 * by a field marked many is.
 *
 * <p>Two item types are in force in the scope: {@code ledger} declares {@code
 * anchor} of the unprojected type, a text {@code mixed} and a text {@code
 * label}; {@code register} declares {@code mixed} of the unprojected type and
 * {@code pinned} of the unprojected type marked many. Every call runs against
 * the real database under the service's runtime role {@code kumbuka_worklist}
 * with its tenant bound and row level security forced, the item it lists
 * written through the calls; every expectation is a literal written here.
 *
 * <p>The probes: R1 a sort by {@code anchor} is refused naming {@code sort}
 * and {@code fields.anchor}, carrying no value sent beside it -- red before
 * the change, which named {@code sort} alone; R3 a sort by {@code mixed},
 * which one version declares as a text and another with the unprojected type,
 * names {@code sort} alone, and a sort by {@code pinned} names {@code sort}
 * and the field -- a regression probe, green before the change.
 */
@QuarkusTest
@TestProfile(UnprojectedListIT.UnprojectedAdmitted.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class UnprojectedSortIT {

    private static final String SLUG = "unprojected-sort";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf52");
    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);
    private static final String LEDGER = "ledger";
    private static final String REGISTER = "register";

    private static final String ANCHOR = "anchor";
    private static final String MIXED = "mixed";
    private static final String LABEL = "label";
    private static final String PINNED = "pinned";

    /** A value sent beside the sort, which no refusal may carry. */
    private static final String SENT = "zz-label-sent-8143";

    /** Whether the types are declared and in force, once for the class. */
    private static boolean inForce;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    @BeforeEach
    void aScopeWithTheTypesInForce() {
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
            Map<String, Object> ledger = new LinkedHashMap<>();
            ledger.put("schema", List.of(
                ControlFields.field(ANCHOR, "versioned_ref", false, false, null),
                ControlFields.field(MIXED, "text", false, false, null),
                ControlFields.field(LABEL, "text", false, false, null)));
            ledger.put("enumerations", List.of());
            ControlFields.inForce(SLUG, LEDGER, ledger);
            Map<String, Object> register = new LinkedHashMap<>();
            register.put("schema", List.of(
                ControlFields.field(MIXED, "versioned_ref", false, false, null),
                ControlFields.field(PINNED, "versioned_ref", true, false, null)));
            register.put("enumerations", List.of());
            ControlFields.inForce(SLUG, REGISTER, register);
            Response item = given().contentType(ContentType.JSON)
                .body(Map.of("title", "an intake", "type", LEDGER,
                    "values", Map.of(LABEL, SENT)))
                .post(collection() + "?submit=true");
            assertThat(item.statusCode()).as(item.asString()).isEqualTo(201);
            inForce = true;
        }
    }

    // =======================================================================
    // R1: a sort by a field no version projects
    // =======================================================================

    /**
     * A sort by {@code anchor}, beside a filter by {@code label} that matches
     * the one item, is {@code SORT_UNDECLARED} naming exactly {@code sort} and
     * {@code fields.anchor}, and the answer carries no value sent.
     */
    @Test
    void r1_a_sort_by_a_field_no_version_projects_names_sort_and_the_field()
            throws SQLException {
        assertThat(labels())
            .as("the item the filter matches is stored, so the filter reads before the sort")
            .containsExactly(SENT);
        Response sorted = given().queryParam("filter.fields." + LABEL, SENT)
            .queryParam("sort", "fields." + ANCHOR).get(collection());
        assertThat(sorted.statusCode()).as(sorted.asString()).isEqualTo(400);
        assertThat(sorted.jsonPath().getString("reason")).isEqualTo("SORT_UNDECLARED");
        assertThat(sorted.jsonPath().getList("data.offenders", String.class))
            .as("RED STATE expected before the change: the refusal names sort alone")
            .containsExactly("sort", "fields." + ANCHOR);
        assertThat(sorted.asString()).as("no value sent").doesNotContain(SENT);
    }

    // =======================================================================
    // R3: the other refusals of a sort stay (regression probe)
    // =======================================================================

    /**
     * A sort by {@code mixed}, projected by one version and not by the other,
     * names {@code sort} alone; a sort by {@code pinned}, marked many, names
     * {@code sort} and the field.
     */
    @Test
    void r3_a_partly_projected_field_names_sort_alone_and_a_many_field_names_it() {
        Map<String, List<String>> offenders = new LinkedHashMap<>();
        offenders.put("fields." + MIXED, List.of("sort"));
        offenders.put("fields." + PINNED, List.of("sort", "fields." + PINNED));
        offenders.forEach((sort, named) -> {
            Response refused = given().queryParam("sort", sort).get(collection());
            assertThat(refused.statusCode()).as("%s: %s", sort, refused.asString())
                .isEqualTo(400);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("SORT_UNDECLARED");
            assertThat(refused.jsonPath().getList("data.offenders", String.class))
                .as(sort).containsExactlyElementsOf(named);
        });
    }

    // -----------------------------------------------------------------------

    private static String collection() {
        return "/api/" + SLUG + "/" + Selector.ITEM;
    }

    /** The values of {@code label} the projection holds, as the runtime role reads them. */
    private static List<String> labels() throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            List<String> values = new ArrayList<>();
            try (var st = c.prepareStatement("SELECT text_value FROM worklist.item_field_value "
                    + "WHERE scope_id = ? AND field_name = ? ORDER BY text_value")) {
                st.setObject(1, SCOPE);
                st.setString(2, LABEL);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        values.add(rs.getString(1));
                    }
                }
            }
            c.rollback();
            return values;
        }
    }
}
