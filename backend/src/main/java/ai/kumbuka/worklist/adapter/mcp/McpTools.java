/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.adapter.mcp;

import ai.kumbuka.worklist.adapter.payload.SchemaPayload;
import ai.kumbuka.worklist.adapter.payload.SchemaValuePayload;
import ai.kumbuka.worklist.adapter.payload.ToolListPayload;
import ai.kumbuka.worklist.adapter.payload.ToolPayload;
import ai.kumbuka.worklist.adapter.payload.ValueFormPayload;
import ai.kumbuka.worklist.surface.ArgumentDescriptions;
import ai.kumbuka.worklist.surface.DeclarationDocument;
import ai.kumbuka.worklist.surface.SchemaAdditions;
import ai.kumbuka.worklist.surface.SurfaceDeclaration;
import ai.kumbuka.worklist.surface.ToolDescriptions;
import ai.kumbuka.worklist.surface.ValueDescriptions;
import ai.kumbuka.worklist.surface.ValueForm;
import io.quarkus.qute.i18n.MessageBundles;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The tools the MCP exposition declares: the verbs this service carries, and
 * nothing else.
 *
 * <p><strong>Derived, never written.</strong> The list is built from the
 * declaration each time it is asked for. Each tool is one verb of
 * {@link SurfaceDeclaration}: its name, its arguments with their JSON types,
 * which are required, the fixed value sets, and the texts the message bundles
 * hold for the verb, each argument and each value. Nothing here says anything
 * of its own, so the tool list and the declaration cannot drift apart (ADR-0039).
 *
 * <p><strong>A tool is named {@code worklist_<verb>}</strong>, the identity the
 * declaration publishes for the call (C4.2, DEC-0043 R1). The bare verb a tool
 * was named by before is still taken on {@code tools/call} and never listed;
 * it goes in the breaking step of the service, with the other old forms.
 *
 * <p><strong>MCP omits and never adds.</strong> The verbs of the scheme this
 * service refuses by name are absent from {@code tools/list} and still answered
 * by name when called, with the same typed refusal the REST surface gives.
 */
public final class McpTools {

    /** What a tool name carries before its verb: the scheme and an underscore. */
    private static final String PREFIX = DeclarationDocument.SCHEME + "_";

    private McpTools() {
    }

    /**
     * The answer to {@code tools/list}: the tools ({@link
     * #declared(SchemaAdditions)}), and, as the declaration document carries
     * them, the permissions the build checks without a call of its own and the
     * forms it may answer in place of a value, each only where the build names
     * any ({@link SchemaAdditions#permissions()}, {@link SchemaAdditions#forms()}).
     */
    public static ToolListPayload listed(SchemaAdditions added) {
        return listed(MessageBundles.get(ToolDescriptions.class),
            MessageBundles.get(ArgumentDescriptions.class),
            MessageBundles.get(ValueDescriptions.class), added);
    }

    /** The answer to {@code tools/list}, worded by the bundles given, with the additions given. */
    public static ToolListPayload listed(ToolDescriptions tools, ArgumentDescriptions arguments,
                                         ValueDescriptions values, SchemaAdditions added) {
        List<String> permissions = added.permissions();
        List<ValueForm> forms = added.forms();
        return new ToolListPayload(declared(tools, arguments, values, added),
            permissions.isEmpty() ? null : List.copyOf(permissions),
            forms.isEmpty() ? null : forms.stream()
                .map(form -> new ValueFormPayload(form.form(), form.description()))
                .toList());
    }

    /**
     * The tools, in the order of the declaration, with what the build adds to
     * the declaration of {@code define} ({@link SchemaAdditions}).
     */
    public static List<ToolPayload> declared(SchemaAdditions added) {
        return declared(MessageBundles.get(ToolDescriptions.class),
            MessageBundles.get(ArgumentDescriptions.class),
            MessageBundles.get(ValueDescriptions.class), added);
    }

    /** The tools, worded by the bundles given, with the additions given. */
    public static List<ToolPayload> declared(ToolDescriptions tools,
                                             ArgumentDescriptions arguments,
                                             ValueDescriptions values, SchemaAdditions added) {
        return SurfaceDeclaration.verbs().stream()
            .map(verb -> new ToolPayload(SurfaceDeclaration.call(verb),
                verb.description().apply(tools),
                schema(verb, arguments, values, added)))
            .toList();
    }

    /** The names of the tools this server declares, in the order of tools/list. */
    public static List<String> names() {
        return SurfaceDeclaration.verbs().stream().map(SurfaceDeclaration::call).toList();
    }

    /**
     * The verb a tool name calls: the name without the service prefix, or the
     * bare verb a tool was named by before; absent for a name that calls no
     * verb, carried or refused by name.
     */
    public static Optional<String> verbOf(String tool) {
        String verb = tool.startsWith(PREFIX) ? tool.substring(PREFIX.length()) : tool;
        return SurfaceDeclaration.isNamed(verb) ? Optional.of(verb) : Optional.empty();
    }

    /**
     * The argument names one tool declares: the verb's, less those the
     * assistant surface does not carry; absent for a verb that is not carried.
     */
    public static Optional<List<String>> argumentsOf(String verb) {
        return SurfaceDeclaration.verb(verb)
            .map(declared -> declared.assistantArguments().stream()
                .map(argument -> argument.name().name())
                .toList());
    }

    /**
     * A JSON Schema object, with {@code additionalProperties} closed.
     *
     * <p>Closed rather than open, deliberately: an argument this surface does not
     * know is one a caller believes in, and it is refused by name rather than
     * accepted and ignored (DEC-0043 R4). A fixed value set is closed with
     * {@code enum}, every declared value in it (C4.7), and {@code oneOf} carries
     * a description per value; an argument the declaration leaves open in the
     * tool list -- the view -- carries none, and one whose values the
     * declaration names by a pattern -- the sort -- carries the pattern
     * alone. A bound travels as JSON Schema spells it. An argument the
     * assistant surface does not carry -- the submit of a create -- is left
     * out of the tool, and refused when sent.
     */
    private static SchemaPayload schema(SurfaceDeclaration.Verb verb,
                                        ArgumentDescriptions arguments,
                                        ValueDescriptions values, SchemaAdditions added) {
        Map<String, SchemaPayload> properties = new LinkedHashMap<>();
        List<String> mandatory = new ArrayList<>();
        for (SurfaceDeclaration.Argument argument : verb.assistantArguments()) {
            String pattern = argument.pattern();
            if (pattern != null) {
                properties.put(argument.name().name(), SchemaPayload.patterned(argument.type().json(),
                    SurfaceDeclaration.describe(argument, arguments, added), pattern));
                if (argument.required()) {
                    mandatory.add(argument.name().name());
                }
                continue;
            }
            List<SchemaValuePayload> closed = argument.openInTools() ? List.of()
                : argument.values().stream()
                    .map(v -> new SchemaValuePayload(v.name(), v.description().apply(values)))
                    .toList();
            properties.put(argument.name().name(), SchemaPayload.property(
                argument.type().json(), SurfaceDeclaration.describe(argument, arguments, added),
                closed,
                argument.minimum(), argument.maximum()));
            if (argument.required()) {
                mandatory.add(argument.name().name());
            }
        }
        return SchemaPayload.object(properties, List.copyOf(mandatory));
    }
}
