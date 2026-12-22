/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.fixture.ServicePrivateVerbFixture;
import ai.kumbuka.worklist.surface.VerbSurface;
import ai.kumbuka.worklist.surface.VerbSurfaceSpecification;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard on the verb names, in both directions.
 *
 * <h2>What it holds, and why a guard is needed for a name</h2>
 *
 * The platform carries ONE verb vocabulary across its services, and this
 * store's public methods are the words of it that this scheme carries — spelled
 * identically, not mapped. Identity is the whole mechanism: it makes the
 * caller-facing surface the union of the transitions rather than their sum, and
 * it is what lets the address say which service is meant instead of the verb.
 *
 * <p>A name has no compiler and no runtime behind it. Renaming {@code update}
 * to something service-private breaks nothing, compiles, passes every other
 * test in this repository, and is discovered only by the next reader who
 * assumed the shared meaning. That is precisely the class of defect a probe
 * has to carry, because nothing else will.
 *
 * <p>This is not hypothetical here. An earlier build of {@link ItemService}
 * carried six deliberately service-private names, chosen to satisfy a rule
 * that no verb name exist in two services. That rule is retired; the names
 * outlived it by a sprint. This guard exists so the second drift is loud.
 *
 * <h2>Why the expectation is transcribed and not derived</h2>
 *
 * {@link #PLATFORM_VOCABULARY} and {@link #CARRIED_BY_THIS_SCHEME} are written
 * out by hand, from the ratified catalogue. Deriving either from
 * {@code ItemService} would produce a test that agrees with whatever the class
 * says — internally consistent and evidence of nothing. A transcription can
 * disagree with the code, which is the only property that makes it a probe.
 *
 * <p>The cost is that the catalogue and this list can drift apart, and that is
 * the honest trade: this file is the place where the platform vocabulary
 * enters this repository, and it is one edit to keep it current.
 *
 * <h2>Both directions, and why neither alone is enough</h2>
 *
 * A verb too FEW — a method reverted to a service-private name, or removed —
 * is the drift this exists against. A verb too MANY is the other half: a new
 * public method invented under some name nobody checked is how a
 * service-private vocabulary grows back one method at a time. The set
 * comparison catches both and names the offender either way.
 *
 * <p>Runs as a plain unit test: reflection over one class, no database.
 */
class VerbVocabularyGuardTest {

    /**
     * The platform verb set, transcribed from section 2 of the catalogue, and
     * the two tag verbs sprint/210 adds to it for worklist, dispatch and
     * memory alike, {@code book}, the call on an item that records in its
     * fulfilment ledger what an instance reported against its criteria, the
     * transitions of an item beside {@code close} (REA-0011 D1):
     * {@code submit}, {@code discard}, {@code start} and {@code return}, and
     * {@code addendum}, the append-only text on an item whose content is
     * frozen, from the same line of the same decision (REA-0011 D1, D13).
     *
     * <p>Thirty-six, grouped as the catalogue groups them. Its purpose here
     * is narrow and it is not the main assertion: it catches a name that was
     * added to {@link #CARRIED_BY_THIS_SCHEME} without being a platform verb
     * at all. Without it, a fantasy name added in both places at once would
     * pass, and the guard would be a check that a list matches itself.
     */
    private static final Set<String> PLATFORM_VOCABULARY = Set.of(
        // Object lifecycle
        "create", "read", "update", "append", "withdraw", "query",
        // Commitment gates
        "send", "accept",
        // Work assignment
        "claim", "claim_next", "release",
        // Termination
        "close", "consume", "abandon", "block", "resume",
        // Graph
        "relate", "unrelate",
        // Planning
        "plan", "unplan", "advance",
        // Scheme-specific and platform
        "digest", "scopes", "validate",
        // Tags (sprint/210): a scope's vocabulary, attached to an object
        "tag_attach", "tag_detach",
        // The fulfilment ledger: a new transition gets a verb of its own
        "book",
        // The lifecycle of an item (REA-0011 D1, TAR-0002 B20): the
        // transitions beside close, each a verb of its own
        "submit", "discard", "start", "return",
        // The addendum of an item (REA-0011 D1, D13): an append-only text
        // beside its frozen content, a verb of its own
        "addendum",
        // The item types of a scope and the versions of their schemas
        // (REA-0019 D7): define and activate as the dispatch service carries
        // them for a selector, and the declaration of a type by its own call
        "type_declare", "define", "activate",
        // The history of a control field of an item (REA-0019 D7): the acts
        // that wrote it, read under the read permission of the item
        "history");

    /**
     * The verbs each service of this scheme carries TODAY, and therefore
     * exactly the public methods each of those classes has.
     *
     * <p>The scheme is six services and not one, because the platform
     * carries ONE vocabulary and it is the ADDRESS that says which object is
     * meant: {@code update} on an iteration and {@code update} on a
     * membership are the same word aimed at two different things, and in Java
     * two methods of one name taking the same arguments are one method. So
     * the guard holds each address separately rather than pooling them —
     * pooling would let a verb move from one service to another unnoticed,
     * which is the drift it exists against wearing a different hat.
     *
     * <p>{@code close} sits on {@link ItemService} as on the two planning
     * objects: an item's phase moves through the transitions {@code submit},
     * {@code discard}, {@code start}, {@code return} and {@code close}
     * (REA-0011 D1), and its status within a phase through {@code update}.
     *
     * <p>The claim family -- {@code claim}, {@code release}, {@code claim_next}
     * -- and the item verbs {@code accept} and {@code withdraw} left this
     * scheme's surface with the target cut of the work surface, and no answer
     * carries a lease. They are platform verbs still, and no class of this
     * scheme carries them.
     *
     * <p>{@code relate}, {@code unrelate} and {@code validate} sit on
     * {@link ItemService}: the graph edges the first two move are stored
     * alongside the items in {@code item_relation}, and the cross-item
     * consistency the third walks is the scope's item graph. A separate
     * relation service would put the walker in one place and the edge
     * insertion in another, and it is the same domain either way.
     */
    private static final Map<Class<?>, Set<String>> CARRIED_BY_THIS_SCHEME = Map.of(
        ItemService.class,
        Set.of("create", "read", "update", "query", "relate", "unrelate", "validate",
            "submit", "discard", "start", "return", "close", "history"),

        MilestoneService.class,
        Set.of("create", "read", "update", "query", "close"),

        IterationService.class,
        Set.of("create", "read", "update", "query", "close", "advance"),

        // `plan` and `unplan` sit here rather than on the iteration because
        // what they write is the membership row. The reorder goes the other
        // way, and for the same reason: it writes the iteration's whole
        // sequence under the iteration's one token.
        MembershipService.class,
        Set.of("plan", "unplan", "update", "read", "query"),

        // No `query`: one row per scope is not something a scope-addressed
        // call enumerates.
        ScopeSettingService.class,
        Set.of("create", "read", "update"),

        // The tags of an item: the assignment has its own table, and the
        // vocabulary is the platform's, read through its view.
        TagService.class,
        Set.of("tag_attach", "tag_detach"),

        // The fulfilment ledger of an item: a table of its own beside the
        // item, written by `book` alone.
        FulfilmentService.class,
        Set.of("book"),

        // The addenda of an item: a table of its own beside the item,
        // append-only, written by `addendum` alone.
        AddendumService.class,
        Set.of("addendum"));

    /**
     * The public methods of the verb surface that are not verbs.
     *
     * <p>Enumerated rather than filtered by a rule, so that adding one is a
     * decision somebody wrote down. A rule — "anything ending in Membership" —
     * would silently admit the next method that happened to match it.
     */
    private static final Set<String> SURFACE_MECHANICS = Set.of(
        "read_membership", "update_membership", "uncarried", "unbuilt",
            "require_visible");

    /** Every verb the scheme carries, across all five addresses. */
    private static Set<String> everythingCarried() {
        return CARRIED_BY_THIS_SCHEME.values().stream()
            .flatMap(Set::stream)
            .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
    }

    /**
     * Nothing may be claimed as carried that the platform does not have.
     *
     * <p>The check that keeps the main assertion from being self-referential.
     */
    @Test
    void every_verb_this_scheme_claims_to_carry_is_a_platform_verb() {
        assertThat(PLATFORM_VOCABULARY)
            .as("a verb this scheme carries is one of the platform's thirty-six. A name "
                + "that is not in that set is a service-private verb wearing the "
                + "vocabulary's clothes, and adding it here as well as to the class "
                + "would make this whole guard a list compared with itself")
            .containsAll(everythingCarried());
    }

    /**
     * The invariant: the public methods ARE the carried verbs. Exactly.
     *
     * <p>Compared as sets rather than as two containment checks, so that the
     * failure names what is extra and what is missing in one message. A caller
     * fixing one direction at a time is a caller running the suite twice to
     * learn what one run could have said.
     */
    @Test
    void the_public_methods_of_each_service_are_exactly_the_verbs_it_carries() {
        for (Map.Entry<Class<?>, Set<String>> service : CARRIED_BY_THIS_SCHEME.entrySet()) {
            assertThat(publicVerbsOf(service.getKey()))
                .as("the public methods of %s are the platform verbs it carries, spelled "
                    + "identically — %s. A method missing from that set is a verb drifted "
                    + "back to a service-private name, which breaks nothing and is found "
                    + "by nobody; a method beyond it is a service-private vocabulary "
                    + "growing back one method at a time",
                    service.getKey().getSimpleName(), new TreeSet<>(service.getValue()))
                .isEqualTo(new TreeSet<>(service.getValue()));
        }
    }

    // =======================================================================
    // The same guard, one layer out: the verb surface and its specification
    // =======================================================================

    /**
     * The specification claims nothing the platform does not have.
     *
     * <p>The surface's conformance probe checks that every one of the
     * twenty-four is placed in a class and that the routing table agrees with
     * the placement. What it cannot check is whether the words in that file are
     * the platform's words at all — it would be reading its own transcription
     * back. This assertion is the join between the two transcriptions, and it is
     * the reason a fantasy verb cannot be added to both and pass.
     */
    @Test
    void every_verb_the_specification_places_is_a_platform_verb() {
        assertThat(PLATFORM_VOCABULARY)
            .as("the verb surface's specification is transcribed from the same catalogue "
                + "as the list above, in another file and for another purpose. A name in "
                + "one and not the other is a transcription that has drifted, and the "
                + "surface is where it would reach a caller")
            .containsAll(VerbSurfaceSpecification.everyVerb());
    }

    /**
     * The public methods of the verb surface are the carried verbs, and the
     * named exceptions are named.
     *
     * <p>The same invariant as the one above, at the layer where a caller meets
     * it. A verb dropped from the surface is a verb no caller can reach however
     * carefully the domain still carries it; a public method beyond the set is a
     * capability the specification does not describe.
     *
     * <p>Four names are not verbs and are listed rather than pattern-matched
     * away. {@code read_membership} and {@code update_membership} are the same
     * two verbs at the address that grows a segment — Java cannot spell one name
     * twice with different parameters here, and a membership is addressed under
     * its iteration rather than as a view of its own. {@code uncarried} and
     * {@code unbuilt} are how the two classes of non-acting verb are refused;
     * they are the surface's own vocabulary for saying no, not acts of their
     * own. {@code require_visible} is the scope stage alone, which an adapter
     * runs before it refuses an argument so that a stranger still meets
     * NOT_FOUND first (DEC-0042); it acts on nothing either.
     */
    @Test
    void the_public_methods_of_the_verb_surface_are_the_carried_verbs() {
        Set<String> expected = new TreeSet<>(
            VerbSurfaceSpecification.verbsOf(VerbSurfaceSpecification.CARRIED));
        expected.addAll(SURFACE_MECHANICS);

        assertThat(publicVerbsOf(VerbSurface.class))
            .as("the verb surface offers the carried verbs and the two refusals, and "
                + "nothing else. A method beyond this set is an act with no row in the "
                + "specification; one missing is a row with no act — %s", expected)
            .isEqualTo(expected);
    }

    /**
     * The shared base of the planning services carries no verb of its own.
     *
     * <p>{@code PlanningService} holds the mechanics all four planning
     * addresses need, and every one of them is protected. If a helper there
     * slipped out as public it would be a verb on four services at once,
     * invisible to the assertion above — {@code getDeclaredMethods} does not
     * see inherited methods, so the per-service check cannot catch it. This
     * is the one place that can.
     */
    @Test
    void the_shared_planning_base_carries_no_verb_of_its_own() {
        assertThat(publicVerbsOf(PlanningService.class))
            .as("PlanningService is mechanics and not vocabulary. A public method there "
                + "is a verb every planning service inherits without declaring, and the "
                + "per-service check above reads declared methods only — so it would not "
                + "see it")
            .isEmpty();
    }

    /**
     * The public instance methods of a class, as verb names on the wire.
     *
     * <p>Static and synthetic methods are out: a static method reaches no
     * entity manager and is not a verb, and synthetic ones are the compiler's
     * and the coverage agent's rather than anybody's vocabulary.
     */
    private static Set<String> publicVerbsOf(Class<?> clazz) {
        Set<String> verbs = new TreeSet<>();
        for (Method method : clazz.getDeclaredMethods()) {
            int modifiers = method.getModifiers();
            if (!Modifier.isPublic(modifiers) || Modifier.isStatic(modifiers)
                || method.isSynthetic() || method.isBridge()) {
                continue;
            }
            verbs.add(wireNameOf(method.getName()));
        }
        return verbs;
    }

    /**
     * A Java method name as the vocabulary spells it.
     *
     * <p>Two platform verbs are no Java method name as they are spelled:
     * {@code claim_next}, written {@code claimNext}, and {@code return}, a
     * keyword of Java, written with one trailing underscore,
     * {@code return_}. The mapping undoes both: an upper-case letter becomes
     * an underscore and the lower-case letter, and one trailing underscore
     * is dropped. Without it this guard would be red against a correctly
     * named method, and the run that met it would be tempted to loosen the
     * guard rather than add the mapping.
     */
    private static String wireNameOf(String methodName) {
        String name = methodName.endsWith("_")
            ? methodName.substring(0, methodName.length() - 1) : methodName;
        StringBuilder wire = new StringBuilder();
        for (char c : name.toCharArray()) {
            if (Character.isUpperCase(c)) {
                wire.append('_').append(Character.toLowerCase(c));
            } else {
                wire.append(c);
            }
        }
        return wire.toString();
    }

    /**
     * The red state, observed on every build.
     *
     * <p>Without it the assertion above is a comparison that happens to come
     * out equal, and nothing distinguishes that from a reflection helper that
     * has stopped seeing methods at all — which would make the guard pass on
     * a class with no verbs left. {@code ServicePrivateVerbFixture} carries one
     * correctly spelled verb and one service-private name, and the SAME
     * detection the assertion above uses is required to tell them apart.
     */
    @Test
    void the_guard_reports_a_service_private_name_where_a_verb_belongs() {
        Set<String> found = publicVerbsOf(ServicePrivateVerbFixture.class);

        assertThat(found)
            .as("RED STATE, observed: the fixture carries a service-private name, and "
                + "the detection must surface it. An empty or partial result here would "
                + "mean the assertion above is comparing two things it never read")
            .contains("register_intake");

        assertThat(PLATFORM_VOCABULARY)
            .as("RED STATE, observed: and that name must not be a platform verb — "
                + "otherwise the guard would be watching a violation that is not one")
            .doesNotContain("register_intake");

        assertThat(found)
            .as("RED STATE, observed: the same detection must still recognise the verb "
                + "that IS spelled correctly, or it would report every method and say "
                + "nothing about vocabulary")
            .contains("read");
    }

    /**
     * The list above is not a tally of the catalogue's own count — it IS one,
     * and the count is load-bearing enough to say out loud.
     *
     * <p>Twenty-four is the number after the two reductions the catalogue
     * records: the draw-candidate read folded into {@code query}, and the two
     * failure verbs folded into {@code abandon}. Sprint/210 adds the two tag
     * verbs, which three services carry with one semantics, the fulfilment
     * ledger adds {@code book}, the lifecycle of an item adds
     * {@code submit}, {@code discard}, {@code start} and {@code return}
     * (REA-0011 D1), and the addendum of an item adds {@code addendum}
     * (REA-0011 D1, D13), and the item types and their schemas add
     * {@code type_declare}, {@code define} and {@code activate} (REA-0019 D7),
     * and the history of a control field adds {@code history} (REA-0019 D7),
     * so thirty-six. A transcription that had quietly picked up a
     * thirty-seventh would be a transcription of something else.
     */
    @Test
    void the_transcribed_vocabulary_is_the_thirty_six_the_catalogue_settled_on() {
        assertThat(PLATFORM_VOCABULARY)
            .as("the catalogue settles on twenty-four verbs after two reductions, "
                + "sprint/210 adds tag_attach and tag_detach, the fulfilment ledger adds "
                + "book, the lifecycle of an item adds submit, discard, start and return, "
                + "the addendum of an item adds addendum, and the item types add "
                + "type_declare, define and activate, and the history of a control field adds "
                + "history. A different count here means this transcription is of a "
                + "different revision than the one that was ratified")
            .hasSize(36);
    }

    /**
     * The names are wire names, and a wire name is lower case and unspaced.
     *
     * <p>Cheap, and it catches the transcription slip that would otherwise be
     * invisible: a verb written {@code claimNext} in the list above would
     * never match a method, and the failure would read as a missing method
     * rather than as a mistyped expectation.
     */
    @Test
    void every_transcribed_verb_is_spelled_as_a_wire_name() {
        List<String> malformed = PLATFORM_VOCABULARY.stream()
            .filter(verb -> !verb.equals(verb.toLowerCase(java.util.Locale.ROOT))
                || verb.isBlank())
            .sorted()
            .toList();

        assertThat(malformed)
            .as("a verb of the vocabulary is spelled as it travels: lower case, words "
                + "joined by underscores. A camel-cased entry here would fail against a "
                + "correctly named method and the message would blame the code")
            .isEmpty();
    }
}
