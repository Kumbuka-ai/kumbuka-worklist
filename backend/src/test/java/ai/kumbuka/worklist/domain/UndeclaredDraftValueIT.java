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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The question about a value of a draft no field in force declares is told
 * the scope of the draft and, where it has one, its item type (REA-0019 D19):
 * the technical identity of the type for a draft of a type, the empty
 * optional for a draft without one.
 *
 * <p>The filter is {@link TypedUndeclaredFilter}, which overrides the form
 * told the scope and the type and fails the other. Runs against a real
 * PostgreSQL under the runtime role with the tenant bound, through the REST
 * surface; the identity of the type is read from the store under the runtime
 * role. The red state is the core without that form: the double does not
 * compile.
 */
@QuarkusTest
@TestProfile(UndeclaredDraftValueIT.Typed.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class UndeclaredDraftValueIT {

    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);
    private static final String SLUG = "undeclared-draft";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf81");
    private static final String TYPE = "drafted";

    /** The profile that enables the filter told the scope and the type. */
    public static class Typed implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(TypedUndeclaredFilter.class);
        }
    }

    /** Whether the type is in force, once for the class. */
    private static boolean inForce;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;
    @Inject TypedUndeclaredFilter filter;

    @BeforeEach
    void aScopeWithTheTypeInForce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        if (!inForce) {
            // name, rank, actionable, in_progress, closed, successful
            vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
            vocabulary.declareStatus(SCOPE, "done", 2, false, false, true, true);
            workstreams.requireDefault(SCOPE);
            ControlFields.inForce(SLUG, TYPE, Schemas.version(Schemas.optional("size", "number")));
            inForce = true;
        }
        filter.reset();
    }

    @Test
    void a_draft_of_a_type_tells_the_filter_its_scope_and_the_identity_of_its_type()
            throws SQLException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "a draft of a type");
        body.put("type", TYPE);
        body.put("values", Map.of("size", 1, "stray", "s"));
        Response draft = draft(body);
        filter.reset();

        Response read = given().get(path(draft));
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);

        assertThat(filter.asked())
            .as("the value no field in force declares, told the scope and the type")
            .containsExactly(new TypedUndeclaredFilter.Asked(SCOPE, Optional.of(typeId()),
                "stray"));
        assertThat(read.jsonPath().getString("fields.values.stray"))
            .as("and answered as the filter answered it").isEqualTo("s");
    }

    @Test
    void a_draft_without_a_type_tells_the_filter_its_scope_and_an_empty_type() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "a draft without a type");
        body.put("values", Map.of("loose", "l"));
        Response draft = draft(body);
        filter.reset();

        Response read = given().get(path(draft));
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);

        assertThat(filter.asked())
            .as("the value of a draft without a type, told the scope and no type")
            .containsExactly(new TypedUndeclaredFilter.Asked(SCOPE, Optional.empty(), "loose"));
    }

    /** The identity of the type, as the runtime role reads it from the store. */
    private static long typeId() throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement(
                    "SELECT id FROM worklist.item_type WHERE scope_id = ? AND name = ?")) {
                st.setObject(1, SCOPE);
                st.setString(2, TYPE);
                try (ResultSet rs = st.executeQuery()) {
                    assertThat(rs.next()).as("the type is declared").isTrue();
                    long id = rs.getLong(1);
                    c.rollback();
                    return id;
                }
            }
        }
    }

    private static Response draft(Map<String, Object> body) {
        Response created = given().contentType(ContentType.JSON).body(body)
            .post("/api/" + SLUG + "/" + Selector.ITEM);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created;
    }

    private static String path(Response item) {
        String address = item.jsonPath().getString("address");
        return "/api/" + SLUG + "/" + Selector.ITEM + "/"
            + address.substring(address.lastIndexOf('/') + 1);
    }
}
