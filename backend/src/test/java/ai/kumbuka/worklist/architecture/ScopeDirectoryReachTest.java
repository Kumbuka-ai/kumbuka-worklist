/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.architecture;

import ai.kumbuka.worklist.surface.ScopeEntrance;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No way into the domain passes the declared doors: no class of the main tree
 * but the doors and the facts of a call names the scope directory.
 *
 * <p>The doors are {@link ScopeEntrance}: both adapters reach a verb only
 * through the verb surface, and the verb surface opens exactly one door of it
 * per call before anything about the scope is read. The door hands out the
 * scope's technical identity, which every domain call takes; this test holds
 * that no other class of the main tree reaches the scope directory, so the
 * identity comes from nowhere else.
 *
 * <p>That every door declares the permission of its row is the kit's
 * {@code PermissionConformanceProbe}, run against the catalogue the guard
 * profile names; what stays here is the part of this service's construction
 * the probe does not read: that the doors are the only way to a scope.
 */
class ScopeDirectoryReachTest {

    /**
     * The scope a domain call takes comes from a declared door and from
     * nowhere else.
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
     * The red state, observed on every build: a planted tree in which a
     * second class reaches the directory.
     */
    @Test
    void the_check_reports_a_second_class_that_reaches_the_directory() {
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
        Map<String, String> sources = new TreeMap<>();
        for (Path file : SourceTree.files(root)) {
            String fqcn = SourceTree.fqcn(root, file);
            sources.put(fqcn.substring(SourceTree.BASE.length() + 1), SourceTree.text(file));
        }
        assertThat(sources).as("the doors must be found, or the check walks the wrong tree")
            .containsKey("surface.ScopeEntrance");
        return sources;
    }
}
