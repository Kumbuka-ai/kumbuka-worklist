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
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The bare verb a tool was named by before {@code worklist_<verb>} is still
 * taken on {@code tools/call} and answers what the tool name answers. The
 * protocol itself -- JSON-RPC 2.0 at {@code POST /mcp}, its methods, the tool
 * list as the declaration, the errors of an unknown tool and method, the
 * version the build carries -- is measured by the conformance kit
 * (wire.McpProtocolProbe); the bare verb is this service's transition, and
 * leaves with the breaking step.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class BareVerbToolIT {

    private static final UUID SCOPE_ID = UUID.fromString(SubstrateDatabaseResource.SCOPE_ID);

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;

    @BeforeEach
    void stage() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        selectors.open(SCOPE_ID, Selector.ITEM);
    }

    /**
     * The bare verb is still taken on {@code tools/call} until the breaking
     * step, and it answers what the tool name answers: the same object read
     * under both names, and the same refusal.
     */
    @Test
    void the_bare_verb_answers_what_the_tool_name_answers() {
        String status = vocabulary
            .declareStatus(SCOPE_ID, "protocol-open", 1, true, false, false, false).name;
        Map<String, Object> created = Mcp.answer(Mcp.call("worklist_create", Map.of(
            "scope", SurfaceFixture.SCOPE, "selector", Selector.ITEM,
            "fields", Map.of("title", "named twice", "status", status))));
        String address = String.valueOf(created.get("address"));

        assertThat(Mcp.answer(Mcp.call("read", Map.of("address", address))))
            .as("a read under the bare verb")
            .isEqualTo(Mcp.answer(Mcp.call("worklist_read", Map.of("address", address))));

        String absent = SurfaceFixture.address(Selector.ITEM, 999_999);
        assertThat(Mcp.refusal(Mcp.call("read", Map.of("address", absent))))
            .as("a refusal under the bare verb")
            .isEqualTo(Mcp.refusal(Mcp.call("worklist_read", Map.of("address", absent))));

        assertThat(Mcp.refusal(Mcp.call("send", Map.of("address", address))))
            .as("a verb refused by name, under both names")
            .isEqualTo(Mcp.refusal(Mcp.call("worklist_send", Map.of("address", address))));
    }
}
