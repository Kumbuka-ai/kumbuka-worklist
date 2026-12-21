/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.contract;

import ai.kumbuka.worklist.contract.ControlFieldWire.Way;
import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.SelectorRegistry;
import ai.kumbuka.worklist.domain.VocabularyRegistry;
import ai.kumbuka.worklist.domain.WorkstreamService;
import ai.kumbuka.worklist.surface.ControlFields;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The round trip of a decimal through the control fields (REA-0019 S3;
 * REA-0026 D9; DEC-0060/C7, C12): 0.1, 0.2 and a decimal of 30 significant
 * digits, each written through REST and through MCP as a JSON number and read
 * back unchanged -- the literal written, in the answer of the act and in the
 * read of the item on both surfaces. Six cases, one per number and surface;
 * each case writes the number as a single value and as an element of a list.
 *
 * <p>Runs against a real PostgreSQL under the runtime role. The expectation
 * of each case is the literal it sends; nothing is read from the service to
 * form it.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class DecimalRoundTripIT {

    private static final String SLUG = "decimal-round-trip";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf04");
    private static final String AMOUNTS = "amounts";

    /** A decimal of 30 significant digits, the first 30 of pi. */
    private static final String THIRTY_DIGITS = "3.14159265358979323846264338327";

    /** Whether the type is declared and in force, once for the class. */
    private static boolean inForce;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    private final ControlFieldWire wire = new ControlFieldWire(SLUG);

    @BeforeEach
    void aScopeWithItsTypeInForce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
        vocabulary.declareStatus(SCOPE, "done", 2, false, false, true, true);
        workstreams.requireDefault(SCOPE);
        if (!inForce) {
            ControlFields.inForce(SLUG, AMOUNTS, Map.of("schema", List.of(
                    ControlFields.field("amount", "number", false, false, null),
                    ControlFields.field("amounts", "number", true, false, null)),
                "enumerations", List.of()));
            inForce = true;
        }
    }

    /** The three numbers of the acceptance, each written over each surface. */
    static Stream<Arguments> cases() {
        assertThat(THIRTY_DIGITS.replace(".", "")).as("30 significant digits").hasSize(30);
        List<Arguments> cases = new ArrayList<>();
        for (String number : List.of("0.1", "0.2", THIRTY_DIGITS)) {
            for (Way way : Way.values()) {
                cases.add(Arguments.of(number, way));
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0} over {1}")
    @MethodSource("cases")
    void a_decimal_written_is_read_back_unchanged(String number, Way written) {
        Response act = wire.act(written, AMOUNTS,
            "{\"amount\":" + number + ",\"amounts\":[" + number + "]}");
        String answered = ControlFieldWire.text(act);
        String address = ControlFieldWire.taken(written, act).path("address").asText();
        assertThat(ControlFieldWire.literal(answered, "amount"))
            .as("the answer of the act over %s carries %s as written", written, number)
            .isEqualTo(number);
        assertThat(ControlFieldWire.literal(answered, "amounts"))
            .isEqualTo("[" + number + "]");

        for (Way read : Way.values()) {
            String raw = wire.raw(read, address);
            assertThat(ControlFieldWire.literal(raw, "amount"))
                .as("%s written over %s, read over %s", number, written, read)
                .isEqualTo(number);
            assertThat(ControlFieldWire.literal(raw, "amounts"))
                .as("the list of %s written over %s, read over %s", number, written, read)
                .isEqualTo("[" + number + "]");
        }
    }
}
