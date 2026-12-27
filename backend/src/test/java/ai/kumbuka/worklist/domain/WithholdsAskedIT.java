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
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static ai.kumbuka.worklist.domain.ControlFieldCalls.entry;
import static ai.kumbuka.worklist.domain.ControlFieldCalls.offenders;
import static ai.kumbuka.worklist.domain.ControlFieldCalls.refused;
import static ai.kumbuka.worklist.domain.ControlFieldCalls.taken;
import static ai.kumbuka.worklist.domain.ControlFieldCalls.values;
import static ai.kumbuka.worklist.domain.ControlFieldCalls.withoutAddress;
import static ai.kumbuka.worklist.domain.ControlFieldCalls.withoutIdentity;
import static ai.kumbuka.worklist.domain.ControlFieldCalls.withoutReference;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whether a value is withheld is asked of the read filter, not only read off
 * two equal JSON trees (REA-0019 D23): a value held that equals, as JSON, the
 * form the filter answers in its place counts as withheld where the filter
 * says it withholds it, and a write and a submit then answer as for every
 * withheld value (REA-0019 D21; REQ-0076, DEC-0056/C21). The read filter is
 * {@link WithheldReadFilter}, which answers {@code secret} whole and the
 * member {@code b} of {@code rec} as {@code {"held-back": "yes"}} to a caller
 * without its right and says it withholds them; the type check is {@link
 * RecordTypeCheck}, under the profile of this class alone.
 *
 * <ul>
 *   <li>R10: a draft whose {@code secret} holds exactly {@code {"held-back":
 *       "yes"}} and one whose {@code secret} holds {@code false}; the caller
 *       without the right writes {@code {"held-back": "yes"}}, taken and
 *       nothing written, and {@code true}, {@code ROLE_INSUFFICIENT} at {@code
 *       fields.values.secret} and nothing written. On each surface the two
 *       drafts are compared twice: the refusals are alike but for the
 *       reference of the failure and the address, and the answers to the form
 *       sent back are alike but for what names each item ({@link
 *       ControlFieldCalls#withoutIdentity}), their values, status and {@code
 *       next} included.</li>
 *   <li>R11: the same for {@code rec}, whose {@code b} holds exactly {@code
 *       {"held-back": "yes"}}, beside one whose {@code b} holds a text: the
 *       form answered is taken, another {@code b} and {@code a} alone are
 *       refused, alike with each other. On each surface the refusals of the
 *       two drafts are alike but for the reference and the address, and their
 *       answers to the form sent back are alike as in R10.</li>
 *   <li>R12 is not here: a value in force of a member of type text answers a
 *       text and never an object ({@code ControlFieldService#answered} and
 *       {@code one}), so an open item cannot hold the form answered under
 *       {@code rec.b}.</li>
 *   <li>R13: the submit of a draft whose required list {@code secret} holds
 *       exactly {@code [{"held-back": "yes"}]} answers {@code
 *       CONTRACT_FIELD_MISTYPED} at the field, alike with a list holding
 *       another value of another type, and no line carries a value; the caller
 *       with the right is answered the exact code.</li>
 * </ul>
 *
 * <p>Each on REST and on MCP. Runs against a real PostgreSQL under the
 * runtime role; the acts are counted as the runtime role reads them with the
 * tenant bound. Every expected code, path, message and value is a literal
 * written here; beside them, two answers are compared with each other where
 * they are to be alike, and a state read before a call with the one read
 * after it. In R10 and R11 those are the refusals and the answers of the
 * taken write of the two drafts.
 */
@QuarkusTest
@TestProfile(WithholdsAskedIT.Asked.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class WithholdsAskedIT {

    /** The profile that enables the filter that withholds, and the check carrying records. */
    public static class Asked implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(WithheldReadFilter.class, RecordTypeCheck.class);
        }
    }

    private static final String SERVICE_CATEGORY = "ai.kumbuka.worklist";
    private static final String SLUG = "withholds-asked";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf93");

    /** The type declaring the boolean secret, the record rec of a and b, and the text note. */
    private static final String GUARDED = "guarded";

    /** The type declaring the required list of booleans secret. */
    private static final String LISTED = "guarded-list";

    /** The answer of a refused write, message and remedy, as the wire carries them. */
    private static final String WRITE_REFUSED = "writing the control field under offenders is "
        + "closed to the identity of this call. Send that field back as the read answered it "
        + "or leave it out of fields.values, and ask the administrator of your organisation "
        + "where the write needs it.";

    /** A value of another type than boolean, which no answer and no line may carry. */
    private static final String UNFIT = "zz-not-a-boolean-8817";

    /** Whether the types are in force, once for the class. */
    private static boolean staged;

    private final ControlFieldCalls calls = new ControlFieldCalls(SLUG);

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    @BeforeEach
    void theTypesInForce() {
        WithheldReadFilter.inPlace = false;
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
            ControlFields.inForce(SLUG, GUARDED, Map.of("schema", List.of(
                    entry("secret", "boolean", false, false, null),
                    entry("rec", "record", false, false, null),
                    entry("a", "text", false, false, 1),
                    entry("b", "text", false, false, 1),
                    entry("note", "text", false, false, null)),
                "enumerations", List.of()));
            ControlFields.inForce(SLUG, LISTED, Map.of("schema", List.of(
                    entry("secret", "boolean", true, true, null)),
                "enumerations", List.of()));
            staged = true;
        }
    }

    // ====================================================================
    // R10: a draft whose secret holds the form answered
    // ====================================================================

    /**
     * Creates, with the right, a draft whose {@code secret} holds exactly
     * {@code {"held-back": "yes"}} and one whose {@code secret} holds {@code
     * false}. For each, the caller without the right first sends the form
     * back, {@code {"held-back": "yes"}}, which is taken and leaves the state
     * as it was, then writes {@code true}, which is refused with {@code
     * ROLE_INSUFFICIENT} at {@code fields.values.secret} and leaves the state
     * as it was. On each surface, REST and MCP, the two refusals, without
     * reference and address, are compared with each other, and so are the two
     * answers of the taken write, without what names each item ({@link
     * ControlFieldCalls#withoutIdentity}).
     */
    @Test
    void r10_a_draft_whose_secret_holds_the_form_answered_is_withheld_all_the_same()
            throws SQLException {
        for (Way way : Way.values()) {
            List<Map<String, Object>> refusals = new ArrayList<>();
            List<Map<String, Object>> takings = new ArrayList<>();
            for (Object held : List.of(Map.of("held-back", "yes"), false)) {
                String what = way + ", secret holding " + held;
                entitled();
                Response draft = calls.draft(GUARDED, values("secret", held, "note", "n"));
                withheld();
                assertThat(calls.valuesOf(draft)).as("%s: the read", what)
                    .isEqualTo(values("secret", Map.of("held-back", "yes"), "note", "n"));
                State before = calls.state(draft);

                takings.add(withoutIdentity(taken(way, calls.write(way, draft, before.token(),
                    Map.of("values", Map.of("secret", Map.of("held-back", "yes")))))));
                assertThat(calls.state(draft)).as("%s: the form sent back writes nothing", what)
                    .isEqualTo(before);

                Map<String, Object> over = refused(way, calls.write(way, draft, before.token(),
                    Map.of("values", Map.of("secret", true))));
                assertThat(over.get("reason")).as("RED STATE expected before the build: the "
                    + "write over the form held is taken. %s", what)
                    .isEqualTo("ROLE_INSUFFICIENT");
                assertThat(over.get("message")).isEqualTo(WRITE_REFUSED);
                assertThat(offenders(over)).as("%s", what)
                    .containsExactly("fields.values.secret");
                assertThat(calls.state(draft)).as("%s: token and changed_at stay", what)
                    .isEqualTo(before);
                refusals.add(withoutAddress(withoutReference(over)));

                entitled();
                assertThat(calls.valuesOf(draft)).as("%s: secret stands", what)
                    .isEqualTo(values("secret", held, "note", "n"));
            }
            assertThat(refusals.get(0)).as("%s: both drafts answer alike", way)
                .isEqualTo(refusals.get(1));
            assertThat(takings.get(0)).as("%s: both drafts answer the form sent back alike "
                + "but for what names each item", way)
                .isEqualTo(takings.get(1));
        }
    }

    // ====================================================================
    // R11: a draft whose rec.b holds the form answered
    // ====================================================================

    /**
     * Creates, with the right, a draft whose {@code rec} holds {@code a} as
     * {@code "x"} and {@code b} as exactly {@code {"held-back": "yes"}}, and
     * one whose {@code b} holds {@code "y"}. For each, the caller without the
     * right first sends the form back, which is taken and leaves the state as
     * it was, then writes {@code rec} with another {@code b} and with {@code
     * a} alone, each refused with {@code ROLE_INSUFFICIENT} at {@code
     * fields.values.rec}, the two refusals alike and the state as it was. On
     * each surface, REST and MCP, the refusals of the two drafts, without
     * reference and address, are compared with each other, and so are the two
     * answers of the taken write, without what names each item ({@link
     * ControlFieldCalls#withoutIdentity}).
     */
    @Test
    void r11_a_draft_whose_member_b_holds_the_form_answered_is_withheld_all_the_same()
            throws SQLException {
        Map<String, Object> answered = values("a", "x", "b", Map.of("held-back", "yes"));
        for (Way way : Way.values()) {
            List<List<Map<String, Object>>> answers = new ArrayList<>();
            List<Map<String, Object>> takings = new ArrayList<>();
            for (Object b : List.of(Map.of("held-back", "yes"), "y")) {
                String what = way + ", b holding " + b;
                Map<String, Object> held = values("a", "x", "b", b);
                entitled();
                Response draft = calls.draft(GUARDED, values("rec", held));
                withheld();
                assertThat(calls.valuesOf(draft)).as("%s: the read", what)
                    .isEqualTo(values("rec", answered));
                State before = calls.state(draft);

                takings.add(withoutIdentity(taken(way, calls.write(way, draft, before.token(),
                    Map.of("values", Map.of("rec", answered))))));
                assertThat(calls.state(draft)).as("%s: the form sent back writes nothing", what)
                    .isEqualTo(before);

                List<Map<String, Object>> refusals = new ArrayList<>();
                for (Object sent : List.of(values("a", "x", "b", "z"), values("a", "x"))) {
                    Map<String, Object> over = refused(way, calls.write(way, draft,
                        before.token(), Map.of("values", Map.of("rec", sent))));
                    assertThat(over.get("reason")).as("RED STATE expected before the build: "
                        + "the write is taken. %s, rec %s", what, sent)
                        .isEqualTo("ROLE_INSUFFICIENT");
                    assertThat(over.get("message")).isEqualTo(WRITE_REFUSED);
                    assertThat(offenders(over)).as("%s, rec %s", what, sent)
                        .containsExactly("fields.values.rec");
                    refusals.add(withoutAddress(withoutReference(over)));
                }
                assertThat(refusals.get(1)).as("%s: a alone answers as another b", what)
                    .isEqualTo(refusals.get(0));
                assertThat(calls.state(draft)).as("%s: token and changed_at stay", what)
                    .isEqualTo(before);
                answers.add(refusals);

                entitled();
                assertThat(calls.valuesOf(draft)).as("%s: b stands", what)
                    .isEqualTo(values("rec", held));
            }
            assertThat(answers.get(0)).as("%s: both drafts answer alike", way)
                .isEqualTo(answers.get(1));
            assertThat(takings.get(0)).as("%s: both drafts answer the form sent back alike "
                + "but for what names each item", way)
                .isEqualTo(takings.get(1));
        }
    }

    // ====================================================================
    // R13: the submit of a list holding the form answered
    // ====================================================================

    @Test
    void r13_a_submit_over_a_withheld_list_holding_the_form_answers_mistyped() {
        for (Way way : Way.values()) {
            withheld();
            Response form = calls.draft(LISTED,
                values("secret", List.of(Map.of("held-back", "yes"))));
            Response unfit = calls.draft(LISTED, values("secret", List.of(UNFIT)));
            List<Response> submits = new ArrayList<>();
            List<String> lines = LogLines.everyLine(SERVICE_CATEGORY, () -> {
                submits.add(calls.submit(way, form));
                submits.add(calls.submit(way, unfit));
            });
            Map<String, Object> onForm = refused(way, submits.get(0));
            Map<String, Object> onUnfit = refused(way, submits.get(1));

            assertThat(onForm.get("reason")).as("%s, the form", way)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(offenders(onForm)).containsExactly("fields.values.secret");
            assertThat(withoutAddress(withoutReference(onUnfit)))
                .as("%s: both answers alike but for the address of the item", way)
                .isEqualTo(withoutAddress(withoutReference(onForm)));
            assertThat(submits.get(0).asString()).doesNotContain("held-back");
            assertThat(submits.get(1).asString()).doesNotContain(UNFIT);

            List<String> refusals = lines.stream()
                .filter(line -> line.contains("domain refusal: ")).toList();
            assertThat(refusals).as("%s: the line of each refusal", way).hasSize(2)
                .allMatch(line -> line.contains("CONTRACT_FIELD_MISTYPED"));
            assertThat(lines).as("%s: no line carries a value", way)
                .noneMatch(line -> line.contains("held-back") || line.contains(UNFIT));

            entitled();
            Response seen = calls.draft(LISTED,
                values("secret", List.of(Map.of("held-back", "yes"))));
            Map<String, Object> exact = refused(way, calls.submit(way, seen));
            assertThat(exact.get("reason")).as("%s: the caller with the right is answered "
                + "the exact code", way).isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(offenders(exact)).containsExactly("fields.values.secret");
        }
    }

    // ====================================================================
    // The callers
    // ====================================================================

    /** Calls as the member holding every right, to whom the filter answers every value. */
    private void entitled() {
        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, SurfaceFixture.OWNER);
    }

    /** Calls as the member who reads and writes items, to whom the filter withholds. */
    private void withheld() {
        SurfaceFixture.as(identity, SurfaceFixture.MEMBER, SurfaceFixture.READER,
            SurfaceFixture.ITEM_AUTHOR);
    }
}
