/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.contract;

import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.SelectorRegistry;
import ai.kumbuka.worklist.surface.Mcp;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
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
 * What this service holds at the entrance of its surface beyond the check order
 * the conformance kit probes (wire.CheckOrderConformanceProbe,
 * isolation.PermissionBeforeLockProbe): the names no scope may carry (C3.2),
 * which are the literal paths of this service, and the verbs it names in
 * {@code data.accepts} where a route does not carry a method.
 *
 * <p>A scope named like a literal path -- {@code declaration}, {@code whoami}
 * -- would make an address and a literal route the same text; every call under
 * such a name is refused with {@code ADDRESS_MALFORMED} before any route is
 * chosen, while the literal path itself still answers.
 *
 * <p>RED STATE, observed 2026-10-29 against the tree before the reserved names
 * were refused ({@code 34e4390}): a create below {@code /api/declaration}
 * answered 404 where {@code ADDRESS_MALFORMED} 400 belongs.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ReservedScopeNameIT {

    private static final UUID SCOPE_ID = UUID.fromString(SubstrateDatabaseResource.SCOPE_ID);

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;

    @BeforeEach
    void stage() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        selectors.open(SCOPE_ID, Selector.ITEM);
    }

    @Test
    void a_scope_named_like_a_literal_path_is_refused_before_the_route() {
        for (String reserved : List.of("declaration", "whoami")) {
            String collection = "/api/" + reserved + "/" + Selector.ITEM;
            Map<String, Response> refused = new LinkedHashMap<>();
            refused.put("create", given().contentType(ContentType.JSON)
                .body(Map.of("title", "t")).post(collection));
            refused.put("read", given().get(collection + "/1"));
            refused.put("a verb not carried", given().post(collection + "/1:invented"));
            refused.put("a method not carried", given().put(collection + "/1"));
            refused.put("a trailing slash", given().get("/api/" + reserved + "/"));
            refused.forEach((what, answer) -> {
                assertThat(answer.statusCode()).as("%s under %s: %s", what, reserved,
                    answer.asString()).isEqualTo(400);
                assertThat(answer.jsonPath().getString("reason")).as("%s under %s", what, reserved)
                    .isEqualTo("ADDRESS_MALFORMED");
                assertThat(answer.jsonPath().getMap("$")).as("%s under %s: no data", what,
                    reserved).doesNotContainKey("data");
            });
            Response literal = given().get("/api/" + reserved);
            assertThat(literal.statusCode()).as("/api/%s itself: %s", reserved, literal.asString())
                .isEqualTo(200);
            assertThat(Mcp.reason(Mcp.call("worklist_read", Map.of("address",
                    "worklist://" + reserved + "/" + Selector.ITEM + "/1"))))
                .as("and the address grammar refuses it on MCP").isEqualTo("ADDRESS_MALFORMED");
        }
    }

    /**
     * The verbs this service names in {@code data.accepts} where a route does
     * not carry a method (C3.3, C8.3): at an object the transitions of an item
     * and none of the verbs that left the scheme with its target cut; at a
     * collection create and query. The envelope itself and the {@code Allow}
     * header are the kit's (wire.CheckOrderConformanceProbe).
     */
    @Test
    void a_method_not_carried_names_the_verbs_of_this_scheme() {
        Response put = given().contentType(ContentType.JSON).body(Map.of())
            .put(SurfaceFixture.item(Selector.ITEM, 1));
        assertThat(put.statusCode()).as(put.asString()).isEqualTo(405);
        assertThat(put.jsonPath().getList("data.accepts", String.class))
            .as("the verbs carried at an object, the transitions of an item among them")
            .contains("read", "update", "close", "submit", "discard", "start", "return")
            .doesNotContain("claim", "release", "accept", "withdraw");

        Response delete = given().delete(SurfaceFixture.collection(Selector.ITEM));
        assertThat(delete.statusCode()).as(delete.asString()).isEqualTo(405);
        assertThat(delete.jsonPath().getList("data.accepts", String.class))
            .as("the verbs carried at a collection").contains("create", "query");
    }
}
