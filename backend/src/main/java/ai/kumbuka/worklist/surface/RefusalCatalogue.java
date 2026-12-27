/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.domain.WorklistException;
import io.quarkus.qute.i18n.MessageBundles;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The catalogue of refusals: every {@link RefusalCode} with its message and its
 * remedy (DEC-0043 R12).
 *
 * <p><strong>Binding by name.</strong> The message of a code is the method of
 * {@link RefusalMessages} named after the code in lower camel case, its remedy
 * the method of the same name in {@link RefusalRemedies}. The errors of the
 * protocol belong to no code and are {@link ProtocolMessages}'.
 * {@link #requireDeclared} holds the two sets against each other in
 * both directions, and the service does not start while they differ.
 *
 * <p><strong>Placeholders by type.</strong> A bundle method's parameters take
 * only the five placeholder types; the catalogue hands each parameter the value
 * of its type from the {@link Context} of the refusal. A context carries
 * nothing a call sent: the verb is a declared {@link VerbName}, the bound a
 * declared {@link Bound}.
 *
 * <p><strong>A wording apart.</strong> A domain reason of {@link #WORDED_APART}
 * reaches the caller under the code {@link RefusalCode#of} gives it with a
 * message and a remedy of its own, the methods named after the reason in lower
 * camel case; every other reason is worded as its code. {@link #requireDeclared}
 * holds these names against the bundles as it holds the codes.
 *
 * <p>On the wire a refusal's message is its message followed by its remedy,
 * so that the caller reads what was found and then the act to perform
 * (DEC-0042).
 */
public final class RefusalCatalogue {

    private RefusalCatalogue() {
    }

    /**
     * What a refusal's texts may draw on.
     *
     * @param attempted the verb the refusal concerns, where the text names it;
     *                  absent where the text names no verb
     * @param bound     the bound the text names, where it names one; absent
     *                  where the text names no bound
     */
    public record Context(@Nullable VerbName attempted, @Nullable Bound bound) {

        public static final Context NONE = new Context(null, null);
    }

    /**
     * The domain reasons worded apart from their code: a listing by a control
     * field the read filter refuses, and a write of a control field whose
     * value the read filter withholds, are {@code ROLE_INSUFFICIENT}, and
     * their words say that listing by or writing the field is closed to the
     * identity of the call rather than that its roles grant other acts
     * (REA-0019 D15, D21).
     */
    public static final Set<WorklistException.Reason> WORDED_APART =
        Collections.unmodifiableSet(EnumSet.of(WorklistException.Reason.LISTING_REFUSED,
            WorklistException.Reason.WRITE_REFUSED));

    /** The message and the remedy of one code, joined as the wire carries them. */
    public static String message(RefusalCode code, Context context) {
        return message(methodName(code), context);
    }

    /**
     * The message and the remedy of a domain refusal, joined as the wire
     * carries them: its own for a reason worded apart, its code's otherwise.
     */
    public static String message(WorklistException.Reason reason, Context context) {
        return message(WORDED_APART.contains(reason) ? lowerCamel(reason.name())
            : methodName(RefusalCode.of(reason)), context);
    }

    private static String message(String name, Context context) {
        return render(RefusalMessages.class, name, context) + " "
            + render(RefusalRemedies.class, name, context);
    }

    /** The bundle method names of the reasons worded apart under a code, in their order. */
    public static List<String> wordedApart(RefusalCode code) {
        return WORDED_APART.stream()
            .filter(reason -> RefusalCode.of(reason) == code)
            .map(reason -> lowerCamel(reason.name()))
            .toList();
    }

    /** The bound a code's text names, read from the declaration, where it names one. */
    public static Optional<Bound> boundOf(RefusalCode code) {
        return code == RefusalCode.PAGE_SIZE_REJECTED
            ? Optional.of(SurfaceDeclaration.PAGE_SIZE_MAX) : Optional.empty();
    }

    /** The bundle method name of a code: {@code NOT_FOUND} is {@code notFound}. */
    public static String methodName(RefusalCode code) {
        return lowerCamel(code.name());
    }

    /**
     * Refuses a catalogue in which a code or a reason worded apart lacks a
     * message or a remedy, or a bundle words a name the catalogue lacks.
     *
     * <p>The codes are a parameter so that the probe can hand in a set with a
     * planted code; the service hands in {@link RefusalCode}, with the
     * reasons of {@link #WORDED_APART}.
     *
     * @throws IllegalStateException naming the codes and methods that differ
     */
    public static void requireDeclared(Class<? extends Enum<?>> codes) {
        requireDeclared(codes, WORDED_APART.stream().map(reason -> lowerCamel(reason.name()))
            .toList());
    }

    /**
     * Refuses a catalogue in which a code or a name worded apart lacks a
     * message or a remedy, or a bundle words a name neither holds.
     *
     * @param apart the bundle method names of the wordings apart, which the
     *              probe can hand in planted or left out
     * @throws IllegalStateException naming the codes and methods that differ
     */
    public static void requireDeclared(Class<? extends Enum<?>> codes,
                                       Collection<String> apart) {
        Set<String> declared = Arrays.stream(codes.getEnumConstants())
            .map(code -> lowerCamel(code.name()))
            .collect(Collectors.toCollection(LinkedHashSet::new));
        declared.addAll(apart);
        List<String> faults = new ArrayList<>();
        faults.addAll(faults(RefusalMessages.class, declared));
        faults.addAll(faults(RefusalRemedies.class, declared));
        if (!faults.isEmpty()) {
            throw new IllegalStateException("the refusal catalogue is incomplete: " + faults);
        }
    }

    /** The codes one bundle lacks and the methods it words that no code declares. */
    private static List<String> faults(Class<?> bundle, Set<String> declared) {
        Set<String> worded = Arrays.stream(bundle.getMethods())
            .map(Method::getName)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        List<String> faults = new ArrayList<>();
        declared.stream().filter(code -> !worded.contains(code))
            .forEach(code -> faults.add("missing:" + bundle.getSimpleName() + "." + code));
        worded.stream().filter(method -> !declared.contains(method))
            .forEach(method -> faults.add("undeclared:" + bundle.getSimpleName() + "." + method));
        return faults;
    }

    /** A constant's name in lower camel case: {@code NOT_FOUND} is {@code notFound}. */
    public static String lowerCamel(String constant) {
        String[] words = constant.toLowerCase(Locale.ROOT).split("_");
        StringBuilder name = new StringBuilder(words[0]);
        for (int i = 1; i < words.length; i++) {
            name.append(Character.toUpperCase(words[i].charAt(0))).append(words[i].substring(1));
        }
        return name.toString();
    }

    private static String render(Class<?> bundle, String name, Context context) {
        Method method = Arrays.stream(bundle.getMethods())
            .filter(m -> m.getName().equals(name))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException(
                bundle.getSimpleName() + " lacks " + name));
        Object[] arguments = new Object[method.getParameterCount()];
        Class<?>[] types = method.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            arguments[i] = valueOf(types[i], context, name);
        }
        try {
            return (String) method.invoke(MessageBundles.get(bundle), arguments);
        } catch (IllegalAccessException | InvocationTargetException failed) {
            throw new IllegalStateException(bundle.getSimpleName() + "." + name
                + " could not be rendered", failed);
        }
    }

    private static Object valueOf(Class<?> type, Context context, String name) {
        Object value = null;
        if (type == VerbName.class) {
            value = context.attempted();
        } else if (type == Bound.class) {
            value = context.bound();
        }
        if (value == null) {
            throw new IllegalStateException(name + " names a " + type.getSimpleName()
                + " and the refusal carries none");
        }
        return value;
    }
}
