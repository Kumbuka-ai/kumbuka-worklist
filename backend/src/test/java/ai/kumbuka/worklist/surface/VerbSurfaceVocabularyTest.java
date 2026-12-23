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
import ai.kumbuka.worklist.adapter.rest.CustomMethod;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The verb vocabulary of this surface as the specification places it: the
 * colon verbs of the routing table, the class each verb sits in, and the
 * projection onto the assistant surface.
 *
 * <p>The closure and coverage of the built routes against
 * {@code verb-surface.tsv} and {@code administration-surface.tsv} is the kit's
 * {@code VerbSurfaceConformanceProbe}. What stays here is what the probe does
 * not read: the colon verbs, which are routed from a table rather than by the
 * framework, the placing of every verb of the vocabulary in exactly one class,
 * and the tools the MCP exposition declares.
 *
 * <h2>The expectation is not derived from the code</h2>
 *
 * It is read from {@code verb-surface.tsv}, transcribed from the dispatch and
 * from the ratified concept documents. A probe that read its expectation out of
 * the thing it probes asserts that one copy equals itself.
 */
class VerbSurfaceVocabularyTest {

    /**
     * The verb set is thirty-six: the catalogue's twenty-four, after its two
     * reductions, the two tag verbs of sprint/210, {@code book}, the call of
     * the fulfilment ledger, the four transitions of an item beside
     * {@code close} (REA-0011 D1): {@code submit}, {@code discard},
     * {@code start} and {@code return}, {@code addendum} (REA-0011 D1,
     * D13), the three calls of the item types, {@code type_declare},
     * {@code define} and {@code activate} (REA-0019 D7), and {@code history},
     * the read of the acts that wrote a control field (REA-0019 D7). Five of
     * them left this scheme's surface with its target cut, so the
     * specification places thirty-one.
     */
    private static final int PLACED = 31;

    /** The five verbs that left the surface: no class of the specification names them. */
    private static final List<String> RETIRED =
        List.of("accept", "withdraw", "claim", "release", "claim_next");

    // =======================================================================
    // Coverage and closure, on the colon verbs
    // =======================================================================

    /**
     * The colon verbs are routed from a table rather than by the framework, so
     * the table is where coverage and closure are checked for them.
     *
     * <p>Both directions in one assertion, deliberately: a verb in the table and
     * not in the specification is an undeclared act, and a verb in the
     * specification and not in the table is one no path reaches — and for an
     * uncarried verb "no path reaches it" means a 405 about a spelling where a
     * category error belongs.
     */
    @Test
    void the_colon_verbs_are_exactly_the_specified_ones_at_each_depth() {
        assertThat(tableVerbs(CustomMethod.Depth.ITEM))
            .as("the item-depth custom methods must be the specified ones exactly. One too "
                + "many is a route nobody declared; one too few is a verb no caller can "
                + "reach")
            .containsExactlyInAnyOrderElementsOf(VerbSurfaceSpecification.colonVerbsAt("item"));

        assertThat(tableVerbs(CustomMethod.Depth.COLLECTION))
            .as("and at collection depth, where the only declarable set semantics is "
                + "exactly one")
            .containsExactlyInAnyOrderElementsOf(
                VerbSurfaceSpecification.colonVerbsAt("collection"));
    }

    /**
     * A verb's class in the routing table is the one the specification gives it.
     *
     * <p>The three classes are answered with three different statuses, and which
     * one a caller gets is the whole content of the refusal. A verb that drifted
     * from unbuilt to uncarried would tell every caller that the act does not
     * exist in this scheme — which is false, and is exactly the kind of false
     * that gets designed around rather than reported.
     */
    @Test
    void every_colon_verb_is_in_the_class_the_specification_puts_it_in() {
        for (CustomMethod method : CustomMethod.values()) {
            assertThat(specifiedClassOf(method.verb()))
                .as("'%s' is %s in the routing table, and the specification is what "
                    + "decides that", method.verb(), method.kind())
                .isEqualTo(classNameOf(method.kind()));
        }
    }

    /**
     * The split has to survive an address that grows segments.
     *
     * <p>Split at the last colon rather than the first: the address part is the
     * thing that may grow and the verb is the thing that may not, so a
     * first-colon split would let a membership's second segment shadow the verb.
     */
    @Test
    void the_verb_is_split_off_the_end_and_not_off_the_front() {
        CustomMethod.Split split = CustomMethod
            .split("a:b/27:close", CustomMethod.Depth.ITEM)
            .orElseThrow();

        assertThat(split.address()).isEqualTo("a:b/27");
        assertThat(split.method()).isEqualTo(CustomMethod.CLOSE);
    }

    @Test
    void a_segment_with_no_colon_carries_no_verb_at_all() {
        assertThat(CustomMethod.split("562", CustomMethod.Depth.ITEM))
            .as("a plain address is not a malformed verb, and the two must not be answered "
                + "the same way")
            .isEmpty();
    }

    // =======================================================================
    // The vocabulary the specification transcribes
    // =======================================================================

    /**
     * Every verb of the vocabulary that stays on this surface is accounted
     * for, in exactly one class, and the five that left it are named in none.
     *
     * <p>This is what makes the file a decision record rather than a route list.
     * A verb nobody put in a class is a verb nobody decided about, and the
     * surface would answer it with whatever its default happened to be.
     */
    @Test
    void the_specification_places_every_verb_of_the_vocabulary_in_exactly_one_class() {
        List<String> named = VerbSurfaceSpecification
            .of(VerbSurfaceSpecification.CARRIED, VerbSurfaceSpecification.UNCARRIED,
                VerbSurfaceSpecification.UNBUILT, VerbSurfaceSpecification.PLATFORM)
            .stream()
            .map(VerbSurfaceSpecification.Row::verb)
            .distinct()
            .toList();

        assertThat(named)
            .as("the catalogue settles on twenty-four verbs after two reductions, sprint/210 "
                + "adds the two tag verbs, the fulfilment ledger adds book, the lifecycle of "
                + "an item adds submit, discard, start and return, the addendum adds addendum, "
                + "the item types add type_declare, define and activate, the history of a "
                + "control field adds history, "
                + "and of the thirty-six the thirty-one that stay are either carried, refused "
                + "by name, "
                + "declared-but-unbuilt, or the platform's")
            .hasSize(PLACED)
            .doesNotContainAnyElementsOf(RETIRED);

        for (String verb : named) {
            assertThat(classesOf(verb))
                .as("'%s' must sit in exactly one class: two classes would mean two "
                    + "different answers to one call", verb)
                .hasSize(1);
        }
    }

    // =======================================================================
    // The MCP projection
    // =======================================================================

    @Test
    void the_mcp_exposition_declares_exactly_the_carried_verbs() {
        // A tool is named worklist_<verb> (C4.2), written here and not read
        // from the service.
        Set<String> carried = VerbSurfaceSpecification.verbsOf(VerbSurfaceSpecification.CARRIED)
            .stream().map(verb -> "worklist_" + verb)
            .collect(Collectors.toCollection(LinkedHashSet::new));

        Set<String> declared = tools().stream()
            .map(ToolPayload::name)
            .collect(Collectors.toCollection(LinkedHashSet::new));

        assertThat(declared)
            .as("MCP omits and never adds, and today there is no declared omission — so the "
                + "tool list is the carried verb set exactly. A tool with no verb behind it "
                + "would be an addition, and a verb with no tool would be an omission "
                + "nobody declared")
            .containsExactlyInAnyOrderElementsOf(carried);
    }

    /**
     * The tool list carries no call of the administration surface (C4.8,
     * REA-0011 S4 acceptance): no tool is named after one of its calls, and
     * the tool list is the carried verb set exactly, as before the surface
     * existed (the assertion above).
     */
    @Test
    void the_mcp_exposition_names_no_call_of_the_administration_surface() {
        Set<String> declared = tools().stream()
            .map(ToolPayload::name)
            .collect(Collectors.toCollection(LinkedHashSet::new));

        assertThat(administrationTools(declared))
            .as("an agent working a scope cannot change the scope's model through the "
                + "surface it works on (TAR-0002 B13, D5): a tool named after a call of the "
                + "administration surface is that change")
            .isEmpty();
    }

    /** The tool names that name a call of the administration surface. */
    static List<String> administrationTools(Set<String> toolNames) {
        Set<String> calls = AdministrationSurfaceSpecification.calls();
        return toolNames.stream()
            .filter(name -> name.startsWith("worklist_")
                && calls.contains(name.substring("worklist_".length())))
            .toList();
    }

    @Test
    void every_mcp_tool_declares_a_closed_argument_schema() {
        for (ToolPayload tool : tools()) {
            assertThat(tool.inputSchema().additionalProperties())
                .as("the schema of '%s' must close additionalProperties: an argument the "
                    + "surface does not know is one a caller believes in, and accepting it "
                    + "silently is how a client comes to depend on a field nobody reads",
                    tool.name())
                .isFalse();
        }
    }

    /**
     * {@code query} answers on every view, so its {@code selector} names every
     * view. RED STATE, observed 2026-10-12 on {@code e86e373}: it named item,
     * iteration and milestone, and a caller reading the tool would not know the
     * workstream view can be listed at all.
     *
     * <p>The views are listed here, not read from {@code Selector.VIEWS}: the
     * expectation must not follow the code it checks. It is held against both,
     * so a view taken out of the service turns this red as surely as a view the
     * text leaves out.
     */
    @Test
    void the_query_selector_names_every_view_the_service_lists() {
        List<String> views = List.of("item", "iteration", "milestone", "workstream");
        assertThat(ai.kumbuka.worklist.domain.Selector.VIEWS)
            .as("RED STATE, observed: the service lists exactly these views")
            .containsExactlyElementsOf(views);
        ToolPayload query = tools().stream()
            .filter(tool -> tool.name().equals("worklist_query"))
            .findFirst().orElseThrow();
        String selector = query.inputSchema().properties().get("selector").description();
        assertThat(selector).as("query's selector is described by its own text")
            .isEqualTo("selectorQuery");
        assertThat(argumentText("selectorQuery")).contains(views);
    }

    /**
     * The tools as the declaration builds them, each text standing for the
     * bundle method that words it: the words themselves are Quarkus's to
     * render, and this probe reads the shape.
     */
    private static java.util.List<ToolPayload> tools() {
        return McpTools.declared(named(ai.kumbuka.worklist.surface.ToolDescriptions.class),
            named(ai.kumbuka.worklist.surface.ArgumentDescriptions.class),
            named(ai.kumbuka.worklist.surface.ValueDescriptions.class),
            new CommunitySchemaAdditions());
    }

    private static <T> T named(Class<T> bundle) {
        return bundle.cast(java.lang.reflect.Proxy.newProxyInstance(bundle.getClassLoader(),
            new Class<?>[] {bundle}, (proxy, method, args) -> method.getName()));
    }

    private static String argumentText(String key) {
        java.nio.file.Path direct = java.nio.file.Paths.get("src", "main", "resources",
            "messages", "argument.properties");
        java.nio.file.Path file = java.nio.file.Files.exists(direct) ? direct
            : java.nio.file.Paths.get("backend").resolve(direct);
        java.util.Properties texts = new java.util.Properties();
        try (java.io.Reader in = java.nio.file.Files.newBufferedReader(file)) {
            texts.load(in);
        } catch (java.io.IOException unreadable) {
            throw new java.io.UncheckedIOException(unreadable);
        }
        return texts.getProperty(key);
    }

    // =======================================================================
    // The red state, observed on every build
    // =======================================================================

    /**
     * The depth half of the routing table is handed a verb written at the
     * wrong depth, and must not find it there.
     */
    @Test
    void the_check_reports_a_verb_at_the_wrong_depth() {
        assertThat(VerbSurfaceSpecification.colonVerbsAt("collection"))
            .as("RED STATE, observed: a verb declared at item depth must not be found "
                + "at collection depth, or the depth half of the table would pass on a verb "
                + "written at any depth at all")
            .doesNotContain(CustomMethod.CLOSE.verb());
    }

    /**
     * The tool clause, handed a planted tool named after a call of the
     * administration surface: it must be reported, and the carried tool
     * beside it must not be.
     */
    @Test
    void the_check_reports_a_tool_named_after_an_administration_call() {
        assertThat(administrationTools(new LinkedHashSet<>(List.of(
                "worklist_read", "worklist_declare_status", "worklist_change_settings"))))
            .as("RED STATE, observed: a tool named after a call of the administration "
                + "surface must be reported, and a carried verb must not be")
            .containsExactly("worklist_declare_status", "worklist_change_settings");
    }

    /** The verbs the routing table carries at one depth. */
    private static Set<String> tableVerbs(CustomMethod.Depth depth) {
        return CustomMethod.at(depth).stream()
            .map(CustomMethod::verb)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** The class the specification puts a verb in. */
    private static String specifiedClassOf(String verb) {
        List<String> classes = classesOf(verb);
        assertThat(classes)
            .as("'%s' is in the routing table and the specification must place it", verb)
            .hasSize(1);
        return classes.get(0);
    }

    private static List<String> classesOf(String verb) {
        return VerbSurfaceSpecification.rows().stream()
            .filter(row -> verb.equals(row.verb()))
            .map(VerbSurfaceSpecification.Row::klass)
            .distinct()
            .toList();
    }

    /** The specification's word for a routing-table class. */
    private static String classNameOf(CustomMethod.Kind kind) {
        return switch (kind) {
            case CARRIED -> VerbSurfaceSpecification.CARRIED;
            case UNCARRIED -> VerbSurfaceSpecification.UNCARRIED;
            case UNBUILT -> VerbSurfaceSpecification.UNBUILT;
        };
    }
}
