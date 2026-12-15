/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.domain.ScopeUsage;
import jakarta.enterprise.inject.Vetoed;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The door each call of the administration surface opens (REA-0011 S4
 * acceptance K5, C1.6): a read of the model {@link ScopeEntrance#readVocabulary},
 * every call that writes {@link ScopeEntrance#keepVocabulary}. Both declare
 * {@code worklist.vocabulary.manage}, which the kit's {@code PermissionConformanceProbe}
 * holds; the write door also refuses a locked scope, the read door does not.
 *
 * <p>The expectation is the access column of {@code administration-surface.tsv},
 * written from the order, and not read from the class under test. The calls
 * are the public methods of the surface, each named in snake case, and they
 * must be the calls of the file exactly, so that a call added without a row
 * -- and without a decision about its right -- turns this red.
 *
 * <p>The doors are a stand-in that records the door a call opens and stops
 * the call there: what follows the door is the domain's, and the integration
 * test {@code AdministrationSurfaceIT} runs it against the database. Every
 * call opens its door before it touches anything else, which is what a stop
 * at the door observes.
 *
 * <h2>The red probe</h2>
 *
 * With one writing call opening the read door -- the
 * {@code entrance::keepVocabulary} of {@code declareStatus} turned into
 * {@code entrance::readVocabulary} --
 * {@link #every_call_opens_the_door_its_row_declares} reports
 * {@code declare_status asked read}.
 */
class AdministrationSurfaceTest {

    /** The text every string parameter of a probed call carries. */
    private static final String PROBE = "probe";

    /** Stops a call at the door, once the door it opened is recorded. */
    private static final class Stopped extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /**
     * The doors, recording which is opened and opening none. Vetoed, because
     * the scope of the class it extends is inherited and the integration tests
     * share this tree: it must never become a second bean of the doors.
     */
    @Vetoed
    private static final class RecordingEntrance extends ScopeEntrance {
        final List<String> asked = new ArrayList<>();

        @Override
        public Entered readVocabulary(String subject, String scope) {
            asked.add(AdministrationSurfaceSpecification.READ);
            throw new Stopped();
        }

        @Override
        public Entered keepVocabulary(String subject, String scope) {
            asked.add(AdministrationSurfaceSpecification.ADMINISTER);
            throw new Stopped();
        }
    }

    @Test
    void the_public_calls_of_the_surface_are_the_calls_its_file_declares() {
        assertThat(new TreeSet<>(callsOf(publicCalls())))
            .as("every call of the administration surface is a row of its declaration, "
                + "and every row a call (C1.6)")
            .isEqualTo(new TreeSet<>(AdministrationSurfaceSpecification.calls()));
    }

    @Test
    void every_call_opens_the_door_its_row_declares() {
        assertThat(accessOffences(askedAccess()))
            .as("a read of the model opens the read door of the vocabulary, and every call "
                + "that writes the door that keeps it (K5)")
            .isEmpty();
    }

    /**
     * The red state, observed on every build: a writing call that opened the
     * read door and a read that opened the write door are each reported.
     */
    @Test
    void the_check_reports_a_call_opening_another_door() {
        Map<String, String> planted = new LinkedHashMap<>();
        planted.put("declare_status", AdministrationSurfaceSpecification.READ);
        planted.put("statuses", AdministrationSurfaceSpecification.ADMINISTER);
        planted.put("withdraw_status", AdministrationSurfaceSpecification.ADMINISTER);
        assertThat(accessOffences(planted))
            .as("RED STATE, observed: each call opening a door other than its row's "
                + "must be reported")
            .containsExactly("declare_status asked read", "statuses asked administer");
    }

    /** The calls whose door differs from their row's, as {@code call asked ACCESS}. */
    static List<String> accessOffences(Map<String, String> asked) {
        List<String> offences = new ArrayList<>();
        asked.forEach((call, access) -> {
            String expected = AdministrationSurfaceSpecification
                .callsAsking(AdministrationSurfaceSpecification.READ).contains(call)
                ? AdministrationSurfaceSpecification.READ
                : AdministrationSurfaceSpecification.ADMINISTER;
            if (!access.equals(expected)) {
                offences.add(call + " asked " + access);
            }
        });
        return offences;
    }

    /** Every public call of the surface, invoked once, with the door it opened. */
    private static Map<String, String> askedAccess() {
        Map<String, String> asked = new LinkedHashMap<>();
        for (Method call : publicCalls()) {
            RecordingEntrance entrance = new RecordingEntrance();
            AdministrationSurface surface = new AdministrationSurface();
            surface.entrance = entrance;
            try {
                call.invoke(surface, argumentsFor(call));
            } catch (InvocationTargetException e) {
                assertThat(e.getCause())
                    .as("%s stops at the door, so it opened its door before anything "
                        + "else", call.getName())
                    .isInstanceOf(Stopped.class);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
            assertThat(entrance.asked).as("%s opens one door once", call.getName())
                .hasSize(1);
            asked.put(snake(call.getName()), entrance.asked.get(0));
        }
        assertThat(asked).as("the probe invoked calls at all").isNotEmpty();
        return asked;
    }

    private static List<Method> publicCalls() {
        return Arrays.stream(AdministrationSurface.class.getDeclaredMethods())
            .filter(m -> Modifier.isPublic(m.getModifiers()))
            .filter(m -> !Modifier.isStatic(m.getModifiers()))
            .toList();
    }

    private static List<String> callsOf(List<Method> methods) {
        return methods.stream().map(m -> snake(m.getName())).toList();
    }

    private static String snake(String camel) {
        return camel.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
    }

    /** A well-formed value for each parameter type a call takes. */
    private static final Map<Class<?>, Object> PROBE_VALUES = Map.of(
        String.class, PROBE,
        long.class, 1L,
        int.class, 1,
        Map.class, Map.of(),
        ScopeUsage.Property.class, ScopeUsage.Property.PRIORITY,
        AdministrationSurface.StatusDeclaration.class,
        new AdministrationSurface.StatusDeclaration(PROBE, 1, true, false,
            false, false, false, false, false),
        AdministrationSurface.AttributeDeclaration.class,
        new AdministrationSurface.AttributeDeclaration(PROBE, PROBE, "text", 1, false),
        AdministrationSurface.RelationDeclaration.class,
        new AdministrationSurface.RelationDeclaration(PROBE, false, 1, null));

    /** A well-formed value for each parameter, so that no form check stops the call. */
    private static Object[] argumentsFor(Method call) {
        return Arrays.stream(call.getParameterTypes())
            .map(type -> Optional.ofNullable(PROBE_VALUES.get(type)).orElseThrow(
                () -> new IllegalStateException("no probe value for " + type)))
            .toArray();
    }
}
