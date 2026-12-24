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
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The type check of {@code define} is told the scope and the name of the type
 * beside the version (REA-0019 D19), and, for a name the scope declares no
 * type of, a refusal of the check still comes before {@code
 * ITEM_TYPE_UNKNOWN}.
 *
 * <p>The double {@link ScopedTypeCheck} overrides the form of the check told
 * the type and fails the form that takes the version alone. Runs against a
 * real PostgreSQL under the runtime role with the tenant bound, through the
 * REST surface for the scope the call addresses and through the service for
 * the order of the refusals. The red state is the core without that form: the
 * double does not compile.
 */
@QuarkusTest
@TestProfile(DefinitionScopeIT.Scoped.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class DefinitionScopeIT {

    private static final String SLUG = "definition-scope";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf61");
    private static final String TYPE = "scoped";
    private static final String UNDECLARED = "never-declared";

    /** The profile that enables the double told the type in place of the community default. */
    public static class Scoped implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(ScopedTypeCheck.class);
        }
    }

    /** Whether the type is declared, once for the class. */
    private static boolean declared;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject ItemTypeService types;
    @Inject ScopedTypeCheck check;

    @BeforeEach
    void aScopeWithTheTypeDeclared() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        selectors.open(SCOPE, Selector.ITEM);
        if (!declared) {
            Response type = ControlFields.declare(SLUG, TYPE);
            assertThat(type.statusCode()).as(type.asString()).isEqualTo(200);
            declared = true;
        }
        check.reset();
    }

    @Test
    void define_tells_the_check_the_scope_the_call_addresses_and_the_type_it_names() {
        Response defined = ControlFields.define(SLUG, TYPE, version());
        assertThat(defined.statusCode()).as(defined.asString()).isEqualTo(200);

        assertThat(check.told())
            .as("the check was asked once, told the technical identity of the scope and the "
                + "name of the type")
            .containsExactly(new DefinedType(SCOPE, TYPE));
    }

    @Test
    void a_refusal_of_the_check_comes_before_item_type_unknown_and_writes_nothing() {
        check.arm(new DefinitionRefusal(FieldRefusal.Code.CONTRACT_FIELD_MISTYPED, 0));
        Map<String, Long> before = StoreRows.counts();

        assertThatThrownBy(() -> types.define(SCOPE, UNDECLARED, version(), Set.of(),
                Acting.managingSchemas()))
            .as("define of an undeclared type is refused by the refusal of the check, as before")
            .isInstanceOfSatisfying(WorklistException.class, refused -> {
                assertThat(refused.reason())
                    .isEqualTo(WorklistException.Reason.CONTRACT_FIELD_MISTYPED);
                assertThat(refused.offenders()).containsExactly("fields.schema[0]");
            });
        assertThat(check.told()).as("the check was told the name the scope does not declare")
            .containsExactly(new DefinedType(SCOPE, UNDECLARED));
        assertThat(StoreRows.counts()).as("and nothing was written").isEqualTo(before);
    }

    @Test
    void without_a_refusal_of_the_check_an_undeclared_type_is_item_type_unknown() {
        Map<String, Long> before = StoreRows.counts();

        assertThatThrownBy(() -> types.define(SCOPE, UNDECLARED, version(), Set.of(),
                Acting.managingSchemas()))
            .as("define of an undeclared type is refused as unknown")
            .isInstanceOfSatisfying(WorklistException.class, refused ->
                assertThat(refused.reason())
                    .isEqualTo(WorklistException.Reason.ITEM_TYPE_UNKNOWN));
        assertThat(check.told()).containsExactly(new DefinedType(SCOPE, UNDECLARED));
        assertThat(StoreRows.counts()).as("and nothing was written").isEqualTo(before);
    }

    private static Map<String, Object> version() {
        return Schemas.version(Schemas.optional("note", "text"));
    }
}
