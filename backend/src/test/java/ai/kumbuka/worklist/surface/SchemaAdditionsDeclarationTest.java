/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.adapter.mcp.McpTools;
import ai.kumbuka.worklist.adapter.payload.ToolPayload;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a build adds to the declaration of {@code define} (REA-0019 D18), in
 * the surface alone: the description of {@code fields} of {@code define} is
 * the core's text, then the added types and then the added members, each
 * with its name, a member with its type and whether it is required, and its
 * description, in the document and in the tool list alike; with nothing added
 * it is the core's text alone. An added member that repeats one of the six
 * members of the core or one added before it, and an added type that repeats a
 * community type or one added before it, are refused by the start-up check.
 *
 * <p>The texts are the bundle files' own, read from {@code argument.properties}.
 * What the additions add to the description is expected as a literal written
 * here from the order; the core's text is the file's text {@code
 * versionFields}, since the order sets the description as that text followed
 * by the additions, and the agreement of the tool list with the document is
 * held beside the literals, not in their place.
 */
class SchemaAdditionsDeclarationTest {

    private static final SchemaAdditions ADDED = additions(
        List.of(new SchemaAdditions.Member("origin", SurfaceDeclaration.ArgumentType.OBJECT,
                false, "Where the field was taken from."),
            new SchemaAdditions.Member("weight", SurfaceDeclaration.ArgumentType.INTEGER,
                true, "How heavy the field is.")),
        List.of(new SchemaAdditions.FieldType("tree", "A field whose value is a tree of nodes."),
            new SchemaAdditions.FieldType("pair", "A field of two values.")));

    // -----------------------------------------------------------------------
    // R1: the description of fields of define, generated
    // -----------------------------------------------------------------------

    @Test
    void r1_the_description_of_fields_names_the_added_types_then_the_added_members() {
        String core = text("versionFields");
        String described = fieldsOfDefine(document(ADDED));

        assertThat(described)
            .as("RED STATE before the change: the description of fields is the core's text "
                + "alone, whatever the build adds")
            .isEqualTo(core
                + " Beyond these types, this build carries:"
                + " tree: A field whose value is a tree of nodes."
                + " pair: A field of two values."
                + " Beyond these members, an entry of the schema takes:"
                + " origin (object, optional): Where the field was taken from."
                + " weight (integer, required): How heavy the field is.");
    }

    @Test
    void r1_the_tool_list_describes_fields_of_define_as_the_document_does() {
        String listed = fieldsOfDefine(McpTools.declared(bundle(ToolDescriptions.class),
            bundle(ArgumentDescriptions.class), bundle(ValueDescriptions.class), ADDED));
        assertThat(listed)
            .as("RED STATE before the change: the tool list carries the core's text alone")
            .isEqualTo(text("versionFields")
                + " Beyond these types, this build carries:"
                + " tree: A field whose value is a tree of nodes."
                + " pair: A field of two values."
                + " Beyond these members, an entry of the schema takes:"
                + " origin (object, optional): Where the field was taken from."
                + " weight (integer, required): How heavy the field is.");
        assertThat(listed).as("as the document describes it")
            .isEqualTo(fieldsOfDefine(document(ADDED)));
    }

    @Test
    void with_the_community_default_the_description_of_fields_is_the_core_text_alone() {
        assertThat(fieldsOfDefine(document(new CommunitySchemaAdditions())))
            .isEqualTo(text("versionFields"));
        assertThat(fieldsOfDefine(McpTools.declared(bundle(ToolDescriptions.class),
                bundle(ArgumentDescriptions.class), bundle(ValueDescriptions.class),
                new CommunitySchemaAdditions())))
            .isEqualTo(text("versionFields"));
    }

    @Test
    void an_addition_describes_fields_of_define_and_no_other_argument() {
        Map<String, Object> added = document(ADDED);
        Map<String, Object> community = document(new CommunitySchemaAdditions());
        List<String> differing = calls(added).stream()
            .flatMap(call -> arguments(call).stream()
                .filter(argument -> !String.valueOf(argument.get("description"))
                    .equals(descriptionIn(community, call.get("call"), argument.get("name"))))
                .map(argument -> call.get("call") + "." + argument.get("name")))
            .toList();
        assertThat(differing).containsExactly("worklist_define.fields");
    }

    // -----------------------------------------------------------------------
    // R3: the start refusal
    // -----------------------------------------------------------------------

    @Test
    void r3_an_added_member_named_as_a_member_of_the_core_refuses_the_start() {
        for (String core : List.of("name", "type", "enumeration", "many", "required",
                "parent")) {
            assertThatThrownBy(() -> requireServable(additions(List.of(
                    new SchemaAdditions.Member(core, SurfaceDeclaration.ArgumentType.STRING,
                        false, "A member.")), List.of())))
                .as("RED STATE before the change: no start check reads the additions. %s", core)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'" + core + "'");
        }
    }

    @Test
    void r3_an_added_member_declared_twice_refuses_the_start() {
        SchemaAdditions.Member origin = new SchemaAdditions.Member("origin",
            SurfaceDeclaration.ArgumentType.OBJECT, false, "Where the field was taken from.");
        assertThatThrownBy(() -> requireServable(additions(List.of(origin, origin), List.of())))
            .as("RED STATE before the change: no start check reads the additions")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("'origin'");
    }

    @Test
    void r3_an_added_type_named_as_a_community_type_or_twice_refuses_the_start() {
        for (String community : List.of("boolean", "number", "date", "text", "choice", "ref",
                "secret_ref")) {
            assertThatThrownBy(() -> requireServable(additions(List.of(), List.of(
                    new SchemaAdditions.FieldType(community, "A type.")))))
                .as("RED STATE before the change: no start check reads the additions. %s",
                    community)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'" + community + "'");
        }
        SchemaAdditions.FieldType tree = new SchemaAdditions.FieldType("tree", "A tree.");
        assertThatThrownBy(() -> requireServable(additions(List.of(), List.of(tree, tree))))
            .as("RED STATE before the change: no start check reads the additions")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("'tree'");
    }

    @Test
    void distinct_additions_and_the_community_default_pass_the_start() {
        assertThatCode(() -> requireServable(ADDED)).doesNotThrowAnyException();
        assertThatCode(() -> requireServable(new CommunitySchemaAdditions()))
            .doesNotThrowAnyException();
    }

    // -----------------------------------------------------------------------

    private static void requireServable(SchemaAdditions added) {
        SurfaceDeclaration.requireServable(bundle(ToolDescriptions.class),
            bundle(ArgumentDescriptions.class), added);
    }

    private static Map<String, Object> document(SchemaAdditions added) {
        return DeclarationDocument.content(bundle(ToolDescriptions.class),
            bundle(ArgumentDescriptions.class), bundle(ValueDescriptions.class), added);
    }

    private static String fieldsOfDefine(Map<String, Object> document) {
        return descriptionIn(document, "worklist_define", "fields");
    }

    private static String fieldsOfDefine(List<ToolPayload> tools) {
        return tools.stream().filter(tool -> tool.name().equals("worklist_define"))
            .findFirst().orElseThrow()
            .inputSchema().properties().get("fields").description();
    }

    private static String descriptionIn(Map<String, Object> document, Object call,
                                        Object argument) {
        return calls(document).stream().filter(c -> c.get("call").equals(call))
            .flatMap(c -> arguments(c).stream())
            .filter(a -> a.get("name").equals(argument))
            .map(a -> String.valueOf(a.get("description")))
            .findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> calls(Map<String, Object> document) {
        return (List<Map<String, Object>>) document.get("calls");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> arguments(Map<String, Object> call) {
        return (List<Map<String, Object>>) call.get("arguments");
    }

    private static SchemaAdditions additions(List<SchemaAdditions.Member> members,
                                             List<SchemaAdditions.FieldType> types) {
        return new SchemaAdditions() {
            @Override
            public List<Member> members() {
                return members;
            }

            @Override
            public List<FieldType> types() {
                return types;
            }
        };
    }

    /**
     * A bundle that answers, for the argument texts, the text {@code
     * argument.properties} holds for a method without a placeholder, and the
     * method's name for every other method, of this bundle and of the others:
     * the words of the description of {@code fields} are the file's, and the
     * rest is shape.
     */
    private static <T> T bundle(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
            (proxy, method, args) -> args == null && type == ArgumentDescriptions.class
                ? text(method.getName()) : method.getName()));
    }

    /** A text of {@code argument.properties} as the file holds it. */
    private static String text(String key) {
        Path direct = Paths.get("src", "main", "resources", "messages", "argument.properties");
        Path file = Files.exists(direct) ? direct : Paths.get("backend").resolve(direct);
        Properties texts = new Properties();
        try (Reader in = Files.newBufferedReader(file)) {
            texts.load(in);
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        String text = texts.getProperty(key);
        return text == null ? key : text;
    }
}
