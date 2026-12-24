/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import io.quarkus.qute.i18n.MessageBundles;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * The declaration as the REST surface offers it (ADR-0039), in shape 3 of the
 * service contract (C5.3 to C5.5): one document, read from
 * {@link SurfaceDeclaration} and worded by the message bundles, with a version
 * that is a hash over its own content.
 *
 * <p>Nothing here is a second copy of the declaration. Every member is read
 * from the declaration or the catalogue at the moment the document is built,
 * so a verb, an argument or a text changed there changes the document and its
 * version with it.
 *
 * <p>No member is written without a value. An argument with no fallback
 * declares no {@code default}, a set of values stands only where there is
 * one, and nothing travels as {@code null}: the document is written by the
 * same mapper as every other answer, which leaves such a member out (C7.2),
 * and a member that was there for the version and gone on the wire would make
 * the version the hash of something nobody was served.
 */
public final class DeclarationDocument {

    /** The member the version travels under. */
    public static final String VERSION = "version";

    /**
     * The revision of the declaration's own shape (C5.5).
     *
     * <p>Not the service version. A consumer that takes this declaration needs
     * to know when the SHAPE changed -- a member added, a member's meaning
     * changed -- and the service's version moves for reasons that have nothing
     * to do with it.
     */
    public static final String SHAPE_VERSION = "3";

    /** The scheme this service declares the verbs of, and the service's own name. */
    public static final String SCHEME = "worklist";

    /** The form of an address of this scheme. The service has no technical address. */
    public static final String ADDRESS_FORM = "worklist://<scope>/<selector>/<number>";

    /**
     * The kinds of object of this service that carry rules for those who read
     * them (C5.8): none. An item, an iteration, a milestone and a workstream
     * state what is to be done and in what order; none of them is a rule its
     * reader is bound by, as a memory constraint or a dispatch process
     * definition is. A service with none declares the empty list.
     */
    public static final List<String> RULE_CARRYING = List.of();

    /** The member every text of the declaration travels under. */
    private static final String DESCRIPTION = "description";

    /** The member the calls travel under, and within a call its name. */
    private static final String CALLS = "calls";
    private static final String CALL = "call";

    /** The member the catalogue of reasons travels under, and within one its code. */
    private static final String REASONS = "reasons";
    private static final String REASON = "reason";

    /** The members within a call its arguments and the reasons it may refuse with travel under. */
    private static final String ARGUMENTS = "arguments";
    private static final String REFUSALS = "refusals";

    /** The member a reason's remedy travels under. */
    private static final String REMEDY = "remedy";

    /** The bundle files the reasons are worded by: a name of a file, not of a member. */
    private static final String MESSAGE_BUNDLE = "refusal";
    private static final String REMEDY_BUNDLE = "remedy";

    private DeclarationDocument() {
    }

    /**
     * The document, its version first, with the additions of the build, the
     * one bean every reader of the declaration is handed ({@link
     * SchemaAdditions}).
     */
    public static Map<String, Object> document(SchemaAdditions added) {
        Map<String, Object> content = content(
            MessageBundles.get(ToolDescriptions.class),
            MessageBundles.get(ArgumentDescriptions.class),
            MessageBundles.get(ValueDescriptions.class), added);
        Map<String, Object> document = new LinkedHashMap<>();
        document.put(VERSION, CanonicalJson.version(content));
        document.putAll(content);
        return Collections.unmodifiableMap(document);
    }

    /**
     * The content the version is taken over: everything but the version
     * itself, the shape version and the scheme included, worded by the bundles
     * given, with the additions given: after the calls, the permissions the
     * build checks without a call of its own under {@code permissions} and the
     * forms it may answer in place of a value under {@code value_forms}, each
     * only where the build names any (REA-0019 D19).
     */
    static Map<String, Object> content(ToolDescriptions tools, ArgumentDescriptions arguments,
                                       ValueDescriptions values, SchemaAdditions added) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("shape_version", SHAPE_VERSION);
        content.put("service", SCHEME);
        content.put("scheme", SCHEME);
        content.put("address_form", ADDRESS_FORM);
        content.put("effect_classes", Arrays.stream(SurfaceDeclaration.EffectClass.values())
            .map(Enum::name).toList());
        content.put("rule_carrying", RULE_CARRYING);
        content.put(CALLS, SurfaceDeclaration.verbs().stream()
            .map(verb -> call(verb, tools, arguments, values, added))
            .toList());
        // Only where the build names any: the community document stays as it is.
        if (!added.permissions().isEmpty()) {
            content.put("permissions", List.copyOf(added.permissions()));
        }
        if (!added.forms().isEmpty()) {
            content.put("value_forms", forms(added.forms()));
        }
        Properties messages = patterns(MESSAGE_BUNDLE);
        Properties remedies = patterns(REMEDY_BUNDLE);
        content.put(REASONS, Arrays.stream(RefusalCode.values())
            .map(code -> reason(code, messages, remedies))
            .toList());
        return content;
    }

    /** The forms a build may answer in place of a value, each with what it says. */
    private static List<Map<String, Object>> forms(List<ValueForm> forms) {
        List<Map<String, Object>> declared = new ArrayList<>();
        for (ValueForm form : forms) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("form", form.form());
            entry.put(DESCRIPTION, form.description());
            declared.add(entry);
        }
        return List.copyOf(declared);
    }

    /**
     * Refuses a document that cannot be served, read as it is served (C5.6).
     *
     * <p>{@link SurfaceDeclaration#requireServable} checks the verbs the
     * document is built from; this checks what the build made of them, so a
     * call the projection drops a text from, doubles or misnames is refused
     * here although its verb is sound. The conditions are the same: every call
     * once, each with a description within the budget, each argument once and
     * with a description, and every refusal a call names among the document's own
     * reasons. A member that is absent or not of its kind is refused as well,
     * since a caller would meet it the same way.
     */
    public static void requireServable(Map<String, ?> document) {
        List<Map<?, ?>> calls = members(document.get(CALLS), CALLS);
        List<String> catalogue = members(document.get(REASONS), REASONS).stream()
            .map(reason -> name(reason.get(REASON), "a reason"))
            .toList();
        SurfaceDeclaration.requireDistinctNames(calls.stream()
            .map(call -> name(call.get(CALL), "a call"))
            .toList());
        for (Map<?, ?> declared : calls) {
            String call = name(declared.get(CALL), "a call");
            String description = text(declared.get(DESCRIPTION));
            SurfaceDeclaration.requireDescribed(call, description);
            SurfaceDeclaration.requireWithinBudget(call, String.valueOf(description));
            // Read as a list before it is keyed by name: a map keeps one of two
            // arguments under one name and would pass the document that carries both.
            List<Map<?, ?>> listed = members(declared.get(ARGUMENTS), call + "'s arguments");
            SurfaceDeclaration.requireDistinctArguments(call, listed.stream()
                .map(argument -> name(argument.get("name"), call + "'s argument"))
                .toList());
            Map<String, @Nullable String> arguments = new LinkedHashMap<>();
            for (Map<?, ?> argument : listed) {
                arguments.put(name(argument.get("name"), call + "'s argument"),
                    text(argument.get(DESCRIPTION)));
            }
            SurfaceDeclaration.requireDescribedArguments(call, arguments);
            SurfaceDeclaration.requireCatalogued(call,
                members(declared.get(REFUSALS), call + "'s refusals", String.class), catalogue);
        }
    }

    /** The objects of a list member, refused if it is no list of objects. */
    @SuppressWarnings("unchecked")
    private static List<Map<?, ?>> members(@Nullable Object member, String what) {
        return (List<Map<?, ?>>) (List<?>) members(member, what, Map.class);
    }

    /** The entries of a list member, refused if it is no list of {@code type}. */
    private static <T> List<T> members(@Nullable Object member, String what, Class<T> type) {
        if (!(member instanceof List<?> list) || !list.stream().allMatch(type::isInstance)) {
            throw new IllegalStateException(
                "the declaration carries " + what + " as no list of " + type.getSimpleName()
                    + ". A caller reads the document as it is served, and this one it cannot "
                    + "read.");
        }
        return list.stream().map(type::cast).toList();
    }

    /** A name member, refused if it is no text. */
    private static String name(@Nullable Object member, String what) {
        String name = text(member);
        if (name == null || name.isBlank()) {
            throw new IllegalStateException(
                "the declaration carries " + what + " without a name. A call or a reason is "
                    + "addressed by its name, and one without is addressed by nothing.");
        }
        return name;
    }

    /** A text member as its text, or {@code null} where it is none. */
    private static @Nullable String text(@Nullable Object member) {
        return member instanceof String text ? text : null;
    }

    /**
     * The patterns of one bundle as its file holds them, placeholders
     * unrendered: the declaration states the shape of a text, and the values
     * are filled in where a refusal is raised.
     */
    private static Properties patterns(String bundle) {
        Properties patterns = new Properties();
        try (InputStream in = DeclarationDocument.class.getClassLoader()
                .getResourceAsStream("messages/" + bundle + ".properties")) {
            if (in == null) {
                throw new IllegalStateException("a bundle file is absent");
            }
            patterns.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        return patterns;
    }

    /**
     * One reason in the reference's form: the code, its message as a pattern
     * and as the keyed template the bundle holds for it, followed by the
     * template of every domain reason worded apart under the code, and its
     * remedy.
     */
    private static Map<String, Object> reason(RefusalCode code, Properties messages,
                                              Properties remedies) {
        String key = RefusalCatalogue.methodName(code);
        String template = messages.getProperty(key);
        List<Map<String, Object>> worded = new ArrayList<>();
        worded.add(message(key, template));
        RefusalCatalogue.wordedApart(code)
            .forEach(apart -> worded.add(message(apart, messages.getProperty(apart))));
        Map<String, Object> reason = new LinkedHashMap<>();
        reason.put(REASON, code.name());
        reason.put("message_pattern", template);
        reason.put("messages", List.copyOf(worded));
        reason.put(REMEDY, remedies.getProperty(key));
        return reason;
    }

    private static Map<String, Object> message(String key, String template) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("key", key);
        message.put("template", template);
        return message;
    }

    private static Map<String, Object> call(SurfaceDeclaration.Verb verb, ToolDescriptions tools,
                                            ArgumentDescriptions arguments,
                                            ValueDescriptions values, SchemaAdditions added) {
        Map<String, Object> call = new LinkedHashMap<>();
        call.put("identity", SurfaceDeclaration.call(verb));
        call.put(CALL, SurfaceDeclaration.call(verb));
        call.put("rest_name", verb.name().toString());
        call.put("effect_class", verb.effectClass().name());
        call.put(DESCRIPTION, verb.description().apply(tools));
        call.put(ARGUMENTS, verb.arguments().stream()
            .map(argument -> argument(argument, arguments, values, added))
            .toList());
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("shape", verb.answer().name());
        answer.put("members", verb.answer().members());
        call.put("answer", answer);
        call.put(REFUSALS, verb.reasons().stream().map(RefusalCode::name).toList());
        return call;
    }

    private static Map<String, Object> argument(SurfaceDeclaration.Argument argument,
                                                ArgumentDescriptions arguments,
                                                ValueDescriptions values, SchemaAdditions added) {
        Map<String, Object> declared = new LinkedHashMap<>();
        declared.put("name", argument.name().name());
        declared.put("type", argument.type().json());
        declared.put("required", argument.required());
        declared.put("placement", argument.placement().name());
        String fallback = argument.defaultValue();
        if (fallback != null) {
            // In its own JSON type (C5.4); an argument whose absence means
            // "unset" declares none.
            declared.put("default", typed(argument.type(), fallback));
        }
        declared.put(DESCRIPTION, SurfaceDeclaration.describe(argument, arguments, added));
        // In this file's spelling (C5.4); the tool schema keeps JSON Schema's.
        if (argument.minimum() != null) {
            declared.put("minimum", argument.minimum());
        }
        if (argument.maximum() != null) {
            declared.put("maximum", argument.maximum());
        }
        String pattern = argument.pattern();
        if (pattern != null) {
            // The form of every value, where the values are named by it: the
            // sort, open to every control field of an item.
            declared.put("item_pattern", pattern);
        }
        if (!argument.values().isEmpty()) {
            declared.put("values", argument.values().stream()
                .map(SurfaceDeclaration.Value::name).toList());
            declared.put("value_descriptions", argument.values().stream()
                .map(value -> {
                    Map<String, Object> described = new LinkedHashMap<>();
                    described.put("value", value.name());
                    described.put(DESCRIPTION, value.description().apply(values));
                    return described;
                })
                .toList());
        }
        return declared;
    }

    /**
     * A fallback as a value of the argument's own type: a number, a truth
     * value or text; a list takes none.
     */
    private static Object typed(SurfaceDeclaration.ArgumentType type, String fallback) {
        return switch (type) {
            case INTEGER -> Long.parseLong(fallback);
            case BOOLEAN -> Boolean.parseBoolean(fallback);
            case STRING -> fallback;
            case OBJECT, ARRAY -> throw new IllegalStateException(
                "an object or array argument declares no fallback: " + fallback);
        };
    }
}
