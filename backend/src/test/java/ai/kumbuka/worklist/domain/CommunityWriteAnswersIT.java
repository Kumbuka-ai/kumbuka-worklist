/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.domain.ControlFieldCalls.State;
import ai.kumbuka.worklist.domain.ControlFieldCalls.Way;
import ai.kumbuka.worklist.fixture.LogLines;
import ai.kumbuka.worklist.surface.ControlFields;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static ai.kumbuka.worklist.domain.ControlFieldCalls.entry;
import static ai.kumbuka.worklist.domain.ControlFieldCalls.offenders;
import static ai.kumbuka.worklist.domain.ControlFieldCalls.refused;
import static ai.kumbuka.worklist.domain.ControlFieldCalls.taken;
import static ai.kumbuka.worklist.domain.ControlFieldCalls.values;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * With the community read filter a write and a submit of control fields
 * answer as they did before a write was held against what the filter
 * withholds (REA-0019 D21): the filter withholds nothing, so no write is
 * refused for it, and no refusal of a submit is told apart from the one the
 * type check answered. Every call is made by a caller holding the item roles
 * alone -- the one the filter of {@link WithheldWriteIT} withholds from.
 *
 * <ul>
 *   <li>The same value written again leaves token, change time and acts, in
 *       an open item and in a draft; another value is written.</li>
 *   <li>The values of a read sent back are taken and write nothing.</li>
 *   <li>A draft value holding an object, the form a replaced filter might
 *       answer in place of a withheld value, is written over; sent back
 *       unchanged, it writes nothing (REA-0019 D23: the community filter
 *       withholds nothing).</li>
 *   <li>The submit of a required list answers the exact code: {@code
 *       CONTRACT_FIELD_MISSING} for the empty list, {@code
 *       CONTRACT_FIELD_MISTYPED} for a value of another type, and its line
 *       names that code.</li>
 *   <li>A name the version does not declare refuses a write of an open item
 *       with {@code CONTRACT_FIELD_UNDECLARED}, as before.</li>
 * </ul>
 *
 * <p>Each on REST and on MCP, against a real PostgreSQL under the runtime
 * role, with the community defaults ({@link CommunityDefaultsIT}). Every
 * expectation is a literal written here.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class CommunityWriteAnswersIT {

    private static final String SERVICE_CATEGORY = "ai.kumbuka.worklist";
    private static final String SLUG = "community-write";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf92");

    /** The type declaring the optional boolean flag and the optional text note. */
    private static final String PLAIN = "plain";

    /** The type declaring the required list of booleans flags. */
    private static final String LISTED = "plain-list";

    /** Whether the types are in force, once for the class. */
    private static boolean staged;

    private final ControlFieldCalls calls = new ControlFieldCalls(SLUG);

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    @BeforeEach
    void theTypesInForce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        if (!staged) {
            // name, rank, actionable, in_progress, closed, successful
            vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
            vocabulary.declareStatus(SCOPE, "done", 2, false, false, true, true);
            workstreams.requireDefault(SCOPE);
            ControlFields.inForce(SLUG, PLAIN, Map.of("schema", List.of(
                    entry("flag", "boolean", false, false, null),
                    entry("note", "text", false, false, null)),
                "enumerations", List.of()));
            ControlFields.inForce(SLUG, LISTED, Map.of("schema", List.of(
                    entry("flags", "boolean", true, true, null)),
                "enumerations", List.of()));
            staged = true;
        }
        itemAuthor();
    }

    @Test
    void the_same_value_written_again_leaves_the_item_and_another_is_written()
            throws SQLException {
        for (Way way : Way.values()) {
            for (boolean open : List.of(true, false)) {
                String what = way + (open ? ", an open item" : ", a draft");
                Map<String, Object> held = values("flag", true, "note", "n");
                Response item = open ? calls.intake(PLAIN, held) : calls.draft(PLAIN, held);
                State before = calls.state(item);

                taken(way, calls.write(way, item, before.token(),
                    Map.of("values", Map.of("flag", true))));
                assertThat(calls.state(item)).as("%s: the same value", what).isEqualTo(before);

                taken(way, calls.write(way, item, before.token(),
                    Map.of("values", Map.of("flag", false))));
                State after = calls.state(item);
                assertThat(after.token()).as("%s: another value", what)
                    .isNotEqualTo(before.token());
                assertThat(after.acts()).isEqualTo(open ? before.acts() + 1 : before.acts());
                assertThat(calls.valuesOf(item)).isEqualTo(values("flag", false, "note", "n"));
            }
        }
    }

    @Test
    void the_values_of_a_read_sent_back_are_taken_and_write_nothing() throws SQLException {
        for (Way way : Way.values()) {
            for (boolean open : List.of(true, false)) {
                String what = way + (open ? ", an open item" : ", a draft");
                Map<String, Object> held = values("flag", true, "note", "n");
                Response item = open ? calls.intake(PLAIN, held) : calls.draft(PLAIN, held);
                Map<String, Object> shown = calls.valuesOf(item);
                assertThat(shown).as("%s: the read answers every value", what).isEqualTo(held);
                State before = calls.state(item);

                taken(way, calls.write(way, item, before.token(),
                    Map.of("values", new LinkedHashMap<>(shown))));
                assertThat(calls.state(item)).as("%s: nothing written", what).isEqualTo(before);
            }
        }
    }

    @Test
    void a_draft_value_holding_an_object_is_written_over_and_sent_back_writes_nothing()
            throws SQLException {
        for (Way way : Way.values()) {
            Map<String, Object> held = values("flag", Map.of("held-back", "yes"), "note", "n");
            Response draft = calls.draft(PLAIN, held);
            assertThat(calls.valuesOf(draft)).as("%s: the read answers the value", way)
                .isEqualTo(values("flag", Map.of("held-back", "yes"), "note", "n"));
            State before = calls.state(draft);

            taken(way, calls.write(way, draft, before.token(),
                Map.of("values", Map.of("flag", Map.of("held-back", "yes")))));
            assertThat(calls.state(draft)).as("%s: sent back, nothing written", way)
                .isEqualTo(before);

            taken(way, calls.write(way, draft, before.token(),
                Map.of("values", Map.of("flag", true))));
            assertThat(calls.state(draft).token()).as("%s: written over", way)
                .isNotEqualTo(before.token());
            assertThat(calls.valuesOf(draft)).isEqualTo(values("flag", true, "note", "n"));
        }
    }

    @Test
    void the_submit_of_a_required_list_answers_the_exact_code() {
        for (Way way : Way.values()) {
            Response empty = calls.draft(LISTED, values("flags", List.of()));
            Response unfit = calls.draft(LISTED, values("flags", List.of("zz-unfit-7702")));
            List<Response> submits = new ArrayList<>();
            List<String> lines = LogLines.everyLine(SERVICE_CATEGORY, () -> {
                submits.add(calls.submit(way, empty));
                submits.add(calls.submit(way, unfit));
            });
            Map<String, Object> onEmpty = refused(way, submits.get(0));
            Map<String, Object> onUnfit = refused(way, submits.get(1));

            assertThat(List.of(onEmpty.get("reason"), onUnfit.get("reason")))
                .as("%s: the empty list, then the value of another type", way)
                .containsExactly("CONTRACT_FIELD_MISSING", "CONTRACT_FIELD_MISTYPED");
            assertThat(offenders(onEmpty)).containsExactly("fields.values.flags");
            assertThat(offenders(onUnfit)).containsExactly("fields.values.flags");
            assertThat(lines.stream().filter(line -> line.contains("domain refusal: ")).toList())
                .as("%s: each line names the code of its answer", way)
                .satisfiesExactly(
                    line -> assertThat(line).contains("CONTRACT_FIELD_MISSING"),
                    line -> assertThat(line).contains("CONTRACT_FIELD_MISTYPED"));
            assertThat(lines).noneMatch(line -> line.contains("zz-unfit-7702"));
        }
    }

    @Test
    void a_name_the_version_does_not_declare_refuses_the_write_of_an_open_item()
            throws SQLException {
        for (Way way : Way.values()) {
            Response item = calls.intake(PLAIN, values("flag", true));
            State before = calls.state(item);
            Map<String, Object> refusal = refused(way, calls.write(way, item, before.token(),
                Map.of("values", Map.of("stray", "s"))));
            assertThat(refusal.get("reason")).as("%s", way)
                .isEqualTo("CONTRACT_FIELD_UNDECLARED");
            assertThat(offenders(refusal)).as("%s: the fields the version declares", way)
                .containsExactly("fields.values.flag", "fields.values.note");
            assertThat(calls.state(item)).isEqualTo(before);
        }
    }

    /** Calls as the member holding the item roles alone, without worklist.schema.manage. */
    private void itemAuthor() {
        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, SurfaceFixture.READER,
            SurfaceFixture.ITEM_AUTHOR);
    }
}
