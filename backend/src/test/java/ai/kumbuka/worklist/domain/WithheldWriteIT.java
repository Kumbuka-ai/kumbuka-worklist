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
import java.util.LinkedHashMap;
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
import static ai.kumbuka.worklist.domain.ControlFieldCalls.withoutReference;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A write and a submit tell a caller nothing of a value the read filter does
 * not answer it whole (REA-0019 D21; REQ-0076, DEC-0041/C10, REQ-0112/AC1,
 * DEC-0056/C21): the build test of the core's side, with the read filter
 * replaced by {@link WithheldReadFilter} and the type check by {@link
 * RecordTypeCheck}, which carries the field with members {@code rec}, under
 * the profile of this class alone.
 *
 * <p>The filter withholds from a caller without its right -- here the member
 * holding the roles {@code worklist-reader} and {@code worklist-item-author}
 * -- the field {@code secret} whole and the member {@code b} of {@code rec},
 * each answered as {@code {"held-back": "yes"}}, and leaves out the draft
 * value under the undeclared name {@code gone}; the member holding {@code
 * owner} is answered every value.
 *
 * <ul>
 *   <li>R1: an open item whose {@code secret} holds {@code true}; the caller
 *       without the right writes {@code true} and {@code false}. Both answers
 *       are {@code ROLE_INSUFFICIENT} at {@code fields.values.secret}, equal
 *       but for the reference of the failure; token, {@code changed_at} and
 *       the number of acts stay. A stale token answers before the refusal,
 *       the refusal before the type check of a visible field, and it names
 *       the first withheld name in the order of the call.</li>
 *   <li>R2: the same in a draft, and for {@code rec} with the same and with
 *       another {@code b} and with {@code a} alone; {@code b} stays. In a
 *       draft whose type the same call changes, the declaration of the new
 *       type decides.</li>
 *   <li>R3: the values of a read sent back unchanged are taken and write
 *       nothing; beside a change of a visible field, the change is written and
 *       {@code secret} stays.</li>
 *   <li>R4: a draft with and one without a value under {@code gone}: the same
 *       write of {@code gone} answers both alike.</li>
 *   <li>R5: the submit of a draft whose required list {@code secret} is
 *       withheld, once empty and once with a value of another type, answers
 *       {@code CONTRACT_FIELD_MISTYPED} at the field both times, and the line
 *       of the refusal names that code and no value; the caller with the right
 *       is answered the exact code.</li>
 *   <li>R6: the caller with the right: the same value written leaves token and
 *       acts, another writes, as before.</li>
 *   <li>R8: a write of {@code secret} that names the type with blanks around
 *       its name, as empty text or as blank text, in a draft and on an open
 *       item, and in a draft of {@code loose} the type {@code guarded} with
 *       blanks around it: each with the same and with another value
 *       {@code ROLE_INSUFFICIENT} at {@code fields.values.secret}, both
 *       answers equal but for the reference of the failure; token, {@code
 *       changed_at}, type, value and the number of acts stay.</li>
 *   <li>R9: the submit of pairs of drafts, one with and one without a value
 *       under {@code gone}: beside a visible type error, beside a visible
 *       undeclared value, and beside a withheld field the type check refuses,
 *       both answer alike; with {@code gone} the only fault, of a type and of
 *       no type, {@code CONTRACT_FIELD_MISTYPED} at {@code fields.values}, the
 *       draft and its acts as they were, and answer and line name neither the
 *       name nor the value of {@code gone}; the caller with the right is
 *       answered {@code CONTRACT_FIELD_UNDECLARED} there.</li>
 *   <li>R10: a filter that writes the withheld form into the record it is
 *       handed and answers that record: a write of {@code rec} is refused as
 *       in R2, in a draft and on an open item.</li>
 * </ul>
 *
 * <p>Each on REST and on MCP. Runs against a real PostgreSQL under the
 * runtime role; the acts are counted as the runtime role reads them with the
 * tenant bound. Every expectation is a literal written here.
 */
@QuarkusTest
@TestProfile(WithheldWriteIT.Withheld.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class WithheldWriteIT {

    /** The profile that enables the filter that withholds, and the check carrying records. */
    public static class Withheld implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(WithheldReadFilter.class, RecordTypeCheck.class);
        }
    }

    private static final String SERVICE_CATEGORY = "ai.kumbuka.worklist";
    private static final String SLUG = "withheld-write";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf91");

    /** The type declaring the boolean secret, the record rec of a and b, and the text note. */
    private static final String GUARDED = "guarded";

    /** The type declaring the required list of booleans secret. */
    private static final String LISTED = "guarded-list";

    /** The type declaring the text note alone. */
    private static final String LOOSE = "loose";

    /** The answer of a refused write, message and remedy, as the wire carries them. */
    private static final String WRITE_REFUSED = "writing the control field under offenders is "
        + "closed to the identity of this call. Send that field back as the read answered it "
        + "or leave it out of fields.values, and ask the administrator of your organisation "
        + "where the write needs it.";

    /** A value of another type than boolean, which no answer and no line may carry. */
    private static final String UNFIT = "zz-not-a-boolean-6131";

    /** The value under the undeclared name {@code gone}, which no answer and no line may carry. */
    private static final String GONE = "zz-gone-value-7731";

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
            ControlFields.inForce(SLUG, LOOSE, Map.of("schema", List.of(
                    entry("note", "text", false, false, null)),
                "enumerations", List.of()));
            staged = true;
        }
    }

    // ====================================================================
    // R1: an open item
    // ====================================================================

    @Test
    void r1_a_write_over_a_withheld_value_of_an_open_item_is_refused_whatever_the_value()
            throws SQLException {
        for (Way way : Way.values()) {
            entitled();
            Response item = calls.intake(GUARDED, values("secret", true, "note", "n"));
            withheld();
            State before = calls.state(item);

            Map<String, Object> same = refused(way, calls.write(way, item, before.token(),
                Map.of("values", Map.of("secret", true))));
            Map<String, Object> other = refused(way, calls.write(way, item, before.token(),
                Map.of("values", Map.of("secret", false))));

            assertThat(same.get("reason")).as("RED STATE expected before the build: the same "
                + "value is taken. %s, the same value", way).isEqualTo("ROLE_INSUFFICIENT");
            assertThat(same.get("message")).isEqualTo(WRITE_REFUSED);
            assertThat(offenders(same)).as("%s", way).containsExactly("fields.values.secret");
            assertThat(withoutReference(other)).as("%s: the other value answers alike", way)
                .isEqualTo(withoutReference(same));
            assertThat(calls.state(item)).as("%s: token, changed_at and acts stay", way)
                .isEqualTo(before);

            entitled();
            assertThat(calls.valuesOf(item))
                .as("%s: the value stands", way).isEqualTo(values("secret", true, "note", "n"));
        }
    }

    @Test
    void r1_the_refusal_comes_after_the_token_and_before_the_type_check_at_the_first_name_sent()
            throws SQLException {
        for (Way way : Way.values()) {
            entitled();
            Response item = calls.intake(GUARDED, values("secret", true, "rec", members("x", "y"),
                "note", "n"));
            String stale = calls.state(item).token();
            taken(way, calls.write(way, item, stale, Map.of("values", Map.of("note", "m"))));
            withheld();
            State before = calls.state(item);

            Map<String, Object> onStale = refused(way, calls.write(way, item, stale,
                Map.of("values", Map.of("secret", false))));
            assertThat(onStale.get("reason")).as("%s: the token answers first", way)
                .isEqualTo("CONFLICT_TOKEN_STALE");

            Map<String, Object> beforeTheCheck = refused(way, calls.write(way, item,
                before.token(), Map.of("values", values("note", 5, "secret", false))));
            assertThat(beforeTheCheck.get("reason")).as("RED STATE expected before the build: "
                + "the type check answers CONTRACT_FIELD_MISTYPED at note. %s", way)
                .isEqualTo("ROLE_INSUFFICIENT");
            assertThat(offenders(beforeTheCheck)).containsExactly("fields.values.secret");

            Map<String, Object> firstSent = refused(way, calls.write(way, item, before.token(),
                Map.of("values", values("rec", members("x", "z"), "secret", false))));
            assertThat(firstSent.get("reason")).as("%s, rec before secret", way)
                .isEqualTo("ROLE_INSUFFICIENT");
            assertThat(offenders(firstSent)).as("%s: the first name of the call", way)
                .containsExactly("fields.values.rec");

            assertThat(calls.state(item)).as("%s: token, changed_at and acts stay", way)
                .isEqualTo(before);
        }
    }

    // ====================================================================
    // R2: a draft
    // ====================================================================

    @Test
    void r2_a_write_over_a_withheld_value_or_member_of_a_draft_is_refused() throws SQLException {
        for (Way way : Way.values()) {
            entitled();
            Response draft = calls.draft(GUARDED, values("secret", true, "rec", members("x", "y")));
            withheld();
            State before = calls.state(draft);

            List<Map<String, Object>> secrets = new ArrayList<>();
            for (Object sent : List.of(true, false)) {
                secrets.add(refused(way, calls.write(way, draft, before.token(),
                    Map.of("values", Map.of("secret", sent)))));
            }
            assertThat(secrets.get(0).get("reason")).as("RED STATE expected before the build: "
                + "the write is taken. %s, secret", way).isEqualTo("ROLE_INSUFFICIENT");
            assertThat(secrets.get(0).get("message")).isEqualTo(WRITE_REFUSED);
            assertThat(offenders(secrets.get(0))).containsExactly("fields.values.secret");
            assertThat(withoutReference(secrets.get(1))).as("%s: false answers as true", way)
                .isEqualTo(withoutReference(secrets.get(0)));

            List<Map<String, Object>> records = new ArrayList<>();
            for (Object sent : List.of(members("x", "y"), members("x", "z"), Map.of("a", "x"))) {
                records.add(withoutReference(refused(way, calls.write(way, draft, before.token(),
                    Map.of("values", Map.of("rec", sent))))));
            }
            assertThat(records.get(0).get("reason")).as("%s, rec", way)
                .isEqualTo("ROLE_INSUFFICIENT");
            assertThat(offenders(records.get(0))).containsExactly("fields.values.rec");
            assertThat(records).as("%s: the same b, another b and a alone answer alike", way)
                .containsOnly(records.get(0));

            assertThat(calls.state(draft)).as("%s: the token and changed_at stay", way)
                .isEqualTo(before);
            entitled();
            assertThat(calls.valuesOf(draft))
                .as("%s: secret and b stand", way)
                .isEqualTo(values("secret", true, "rec", members("x", "y")));
        }
    }

    @Test
    void r2_in_a_draft_whose_type_the_call_changes_the_new_declaration_decides()
            throws SQLException {
        for (Way way : Way.values()) {
            entitled();
            Response draft = calls.draft(LOOSE, values("secret", true, "note", "n"));
            withheld();
            assertThat(calls.valuesOf(draft))
                .as("%s: under a type that does not declare it, secret is answered", way)
                .isEqualTo(values("secret", true, "note", "n"));
            State before = calls.state(draft);

            Map<String, Object> refused = refused(way, calls.write(way, draft, before.token(),
                values("type", GUARDED, "values", Map.of("secret", false))));
            assertThat(refused.get("reason")).as("RED STATE expected before the build: the "
                + "write is taken. %s", way).isEqualTo("ROLE_INSUFFICIENT");
            assertThat(offenders(refused)).containsExactly("fields.values.secret");
            assertThat(calls.state(draft)).as("%s: neither the type nor the value changed", way)
                .isEqualTo(before);

            Response taken = calls.write(way, draft, before.token(),
                Map.of("values", Map.of("secret", false)));
            assertThat(taken(way, taken)).as("%s: the same value without the change of type "
                + "is taken", way).isNotNull();
            assertThat(calls.state(draft).token()).isNotEqualTo(before.token());
        }
    }

    // ====================================================================
    // R3: the read sent back
    // ====================================================================

    @Test
    void r3_a_read_sent_back_unchanged_is_taken_and_writes_nothing() throws SQLException {
        Map<String, Object> answered = values("secret", Map.of("held-back", "yes"),
            "rec", values("a", "x", "b", Map.of("held-back", "yes")), "note", "n");
        for (Way way : Way.values()) {
            for (boolean open : List.of(true, false)) {
                String what = way + (open ? ", an open item" : ", a draft");
                entitled();
                Map<String, Object> held = values("secret", true, "rec", members("x", "y"),
                    "note", "n");
                Response item = open ? calls.intake(GUARDED, held) : calls.draft(GUARDED, held);
                withheld();
                Map<String, Object> shown = calls.valuesOf(item);
                assertThat(shown).as("%s: the read", what).isEqualTo(answered);
                State before = calls.state(item);

                Response back = calls.write(way, item, before.token(), Map.of("values", shown));
                assertThat(taken(way, back)).as("RED STATE expected before the build: the "
                    + "form is checked or written. %s, sent back", what).isNotNull();
                assertThat(calls.state(item)).as("%s: nothing written", what).isEqualTo(before);

                Map<String, Object> changed = new LinkedHashMap<>(shown);
                changed.put("note", "m");
                Response beside = calls.write(way, item, before.token(), Map.of("values", changed));
                assertThat(taken(way, beside)).as("%s: beside a visible change", what)
                    .isNotNull();
                State after = calls.state(item);
                assertThat(after.token()).as("%s: the change is written", what)
                    .isNotEqualTo(before.token());
                assertThat(after.acts()).as("%s: one act at most", what)
                    .isEqualTo(open ? before.acts() + 1 : before.acts());

                entitled();
                assertThat(calls.valuesOf(item))
                    .as("%s: secret and b stand, note changed", what)
                    .isEqualTo(values("secret", true, "rec", members("x", "y"), "note", "m"));
            }
        }
    }

    // ====================================================================
    // R4: an undeclared name
    // ====================================================================

    @Test
    void r4_a_write_of_a_withheld_undeclared_name_answers_alike_held_or_not()
            throws SQLException {
        for (Way way : Way.values()) {
            entitled();
            Response holding = calls.draft(GUARDED, values("gone", "g", "note", "n"));
            Response empty = calls.draft(GUARDED, values("note", "n"));
            withheld();
            assertThat(calls.valuesOf(holding))
                .as("%s: the read leaves the name out", way).isEqualTo(values("note", "n"));
            State holdingBefore = calls.state(holding);
            State emptyBefore = calls.state(empty);

            Map<String, Object> overHeld = refused(way, calls.write(way, holding,
                holdingBefore.token(), Map.of("values", Map.of("gone", "h"))));
            Map<String, Object> overNone = refused(way, calls.write(way, empty,
                emptyBefore.token(), Map.of("values", Map.of("gone", "h"))));

            assertThat(overHeld.get("reason")).as("RED STATE expected before the build: both "
                + "are taken. %s", way).isEqualTo("ROLE_INSUFFICIENT");
            assertThat(offenders(overHeld)).as("only what the caller sent: the values")
                .containsExactly("fields.values");
            assertThat(withoutReference(overNone)).as("%s: held or not, alike", way)
                .isEqualTo(withoutReference(overHeld));
            assertThat(calls.state(holding)).isEqualTo(holdingBefore);
            assertThat(calls.state(empty)).isEqualTo(emptyBefore);

            entitled();
            assertThat(calls.valuesOf(holding))
                .isEqualTo(values("gone", "g", "note", "n"));
            assertThat(calls.valuesOf(empty))
                .isEqualTo(values("note", "n"));
        }
    }

    // ====================================================================
    // R5: the submit
    // ====================================================================

    @Test
    void r5_a_submit_refused_over_a_withheld_field_answers_mistyped_whatever_the_reason() {
        for (Way way : Way.values()) {
            withheld();
            Response empty = calls.draft(LISTED, values("secret", List.of()));
            Response unfit = calls.draft(LISTED, values("secret", List.of(UNFIT)));
            List<Response> submits = new ArrayList<>();
            List<String> lines = LogLines.everyLine(SERVICE_CATEGORY, () -> {
                submits.add(calls.submit(way, empty));
                submits.add(calls.submit(way, unfit));
            });
            Map<String, Object> onEmpty = refused(way, submits.get(0));
            Map<String, Object> onUnfit = refused(way, submits.get(1));

            assertThat(onEmpty.get("reason")).as("RED STATE expected before the build: the "
                + "empty list answers CONTRACT_FIELD_MISSING. %s", way)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(offenders(onEmpty)).containsExactly("fields.values.secret");
            assertThat(withoutAddress(withoutReference(onUnfit)))
                .as("%s: both answers alike but for the address of the item", way)
                .isEqualTo(withoutAddress(withoutReference(onEmpty)));
            assertThat(submits.get(1).asString()).doesNotContain(UNFIT);

            List<String> refusals = lines.stream()
                .filter(line -> line.contains("domain refusal: ")).toList();
            assertThat(refusals).as("%s: the line of each refusal", way).hasSize(2)
                .allMatch(line -> line.contains("CONTRACT_FIELD_MISTYPED"));
            assertThat(lines).as("%s: no line carries the value", way)
                .noneMatch(line -> line.contains(UNFIT));

            entitled();
            Response seen = calls.draft(LISTED, values("secret", List.of()));
            Map<String, Object> exact = refused(way, calls.submit(way, seen));
            assertThat(exact.get("reason")).as("%s: the caller with the right is answered "
                + "the exact code", way).isEqualTo("CONTRACT_FIELD_MISSING");
            assertThat(offenders(exact)).containsExactly("fields.values.secret");
        }
    }

    // ====================================================================
    // R6: the caller with the right
    // ====================================================================

    @Test
    void r6_the_caller_with_the_right_writes_as_before() throws SQLException {
        for (Way way : Way.values()) {
            entitled();
            Response item = calls.intake(GUARDED, values("secret", true));
            State before = calls.state(item);

            Response same = calls.write(way, item, before.token(),
                Map.of("values", Map.of("secret", true)));
            assertThat(taken(way, same)).isNotNull();
            assertThat(calls.state(item)).as("%s: the same value leaves token and acts", way)
                .isEqualTo(before);

            Response other = calls.write(way, item, before.token(),
                Map.of("values", Map.of("secret", false)));
            assertThat(taken(way, other)).isNotNull();
            State after = calls.state(item);
            assertThat(after.token()).as("%s: another value is written", way)
                .isNotEqualTo(before.token());
            assertThat(after.acts()).isEqualTo(before.acts() + 1);
            assertThat(calls.valuesOf(item))
                .isEqualTo(values("secret", false));
        }
    }

    // ====================================================================
    // R8: the type a write names
    // ====================================================================

    @Test
    void r8_a_type_named_with_blanks_or_as_blank_text_is_read_as_the_write_reads_it()
            throws SQLException {
        for (Way way : Way.values()) {
            for (boolean open : List.of(false, true)) {
                for (String named : List.of(" " + GUARDED + " ", "", "   ")) {
                    String what = way + (open ? ", an open item" : ", a draft") + ", type '"
                        + named + "'";
                    entitled();
                    Map<String, Object> held = values("secret", true, "note", "n");
                    Response item = open ? calls.intake(GUARDED, held)
                        : calls.draft(GUARDED, held);
                    withheld();
                    refusedOverType(way, item, named, GUARDED, what);
                    entitled();
                    assertThat(calls.valuesOf(item)).as("%s: the value stands", what)
                        .isEqualTo(values("secret", true, "note", "n"));
                }
            }
            String what = way + ", a draft of loose, type ' " + GUARDED + " '";
            entitled();
            Response loose = calls.draft(LOOSE, values("secret", true, "note", "n"));
            withheld();
            refusedOverType(way, loose, " " + GUARDED + " ", LOOSE, what);
            entitled();
            assertThat(calls.valuesOf(loose)).as("%s: the value stands", what)
                .isEqualTo(values("secret", true, "note", "n"));
        }
    }

    /**
     * A write of {@code secret} naming the type given, once with the value held
     * and once with another: both refused alike, and nothing of the item moved.
     */
    private void refusedOverType(Way way, Response item, String named, String type,
                                 String what) throws SQLException {
        State before = calls.state(item);
        Map<String, Object> same = refused(way, calls.write(way, item, before.token(),
            values("type", named, "values", Map.of("secret", true))));
        Map<String, Object> other = refused(way, calls.write(way, item, before.token(),
            values("type", named, "values", Map.of("secret", false))));
        assertThat(same.get("reason")).as("RED STATE expected before the build: the check "
            + "is passed by. %s, the same value", what).isEqualTo("ROLE_INSUFFICIENT");
        assertThat(same.get("message")).isEqualTo(WRITE_REFUSED);
        assertThat(offenders(same)).as("%s", what).containsExactly("fields.values.secret");
        assertThat(withoutReference(other)).as("%s: the other value answers alike", what)
            .isEqualTo(withoutReference(same));
        assertThat(calls.state(item)).as("%s: token, changed_at and acts stay", what)
            .isEqualTo(before);
        assertThat(calls.typeOf(item)).as("%s: the type stays", what).isEqualTo(type);
    }

    // ====================================================================
    // R9: the submit beside a value left out
    // ====================================================================

    @Test
    void r9a_beside_a_visible_type_error_a_submit_answers_alike_with_and_without_gone()
            throws SQLException {
        for (Way way : Way.values()) {
            withheld();
            Map<String, Object> typeError = submittedAlike(way, "beside a visible type error",
                values("note", 5));
            assertThat(typeError.get("reason")).as("%s", way)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(offenders(typeError)).containsExactly("fields.values.note");
        }
    }

    @Test
    void r9b_beside_a_visible_undeclared_value_a_submit_answers_alike_with_and_without_gone()
            throws SQLException {
        for (Way way : Way.values()) {
            withheld();
            Map<String, Object> undeclared = submittedAlike(way,
                "beside a visible undeclared value", values("stray", "s"));
            assertThat(undeclared.get("reason")).as("%s", way)
                .isEqualTo("CONTRACT_FIELD_UNDECLARED");
            assertThat(offenders(undeclared)).containsExactlyInAnyOrder("fields.values.secret",
                "fields.values.rec", "fields.values.note");
        }
    }

    @Test
    void r9c_beside_a_refused_withheld_field_a_submit_answers_alike_with_and_without_gone()
            throws SQLException {
        for (Way way : Way.values()) {
            withheld();
            Map<String, Object> withheldField = submittedAlike(way,
                "beside a withheld field the check refuses", values("secret", UNFIT));
            assertThat(withheldField.get("reason")).as("%s", way)
                .isEqualTo("CONTRACT_FIELD_MISTYPED");
            assertThat(offenders(withheldField)).containsExactly("fields.values.secret");
        }
    }

    /**
     * The submit of a draft of {@code guarded} with the values given and one
     * with {@code gone} besides: both refused, alike but for the reference and
     * the address, neither naming {@code gone}, and both drafts as they were.
     *
     * @return the refusal of the draft without {@code gone}
     */
    private Map<String, Object> submittedAlike(Way way, String beside,
                                               Map<String, Object> visible)
            throws SQLException {
        String what = way + ", " + beside;
        Map<String, Object> withGone = values("gone", GONE);
        withGone.putAll(visible);
        Response holding = calls.draft(GUARDED, withGone);
        Response without = calls.draft(GUARDED, visible);
        State holdingBefore = calls.state(holding);
        State withoutBefore = calls.state(without);

        Response onHolding = calls.submit(way, holding);
        Map<String, Object> refusedWith = refused(way, onHolding);
        Map<String, Object> refusedWithout = refused(way, calls.submit(way, without));
        assertThat(withoutAddress(withoutReference(refusedWith)))
            .as("RED STATE expected before the build: the draft with gone answers apart. %s",
                what)
            .isEqualTo(withoutAddress(withoutReference(refusedWithout)));
        assertThat(onHolding.asString()).as("%s: nothing of gone", what)
            .doesNotContain(GONE).doesNotContain("gone");
        assertThat(calls.state(holding)).as("%s: the draft stays", what)
            .isEqualTo(holdingBefore);
        assertThat(calls.state(without)).as("%s: the draft stays", what)
            .isEqualTo(withoutBefore);
        return refusedWithout;
    }

    @Test
    void r9d_a_submit_whose_only_fault_is_a_value_the_read_leaves_out_answers_mistyped()
            throws SQLException {
        for (Way way : Way.values()) {
            for (boolean typed : List.of(true, false)) {
                String what = way + (typed ? ", a draft of guarded" : ", a draft of no type");
                withheld();
                Map<String, Object> held = typed ? values("gone", GONE, "note", "n")
                    : values("gone", GONE);
                Response draft = typed ? calls.draft(GUARDED, held) : calls.draft(null, held);
                State before = calls.state(draft);

                List<Response> submits = new ArrayList<>();
                List<String> lines = LogLines.everyLine(SERVICE_CATEGORY,
                    () -> submits.add(calls.submit(way, draft)));
                Map<String, Object> refusal = refused(way, submits.get(0));
                assertThat(refusal.get("reason")).as("RED STATE expected before the build: "
                    + "CONTRACT_FIELD_UNDECLARED. %s", what).isEqualTo("CONTRACT_FIELD_MISTYPED");
                assertThat(offenders(refusal)).as("%s", what).containsExactly("fields.values");
                assertThat(submits.get(0).asString()).as("%s: nothing of gone", what)
                    .doesNotContain(GONE).doesNotContain("gone");

                List<String> refusals = lines.stream()
                    .filter(line -> line.contains("domain refusal: ")).toList();
                assertThat(refusals).as("%s: the line of the refusal", what).hasSize(1)
                    .allMatch(line -> line.contains("CONTRACT_FIELD_MISTYPED"))
                    .noneMatch(line -> line.contains("gone"));
                assertThat(lines).as("%s: no line carries the value", what)
                    .noneMatch(line -> line.contains(GONE));
                assertThat(calls.state(draft)).as("%s: the draft stays, no act", what)
                    .isEqualTo(before);

                entitled();
                Map<String, Object> exact = refused(way, calls.submit(way, draft));
                assertThat(exact.get("reason")).as("%s: the caller with the right", what)
                    .isEqualTo("CONTRACT_FIELD_UNDECLARED");
                assertThat(calls.valuesOf(draft)).as("%s: the draft as it was", what)
                    .isEqualTo(typed ? values("gone", GONE, "note", "n") : values("gone", GONE));
                assertThat(calls.state(draft)).as("%s: still no act", what).isEqualTo(before);
            }
        }
    }

    // ====================================================================
    // R10: a filter that changes the value it is handed
    // ====================================================================

    @Test
    void r10_a_filter_that_changes_the_record_it_is_handed_does_not_pass_a_write()
            throws SQLException {
        try {
            for (Way way : Way.values()) {
                for (boolean open : List.of(false, true)) {
                    String what = way + (open ? ", an open item" : ", a draft");
                    WithheldReadFilter.inPlace = false;
                    entitled();
                    Map<String, Object> held = values("rec", members("x", "y"));
                    Response item = open ? calls.intake(GUARDED, held)
                        : calls.draft(GUARDED, held);
                    withheld();
                    WithheldReadFilter.inPlace = true;
                    State before = calls.state(item);

                    List<Map<String, Object>> records = new ArrayList<>();
                    for (Object sent : List.of(members("x", "y"), members("x", "z"))) {
                        records.add(withoutReference(refused(way, calls.write(way, item,
                            before.token(), Map.of("values", Map.of("rec", sent))))));
                    }
                    assertThat(records.get(0).get("reason")).as("RED STATE expected before the "
                        + "build: the write is taken. %s", what).isEqualTo("ROLE_INSUFFICIENT");
                    assertThat(records.get(0).get("message")).isEqualTo(WRITE_REFUSED);
                    assertThat(offenders(records.get(0))).containsExactly("fields.values.rec");
                    assertThat(records.get(1)).as("%s: another b answers alike", what)
                        .isEqualTo(records.get(0));
                    assertThat(calls.state(item)).as("%s: token, changed_at and acts stay", what)
                        .isEqualTo(before);

                    WithheldReadFilter.inPlace = false;
                    entitled();
                    assertThat(calls.valuesOf(item)).as("%s: b stands", what)
                        .isEqualTo(values("rec", members("x", "y")));
                }
            }
        } finally {
            WithheldReadFilter.inPlace = false;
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

    private static Map<String, Object> members(String a, String b) {
        return values("a", a, "b", b);
    }
}
