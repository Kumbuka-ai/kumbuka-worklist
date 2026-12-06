/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.architecture;

import ai.kumbuka.security.quarkus.ScopePermission;
import ai.kumbuka.security.quarkus.ScopelessPermission;
import ai.kumbuka.security.quarkus.conformance.CatalogueEntry;
import ai.kumbuka.security.quarkus.conformance.FacadeConformanceGuard;
import ai.kumbuka.security.quarkus.conformance.Offence;
import ai.kumbuka.security.quarkus.conformance.ScopeBinding;
import ai.kumbuka.worklist.surface.ScopeEntrance;
import io.quarkus.security.PermissionsAllowed;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every declared door into a scope declares the permission the catalogue gives
 * its verb at its view and the scope it addresses, no public method of the
 * doors is left undeclared, and no way into the domain passes them: the
 * binding's facade conformance guard, run over the one class every verb passes
 * through, and a check of the tree that nothing else reaches the scope.
 *
 * <p>The facade is {@link ScopeEntrance}: both adapters reach a verb only
 * through the verb surface, and the verb surface opens exactly one door of it
 * per call before anything about the scope is read. The door hands out the
 * scope's technical identity, which every domain call takes; the second test
 * below holds that no other class of the main tree reaches the scope
 * directory, so the identity comes from nowhere else.
 *
 * <p>The expectation is {@link #CATALOGUE}, written here row by row from the
 * permission catalogue at the commit {@code PermissionCatalogueTest} names
 * (A.3.3, N2, N4, N5), with the two decisions the catalogue leaves open
 * written beside it -- {@code book}, built after the catalogue, and the paths
 * that only refuse -- and never read from the declarations:
 *
 * <ul>
 *   <li>{@code read}, {@code query}, {@code validate}, every selector, and the
 *       read of a membership: {@code worklist.view.read};</li>
 *   <li>{@code create} with {@code item}: {@code worklist.item.create};</li>
 *   <li>{@code create} with {@code iteration} or {@code milestone}:
 *       {@code worklist.plan.create};</li>
 *   <li>{@code update} of an item, {@code relate}, {@code unrelate}:
 *       {@code worklist.item.update};</li>
 *   <li>{@code update} of an iteration or a milestone, {@code plan},
 *       {@code unplan}, {@code advance}, the update of a membership:
 *       {@code worklist.plan.update};</li>
 *   <li>{@code close} of an iteration or a milestone:
 *       {@code worklist.plan.close};</li>
 *   <li>{@code tag_attach}, {@code tag_detach}: {@code worklist.item.tag};</li>
 *   <li>{@code book}: {@code worklist.item.update} -- an entry of the item's
 *       fulfilment ledger is an update of the item (N2, N4);</li>
 *   <li>until each transition has a permission of its own (REA-0011 S15):
 *       {@code submit}, {@code start}, {@code return}, {@code close} with
 *       {@code item} and {@code addendum}: {@code worklist.item.update};
 *       {@code discard}: {@code worklist.item.withdraw};</li>
 *   <li>the administration surface of a scope's vocabulary, REST under
 *       {@code /api/{scope}/admin}, its reads and its writes:
 *       {@code worklist.vocabulary.manage};</li>
 *   <li>the paths that only refuse -- a verb a view or the scheme does not
 *       carry, {@code close} on a workstream among them, a verb not
 *       built, and the visibility of a scope before an argument is refused:
 *       {@code worklist.view.read}.</li>
 * </ul>
 *
 * <p>Every door addresses the scope through its argument {@code scope}.
 *
 * <p>A public method added to the class without a declaration and a row is
 * reported here, and refused at run time by the binding as well.
 */
class FacadeConformanceTest {

    private static final ScopeBinding SCOPE = new ScopeBinding.Scope("scope");

    private static final String VIEW_READ = "worklist.view.read";
    private static final String ITEM_CREATE = "worklist.item.create";
    private static final String ITEM_UPDATE = "worklist.item.update";
    private static final String ITEM_WITHDRAW = "worklist.item.withdraw";
    private static final String ITEM_TAG = "worklist.item.tag";
    private static final String PLAN_CREATE = "worklist.plan.create";
    private static final String PLAN_UPDATE = "worklist.plan.update";
    private static final String PLAN_CLOSE = "worklist.plan.close";
    private static final String VOCABULARY_MANAGE = "worklist.vocabulary.manage";

    static final List<CatalogueEntry> CATALOGUE = List.of(
        row("read", VIEW_READ),
        row("query", VIEW_READ),
        row("validate", VIEW_READ),
        row("readMembership", VIEW_READ),
        row("createItem", ITEM_CREATE),
        row("createIteration", PLAN_CREATE),
        row("createMilestone", PLAN_CREATE),
        row("updateItem", ITEM_UPDATE),
        row("relate", ITEM_UPDATE),
        row("unrelate", ITEM_UPDATE),
        row("book", ITEM_UPDATE),
        row("addendum", ITEM_UPDATE),
        row("submit", ITEM_UPDATE),
        row("start", ITEM_UPDATE),
        row("returnItem", ITEM_UPDATE),
        row("closeItem", ITEM_UPDATE),
        row("discard", ITEM_WITHDRAW),
        row("updateIteration", PLAN_UPDATE),
        row("updateMilestone", PLAN_UPDATE),
        row("updateMembership", PLAN_UPDATE),
        row("plan", PLAN_UPDATE),
        row("unplan", PLAN_UPDATE),
        row("advance", PLAN_UPDATE),
        row("closeIteration", PLAN_CLOSE),
        row("closeMilestone", PLAN_CLOSE),
        row("tagAttach", ITEM_TAG),
        row("tagDetach", ITEM_TAG),
        row("readVocabulary", VOCABULARY_MANAGE),
        row("keepVocabulary", VOCABULARY_MANAGE),
        row("uncarried", VIEW_READ),
        row("unbuilt", VIEW_READ),
        row("requireVisible", VIEW_READ));

    private static CatalogueEntry row(String method, String permission) {
        return new CatalogueEntry(ScopeEntrance.class, method, permission, SCOPE);
    }

    @Test
    void every_door_declares_the_permission_and_scope_of_its_row() {
        assertThat(FacadeConformanceGuard.offences(List.of(ScopeEntrance.class), CATALOGUE))
            .as("each door declares the permission the catalogue gives its verb at its view "
                + "and the scope it addresses, and the binding decides both before the door "
                + "opens. Declare the door, or give it a row of the catalogue through the "
                + "order that changes it")
            .isEmpty();
    }

    /**
     * The scope a domain call takes comes from a declared door and from
     * nowhere else: no class of the main tree but the doors and the facts of
     * a call names the scope directory.
     */
    @Test
    void no_class_but_the_doors_and_the_facts_reaches_the_scope_directory() {
        assertThat(directoryReaders(mainSources()))
            .as("a class that asks the scope directory itself holds a scope no door opened, "
                + "and a domain call made with it passes no declared permission. Reach the "
                + "scope through a door of ScopeEntrance")
            .isEmpty();
    }

    /**
     * The red state, observed on every build: a planted facade wrong in every
     * way the guard exists for, held against rows of its own, and a planted
     * tree in which a second class reaches the directory.
     */
    @Test
    void the_checks_report_each_offence_they_exist_for() {
        List<CatalogueEntry> rows = List.of(
            new CatalogueEntry(PlantedEntrance.class, "read", VIEW_READ, SCOPE),
            new CatalogueEntry(PlantedEntrance.class, "createItem", ITEM_CREATE, SCOPE),
            new CatalogueEntry(PlantedEntrance.class, "plan", PLAN_UPDATE, SCOPE),
            new CatalogueEntry(PlantedEntrance.class, "closeIteration", PLAN_CLOSE, SCOPE));

        assertThat(FacadeConformanceGuard.offences(List.of(PlantedEntrance.class), rows).stream()
                .map(offence -> offence.method() + " " + offence.kind()).toList())
            .as("RED STATE, observed: a new door without a declaration and a row, a door "
                + "declaring another permission, one binding no scope, and a row no door "
                + "answers to are each reported")
            .containsExactlyInAnyOrder(
                "freshVerb " + Offence.Kind.UNDECLARED,
                "freshVerb " + Offence.Kind.NOT_IN_CATALOGUE,
                "createItem " + Offence.Kind.WRONG_PERMISSION,
                "plan " + Offence.Kind.WRONG_SCOPE_BINDING,
                "closeIteration " + Offence.Kind.ROW_WITHOUT_METHOD);

        assertThat(directoryReaders(Map.of(
                "surface.ScopeEntrance", "class ScopeEntrance { ScopeDirectory scopes; }",
                "surface.VerbSurface", "class VerbSurface { ScopeDirectory scopes; }",
                "platform.ScopeDirectory", "class ScopeDirectory { }",
                "surface.Documented", "/** ScopeDirectory, named in a comment. */ class D { }")))
            .as("RED STATE, observed: a verb surface that holds the directory itself is "
                + "reported, the doors, the directory and a mention in a comment are not")
            .containsExactly("surface.VerbSurface");
    }

    // -----------------------------------------------------------------------

    /** The classes that may name the scope directory: the doors, the facts, itself. */
    private static final List<String> DIRECTORY_HOLDERS = List.of("surface.ScopeEntrance",
        "platform.CommunityCallFacts", "platform.ScopeDirectory");

    private static final Pattern DIRECTORY = Pattern.compile("\\bScopeDirectory\\b");

    /** Every class of a tree, by its name below the service root, that names the directory. */
    static List<String> directoryReaders(Map<String, String> sources) {
        List<String> readers = new ArrayList<>();
        sources.forEach((name, source) -> {
            if (!DIRECTORY_HOLDERS.contains(name)
                    && DIRECTORY.matcher(SourceTree.code(source)).find()) {
                readers.add(name);
            }
        });
        return readers.stream().sorted().toList();
    }

    private static Map<String, String> mainSources() {
        Path root = SourceTree.root("main");
        Map<String, String> sources = new java.util.TreeMap<>();
        for (Path file : SourceTree.files(root)) {
            String fqcn = SourceTree.fqcn(root, file);
            sources.put(fqcn.substring(SourceTree.BASE.length() + 1), SourceTree.text(file));
        }
        assertThat(sources).as("the doors must be found, or the check walks the wrong tree")
            .containsKey("surface.ScopeEntrance");
        return sources;
    }

    /** A facade wrong in every way the guard exists for, and right in one. */
    static final class PlantedEntrance {

        @PermissionsAllowed(value = VIEW_READ, permission = ScopePermission.class,
            params = "scope")
        public String read(String subject, String scope) {
            return subject + scope;
        }

        @PermissionsAllowed(value = PLAN_CREATE, permission = ScopePermission.class,
            params = "scope")
        public String createItem(String subject, String scope) {
            return subject + scope;
        }

        @PermissionsAllowed(value = PLAN_UPDATE + ":none", permission = ScopelessPermission.class)
        public String plan(String subject, String scope) {
            return subject + scope;
        }

        public String freshVerb(String subject, String scope) {
            return subject + scope;
        }
    }
}
