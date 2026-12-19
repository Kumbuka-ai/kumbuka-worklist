/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The image the black-box probes of the conformance kit start is the image
 * that ships.
 *
 * <p>The pipeline builds the shipped image from {@code Dockerfile} after
 * {@code mvn verify}; the probes run inside verify and build theirs from
 * {@code src/test/docker/Dockerfile}, with {@code target/quarkus-app} as the
 * build context. This test holds the second equal to the runtime stage of the
 * first, instruction for instruction, where every {@code COPY --from=app /x}
 * of the shipped file is the {@code COPY x} of the probes' file: a change to
 * the shipped runtime stage that the probes' file does not follow is red here
 * before a probe measures an image that does not ship.
 */
class ProbeImageStageTest {

    private static final Path SHIPPED = Path.of("Dockerfile");
    private static final Path PROBED = Path.of("src/test/docker/Dockerfile");

    private static final Pattern FROM_APP = Pattern.compile("^COPY --from=app /");

    @Test
    void the_probes_build_the_runtime_stage_of_the_shipped_image() throws IOException {
        List<String> shipped = lastStage(instructions(SHIPPED)).stream()
            .map(line -> FROM_APP.matcher(line).replaceFirst("COPY "))
            .toList();

        assertThat(instructions(PROBED))
            .as("src/test/docker/Dockerfile against the runtime stage of Dockerfile")
            .containsExactlyElementsOf(shipped);
    }

    @Test
    void the_shipped_runtime_stage_takes_the_application_from_the_named_context() throws IOException {
        assertThat(lastStage(instructions(SHIPPED)))
            .as("the stage the probes' file stands for copies the application from the context app")
            .anyMatch(line -> FROM_APP.matcher(line).find());
    }

    /** The instructions of a Dockerfile, one per line, whitespace collapsed, comments and parser directives left out. */
    private static List<String> instructions(Path dockerfile) throws IOException {
        List<String> instructions = new ArrayList<>();
        for (String line : Files.readAllLines(dockerfile)) {
            String stripped = line.strip();
            if (stripped.isEmpty() || stripped.startsWith("#")) {
                continue;
            }
            instructions.add(stripped.replaceAll("\\s+", " "));
        }
        return instructions;
    }

    /** The instructions from the last {@code FROM} on. */
    private static List<String> lastStage(List<String> instructions) {
        int from = -1;
        for (int i = 0; i < instructions.size(); i++) {
            if (instructions.get(i).startsWith("FROM ")) {
                from = i;
            }
        }
        assertThat(from).as("a FROM in " + SHIPPED).isNotNegative();
        return instructions.subList(from, instructions.size());
    }
}
