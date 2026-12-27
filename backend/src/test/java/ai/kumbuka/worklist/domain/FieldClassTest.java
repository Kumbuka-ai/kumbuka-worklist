/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The field classes per phase (REA-0011 D13, Annex A2) and where the addendum
 * is open (Annex A1).
 *
 * <p>The table is written here from Annex A2, row by row, and never read from
 * {@link FieldClass}: a test that took its expectation from the enum would
 * agree with whatever the enum says.
 */
class FieldClassTest {

    /** Annex A2: per class, the phases in which a field of it may be written. */
    private static final Map<FieldClass, List<Phase>> ANNEX_A2 = Map.of(
        FieldClass.CONTENT, List.of(Phase.DRAFT),
        FieldClass.CLASSIFICATION, List.of(Phase.DRAFT, Phase.OPEN),
        FieldClass.PLANNING, List.of(Phase.DRAFT, Phase.OPEN, Phase.IN_PROGRESS));

    @Test
    void each_class_is_writable_in_exactly_the_phases_annex_a2_names() {
        for (Map.Entry<FieldClass, List<Phase>> row : ANNEX_A2.entrySet()) {
            for (Phase phase : Phase.values()) {
                assertThat(row.getKey().writableIn(phase))
                    .as("%s in %s", row.getKey(), phase)
                    .isEqualTo(row.getValue().contains(phase));
            }
        }
    }

    @Test
    void a_closed_item_takes_a_write_of_no_class() {
        for (FieldClass fieldClass : FieldClass.values()) {
            assertThat(fieldClass.writableIn(Phase.CLOSED)).as("%s", fieldClass).isFalse();
        }
    }

    @Test
    void title_description_and_criteria_are_content() {
        assertThat(List.of(Field.TITLE, Field.DESCRIPTION, Field.CRITERIA))
            .allSatisfy(field -> assertThat(FieldClass.of(field)).contains(FieldClass.CONTENT));
    }

    @Test
    void the_workstream_and_the_item_type_are_classification() {
        assertThat(FieldClass.of(Field.WORKSTREAM_ID)).contains(FieldClass.CLASSIFICATION);
        assertThat(FieldClass.of(Field.TYPE))
            .as("the item type of the scope, a column of the item (REA-0026 D15)")
            .contains(FieldClass.CLASSIFICATION);
    }

    @Test
    void the_other_fields_and_the_status_within_the_phase_are_planning() {
        assertThat(List.of(Field.STATUS, Field.MILESTONE_ID, Field.CONTRIBUTOR, Field.PARENT,
                Field.PRIORITY, Field.SEVERITY, Field.VALUES))
            .allSatisfy(field -> assertThat(FieldClass.of(field)).contains(FieldClass.PLANNING));
        assertThat(FieldClass.of(Field.VALUES))
            .as("the control fields, written by an act in every phase but closed (REA-0026 D12)")
            .contains(FieldClass.PLANNING);
    }

    /**
     * The due date changes in the phases draft, open and in progress and is
     * frozen once the item is closed: planning, by the order that brought it.
     *
     * <p>This shows the class alone. That an update of a closed item is
     * refused, its due date included, is the update path's and is asserted
     * against the database in {@code DueDateIT}.
     *
     * <p>RED STATE, observed 2026-12-27: with {@code due_date} taken out of
     * the planning fields of {@link FieldClass#of}, this case failed at its
     * first assertion ({@code Expecting Optional to contain: PLANNING}).
     */
    @Test
    void the_due_date_is_planning() {
        assertThat(FieldClass.of(Field.DUE_DATE)).contains(FieldClass.PLANNING);
        assertThat(List.of(Phase.DRAFT, Phase.OPEN, Phase.IN_PROGRESS))
            .allSatisfy(phase -> assertThat(FieldClass.of(Field.DUE_DATE)
                .filter(fieldClass -> fieldClass.writableIn(phase))).as("%s", phase).isPresent());
        assertThat(FieldClass.of(Field.DUE_DATE)
            .filter(fieldClass -> fieldClass.writableIn(Phase.CLOSED)))
            .as("closed")
            .isEmpty();
    }

    /**
     * References and relations belong to no class: they are appended and
     * cancelled rather than changed (REA-0011 D15), by a row of their own.
     */
    @Test
    void references_and_relations_belong_to_no_class() {
        assertThat(FieldClass.of(Field.REFERENCES)).isEmpty();
        assertThat(FieldClass.of(Field.RELATIONS)).isEmpty();
    }

    /** TAR-0002 Annex A4, references and relations: append in every phase but closed. */
    @Test
    void references_and_relations_are_appended_in_draft_open_and_in_progress() {
        assertThat(FieldClass.edgeAppendOpen(Phase.DRAFT)).isTrue();
        assertThat(FieldClass.edgeAppendOpen(Phase.OPEN)).isTrue();
        assertThat(FieldClass.edgeAppendOpen(Phase.IN_PROGRESS)).isTrue();
        assertThat(FieldClass.edgeAppendOpen(Phase.CLOSED)).isFalse();
    }

    /**
     * TAR-0002 Annex A4 and B20, concept section 4: cancelled in draft and
     * open, and in progress nothing is cancelled; a closed item takes nothing.
     */
    @Test
    void references_and_relations_are_cancelled_in_draft_and_open_alone() {
        assertThat(FieldClass.edgeCancelOpen(Phase.DRAFT)).isTrue();
        assertThat(FieldClass.edgeCancelOpen(Phase.OPEN)).isTrue();
        assertThat(FieldClass.edgeCancelOpen(Phase.IN_PROGRESS)).isFalse();
        assertThat(FieldClass.edgeCancelOpen(Phase.CLOSED)).isFalse();
    }

    /** Annex A1: addendum in open and in_progress, in draft and closed not. */
    @Test
    void the_addendum_is_open_in_the_phases_open_and_in_progress_alone() {
        assertThat(FieldClass.addendumOpen(Phase.DRAFT)).isFalse();
        assertThat(FieldClass.addendumOpen(Phase.OPEN)).isTrue();
        assertThat(FieldClass.addendumOpen(Phase.IN_PROGRESS)).isTrue();
        assertThat(FieldClass.addendumOpen(Phase.CLOSED)).isFalse();
    }
}
