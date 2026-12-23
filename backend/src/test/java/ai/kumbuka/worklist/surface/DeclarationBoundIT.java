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
import ai.kumbuka.worklist.tenancy.StoreRows;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The bound of a declaration over the verb surface (REA-0019 D17): {@code
 * define} of a version with 1,001 entries in {@code fields.schema} is refused
 * over REST and over MCP as {@code INVALID_VALUE} at {@code fields.schema},
 * naming no value, and writes no row; a version of exactly 1,000 entries is
 * written, one control field per entry.
 *
 * <p>Against the real database under the runtime role, with the community
 * defaults of the three replaceable parts. Every expectation is a literal
 * written here or, for the rows, the count read before the call: the refused
 * calls are held to write nothing by the rows of every table {@link
 * StoreRows} counts, before and after them.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class DeclarationBoundIT {

    /** The name of the last entry, which no answer may carry. */
    private static final String SENT = "zz_sent_name_4417";

    private static final String TYPE = "folder";

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    private String slug;

    @BeforeEach
    void aScopeWithTheTypeDeclared() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        UUID id = UUID.randomUUID();
        slug = SurfaceFixture.publishScope("bound-" + id.toString().substring(0, 8), id,
            "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(id, view);
        }
        vocabulary.declareStatus(id, "open", 1, true, false, false, false);
        workstreams.requireDefault(id);
        Response declared = ControlFields.declare(slug, TYPE);
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);
    }

    @Test
    void a_declaration_of_1001_entries_is_refused_over_rest_and_mcp_and_writes_nothing() {
        Map<String, Object> version = version(1001);
        Map<String, Long> before = StoreRows.counts();

        Response overRest = ControlFields.define(slug, TYPE, version);
        assertThat(overRest.statusCode()).as(overRest.asString()).isEqualTo(422);
        assertThat(overRest.jsonPath().getString("reason")).isEqualTo("INVALID_VALUE");
        assertThat(overRest.jsonPath().getList("data.offenders", String.class))
            .containsExactly("fields.schema");
        assertThat(overRest.asString()).as("no name sent").doesNotContain(SENT);

        Response overMcp = Mcp.call("worklist_define",
            Map.of("scope", slug, "type", TYPE, "fields", version));
        assertThat(Mcp.reason(overMcp)).isEqualTo("INVALID_VALUE");
        assertThat(overMcp.jsonPath().getList("result.structuredContent.data.offenders",
            String.class)).containsExactly("fields.schema");
        assertThat(overMcp.asString()).as("no name sent over MCP").doesNotContain(SENT);

        Map<String, Long> after = StoreRows.counts();
        assertThat(after.get("type_schema_version")).as("no version")
            .isEqualTo(before.get("type_schema_version"));
        assertThat(after.get("control_field")).as("no control field")
            .isEqualTo(before.get("control_field"));
        assertThat(after).as("no row in any table").isEqualTo(before);
    }

    @Test
    void a_declaration_of_exactly_1000_entries_is_written() {
        Map<String, Long> before = StoreRows.counts();

        Response defined = ControlFields.define(slug, TYPE, version(1000));
        assertThat(defined.statusCode()).as(defined.asString()).isEqualTo(200);

        Map<String, Long> after = StoreRows.counts();
        assertThat(after.get("type_schema_version") - before.get("type_schema_version"))
            .as("one version").isEqualTo(1L);
        assertThat(after.get("control_field") - before.get("control_field"))
            .as("one control field per entry").isEqualTo(1000L);
    }

    /** A version of that many flat text fields, the last one named {@link #SENT}. */
    private static Map<String, Object> version(int entries) {
        List<Map<String, Object>> schema = new ArrayList<>();
        for (int i = 0; i < entries; i++) {
            schema.add(ControlFields.field(i == entries - 1 ? SENT : "f" + i, "text", false,
                false, null));
        }
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("schema", schema);
        version.put("enumerations", List.of());
        return version;
    }
}
