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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The community build keeps refusing records (REA-0027 D7, D22; ADR-0018/C5,
 * C12; DEC-0056/C21): {@code define} of a field of the type record, of the
 * type versioned_ref, and of a field carrying {@code parent} is refused over
 * REST and over MCP as {@code CONTRACT_FIELD_MISTYPED} at the entry, by its
 * position, naming no name the caller sent, and writes nothing. A {@code
 * parent} that names no earlier entry is a refusal of the form, at its path,
 * in every build.
 *
 * <p>Against the real database under the runtime role, with the community
 * defaults of the three replaceable parts; every expectation is a literal
 * written here, and a refused call is held to write nothing by the rows of
 * every table of the schema, counted before and after it.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class CommunityRecordRefusalIT {

    /** A name the caller sends, which no answer may carry. */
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
        slug = SurfaceFixture.publishScope("records-" + id.toString().substring(0, 8), id,
            "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(id, view);
        }
        vocabulary.declareStatus(id, "open", 1, true, false, false, false);
        workstreams.requireDefault(id);
        Response declared = ControlFields.declare(slug, TYPE);
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);
    }

    /**
     * A record, a versioned_ref and a field with a parent are each refused as
     * mistyped at their entry, over REST and over MCP, and nothing is written.
     */
    @Test
    void r5_the_community_build_refuses_a_record_a_versioned_ref_and_a_parent() {
        Map<String, Map<String, Object>> refused = new LinkedHashMap<>();
        refused.put("record", entry(SENT, "record", null));
        refused.put("versioned_ref", entry(SENT, "versioned_ref", null));
        refused.put("parent", entry(SENT, "text", 0));

        Map<String, Long> before = StoreRows.counts();
        refused.forEach((what, entry) -> {
            Map<String, Object> version = Map.of("schema",
                List.of(entry("holder", "text", null), entry), "enumerations", List.of());

            Response overRest = ControlFields.define(slug, TYPE, version);
            assertThat(overRest.statusCode()).as("%s over REST: %s", what, overRest.asString())
                .isEqualTo(400);
            assertThat(overRest.jsonPath().getString("reason"))
                .as("RED STATE expected for parent before the core step: the community build "
                    + "answers it as an undeclared member. %s over REST", what)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(overRest.jsonPath().getList("data.offenders", String.class))
                .as("%s: the entry by its position", what).containsExactly("fields.schema[1]");
            assertThat(overRest.asString()).as("%s: no name sent", what).doesNotContain(SENT);

            Response overMcp = Mcp.call("worklist_define",
                Map.of("scope", slug, "type", TYPE, "fields", version));
            assertThat(Mcp.reason(overMcp)).as("%s over MCP", what)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(overMcp.jsonPath().getList("result.structuredContent.data.offenders",
                    String.class))
                .as("%s over MCP: the entry by its position", what)
                .containsExactly("fields.schema[1]");
            assertThat(overMcp.asString()).as("%s over MCP: no name sent", what)
                .doesNotContain(SENT);
        });
        assertThat(StoreRows.counts()).as("no refused define wrote anything").isEqualTo(before);
    }

    /**
     * A parent that is no position of an earlier entry is refused by the form
     * of the version at {@code fields.schema[<i>].parent}, a path the
     * declaration carries, and nothing is written.
     */
    @Test
    void k1_a_parent_that_names_no_earlier_entry_is_argument_invalid_at_its_path() {
        Map<String, Long> before = StoreRows.counts();
        for (Object parent : List.of(1, 2, -1, "0", 0.5, true)) {
            Map<String, Object> version = Map.of("schema",
                List.of(entry("holder", "text", null), entry(SENT, "text", parent)),
                "enumerations", List.of());

            Response overRest = ControlFields.define(slug, TYPE, version);
            assertThat(overRest.statusCode()).as("parent %s over REST: %s", parent,
                overRest.asString()).isEqualTo(400);
            assertThat(overRest.jsonPath().getString("reason"))
                .as("RED STATE expected before the core step: parent is an undeclared member "
                    + "of the entry. parent %s", parent)
                .isEqualTo("ARGUMENT_INVALID");
            assertThat(overRest.jsonPath().getList("data.offenders", String.class))
                .containsExactly("fields.schema[1].parent");
            assertThat(overRest.asString()).doesNotContain(SENT);

            Response overMcp = Mcp.call("worklist_define",
                Map.of("scope", slug, "type", TYPE, "fields", version));
            assertThat(Mcp.reason(overMcp)).as("parent %s over MCP", parent)
                .isEqualTo("ARGUMENT_INVALID");
            assertThat(overMcp.asString()).doesNotContain(SENT);
        }
        assertThat(StoreRows.counts()).as("nothing was written").isEqualTo(before);
    }

    private static Map<String, Object> entry(String name, String type,
                                             @Nullable Object parent) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("type", type);
        if (parent != null) {
            entry.put("parent", parent);
        }
        return entry;
    }
}
