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
import ai.kumbuka.worklist.tenancy.StoreRows;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The community build answers with its defaults (DEC-0060/C11; REA-0026 D26):
 * where no profile enables an alternative, the type check, the read filter
 * and the additional store the service is handed are the three community
 * defaults, and no double of the test tree; and the community type check
 * refuses a field of the type record or versioned_ref at {@code define},
 * naming its entry by {@code fields.schema[<i>]}, and writes nothing. That it
 * refuses a value of either type at every write is held by case K10 of
 * {@code ControlFieldConformanceIT}.
 *
 * <p>The same check of the injected parts under the profile that enables the
 * doubles finds the doubles; that is its red state, observed on every build by
 * {@link ReplaceablePartsIT}.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class CommunityDefaultsIT {

    private static final String SLUG = "community-defaults";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf06");

    @Inject ControlFieldTypeCheck typeCheck;
    @Inject ControlFieldReadFilter readFilter;
    @Inject ControlFieldAdditionalStorage storage;
    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;

    @Test
    void the_parts_injected_are_the_three_community_defaults() {
        assertThat(List.of(ClientProxy.unwrap(typeCheck).getClass(),
                ClientProxy.unwrap(readFilter).getClass(),
                ClientProxy.unwrap(storage).getClass()))
            .as("the ordinary build carries the community defaults, and no double")
            .containsExactly(CommunityControlFieldTypeCheck.class,
                CommunityControlFieldReadFilter.class,
                CommunityControlFieldAdditionalStorage.class);
    }

    @Test
    void define_refuses_a_field_of_a_record_or_a_versioned_ref_naming_its_entry() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        selectors.open(SCOPE, Selector.ITEM);
        Response declared = ControlFields.declare(SLUG, "enterprise");
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);

        Map<String, Long> before = StoreRows.counts();
        for (String type : List.of("record", "versioned_ref")) {
            Response refused = ControlFields.define(SLUG, "enterprise", Map.of("schema", List.of(
                    ControlFields.field("plain", "text", false, false, null),
                    ControlFields.field("zz_enterprise_field", type, false, false, null)),
                "enumerations", List.of()));
            assertThat(refused.statusCode()).as("%s: %s", type, refused.asString())
                .isEqualTo(400);
            assertThat(refused.jsonPath().getString("reason")).as(type)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(refused.jsonPath().getList("data.offenders", String.class))
                .as("%s is named by the position of its entry", type)
                .containsExactly("fields.schema[1]");
            assertThat(refused.asString()).as("and not by the name sent")
                .doesNotContain("zz_enterprise_field");
        }
        assertThat(StoreRows.counts()).as("no refused define wrote anything").isEqualTo(before);

        Response defined = ControlFields.define(SLUG, "enterprise", Map.of("schema", List.of(
                ControlFields.field("plain", "text", false, false, null)),
            "enumerations", List.of()));
        assertThat(defined.statusCode())
            .as("RED STATE, observed: the same define without the enterprise field is taken: %s",
                defined.asString())
            .isEqualTo(200);
    }
}
