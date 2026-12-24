/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.adapter.mcp.McpTools;
import ai.kumbuka.worklist.adapter.payload.ToolListPayload;
import ai.kumbuka.worklist.adapter.payload.ValueFormPayload;
import ai.kumbuka.worklist.domain.WorklistPermission;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The permissions a build checks without a call of its own and the forms it
 * may answer in place of a value (REA-0019 D19), in the surface alone: the
 * declaration document carries them under {@code permissions} and {@code
 * value_forms}, and the answer to {@code tools/list} alike, each only where
 * the build names any; a permission that is blank, of the core's catalogue
 * or named twice refuses the start.
 *
 * <p>Every expectation is a literal written here from the order. The bundles
 * are stand-ins that answer the name of the method asked, since no text of a
 * bundle is under test.
 */
class BuildPermissionsDeclarationTest {

    private static final String OWN = "elsewhere.value.reveal";
    private static final String OTHER_OWN = "elsewhere.value.trace";
    private static final String FORM_TEXT = "A value withheld from this caller.";

    private static final SchemaAdditions NAMED = additions(List.of(OWN, OTHER_OWN),
        List.of(new ValueForm(form(), FORM_TEXT)));

    // -----------------------------------------------------------------------
    // The declaration document and the tool list
    // -----------------------------------------------------------------------

    @Test
    void the_document_carries_the_permissions_and_the_forms_a_build_names() {
        Map<String, Object> document = document(NAMED);

        assertThat(document.get("permissions"))
            .as("RED STATE before the change: no member carries the permissions of a build")
            .isEqualTo(List.of("elsewhere.value.reveal", "elsewhere.value.trace"));
        assertThat(document.get("value_forms"))
            .isEqualTo(List.of(Map.of("form", Map.of("withheld", true),
                "description", "A value withheld from this caller.")));
        assertThat(List.copyOf(document.keySet()))
            .as("after the calls, before the reasons")
            .containsSubsequence("calls", "permissions", "value_forms", "reasons");
    }

    @Test
    void the_tool_list_carries_them_as_the_document_does() {
        ToolListPayload listed = listed(NAMED);

        assertThat(listed.permissions())
            .isEqualTo(List.of("elsewhere.value.reveal", "elsewhere.value.trace"));
        assertThat(listed.valueForms()).containsExactly(new ValueFormPayload(
            Map.of("withheld", true), "A value withheld from this caller."));
    }

    @Test
    void a_build_that_names_none_leaves_both_members_out() {
        Map<String, Object> community = document(new CommunitySchemaAdditions());
        assertThat(community).doesNotContainKeys("permissions", "value_forms");
        assertThat(document(additions(List.of(), List.of())))
            .as("the same document as the community build's")
            .isEqualTo(community);

        ToolListPayload listed = listed(new CommunitySchemaAdditions());
        assertThat(listed.permissions()).isNull();
        assertThat(listed.valueForms()).isNull();
    }

    // -----------------------------------------------------------------------
    // The start refusal
    // -----------------------------------------------------------------------

    @Test
    void a_permission_of_the_core_catalogue_refuses_the_start() {
        for (String core : List.of("worklist.view.read", "worklist.item.create",
                "worklist.item.update", "worklist.item.withdraw", "worklist.item.claim",
                "worklist.item.accept", "worklist.item.tag", "worklist.plan.create",
                "worklist.plan.update", "worklist.plan.close", "worklist.vocabulary.manage",
                "worklist.schema.manage")) {
            assertThatThrownBy(() -> requireServable(additions(List.of(OWN, core), List.of())))
                .as("RED STATE before the change: no start check reads the permissions. %s",
                    core)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'" + core + "'");
        }
    }

    @Test
    void a_blank_permission_refuses_the_start() {
        for (String blank : List.of("", "  ")) {
            assertThatThrownBy(() -> requireServable(additions(List.of(blank), List.of())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'" + blank + "'");
        }
    }

    @Test
    void a_permission_named_twice_refuses_the_start() {
        assertThatThrownBy(() -> requireServable(additions(List.of(OWN, OTHER_OWN, OWN),
                List.of())))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("'" + OWN + "'");
    }

    @Test
    void permissions_of_its_own_and_forms_start() {
        assertThatCode(() -> requireServable(NAMED)).doesNotThrowAnyException();
    }

    /**
     * The catalogue the start check refuses is every permission constant of
     * the core: a constant added there without the catalogue would let a
     * build name it.
     */
    @Test
    void the_catalogue_holds_every_permission_constant_of_the_core() {
        List<Object> constants = Arrays.stream(WorklistPermission.class.getFields())
            .filter(field -> Modifier.isStatic(field.getModifiers())
                && field.getType() == String.class)
            .map(field -> {
                try {
                    return field.get(null);
                } catch (IllegalAccessException unreadable) {
                    throw new IllegalStateException(unreadable);
                }
            })
            .filter(value -> ((String) value).startsWith("worklist."))
            .toList();
        assertThat(constants).hasSize(12);
        assertThat(WorklistPermission.CATALOGUE).containsExactlyInAnyOrderElementsOf(
            constants.stream().map(String.class::cast).toList());
    }

    // -----------------------------------------------------------------------

    private static Map<String, Object> form() {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("withheld", true);
        return form;
    }

    private static void requireServable(SchemaAdditions added) {
        SurfaceDeclaration.requireServable(bundle(ToolDescriptions.class),
            bundle(ArgumentDescriptions.class), added);
    }

    private static ToolListPayload listed(SchemaAdditions added) {
        return McpTools.listed(bundle(ToolDescriptions.class),
            bundle(ArgumentDescriptions.class), bundle(ValueDescriptions.class), added);
    }

    private static Map<String, Object> document(SchemaAdditions added) {
        return DeclarationDocument.content(bundle(ToolDescriptions.class),
            bundle(ArgumentDescriptions.class), bundle(ValueDescriptions.class), added);
    }

    private static SchemaAdditions additions(List<String> permissions, List<ValueForm> forms) {
        return new SchemaAdditions() {
            @Override
            public List<Member> members() {
                return List.of();
            }

            @Override
            public List<FieldType> types() {
                return List.of();
            }

            @Override
            public List<String> permissions() {
                return permissions;
            }

            @Override
            public List<ValueForm> forms() {
                return forms;
            }
        };
    }

    /** A bundle that answers the name of the method asked for every text. */
    private static <T> T bundle(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
            (proxy, method, args) -> method.getName()));
    }
}
