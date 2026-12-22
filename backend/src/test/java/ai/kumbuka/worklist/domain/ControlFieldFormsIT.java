/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.tenancy.Db;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The stored form of a choice among the control fields, single and marked
 * many (REA-0026 D10, D14; DEC-0060).
 *
 * <p>A value holds a choice as the identity of its enumeration value, and a
 * list holds its elements in the order given, each as that identity; outward,
 * a choice travels by its value in both directions. The rows are read as the
 * administrator, outside the service, so the probe observes the store itself;
 * the expected identities are the enumeration's own rows, read from the
 * catalogue.
 *
 * <p>The attribute forms of wave B, which this case replaces, held an option
 * as the surrogate of its row inside a JSON column; the control fields hold
 * it in a typed column of a row of the act that wrote it.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ControlFieldFormsIT {

    private static final String TYPE = "probe";

    @Inject ItemService items;
    @Inject ItemTypeService itemTypes;
    @Inject VocabularyRegistry vocabulary;
    @Inject ScopeSettingService settings;
    @Inject WorkstreamService workstreams;

    private UUID scope;
    private String openName;

    @BeforeEach
    void aScopeWithAChoiceAndAListOfChoices() {
        scope = UUID.randomUUID();
        settings.create(scope, Map.of());
        openName = vocabulary.declareStatus(scope, "open", 1, true, false, false, false).name;
        workstreams.requireDefault(scope);
        Schemas.inForce(itemTypes, scope, TYPE, Schemas.version(
            List.of(Schemas.field("size", "choice", false, false, "size"),
                Schemas.field("tags", "choice", true, false, "tags")),
            List.of(Schemas.enumeration("size", "S", "M"),
                Schemas.enumeration("tags", "red", "blue"))));
    }

    @Test
    void the_rows_hold_the_enumeration_values_and_the_answer_names_them() throws SQLException {
        UUID item = created(Map.of("size", "S", "tags", List.of("blue", "red")));

        assertThat(text("SELECT v.choice_value_id::text FROM worklist.field_value v "
                + "JOIN worklist.item_act a ON a.id = v.act_id "
                + "JOIN worklist.control_field f ON f.id = v.control_field_id "
                + "WHERE a.item_id = ? AND f.name = 'size'", item))
            .as("a choice is held as the identity of its enumeration value")
            .isEqualTo(valueId("size", "S"));
        assertThat(text("SELECT string_agg(e.choice_value_id::text, ',' ORDER BY e.ordinal) "
                + "FROM worklist.item_field_list_element e "
                + "JOIN worklist.item_field_list l ON l.id = e.field_list_id "
                + "JOIN worklist.item_act a ON a.id = l.act_id "
                + "WHERE a.item_id = ?", item))
            .as("a list of choices holds each as that identity, in the order given")
            .isEqualTo(valueId("tags", "blue") + "," + valueId("tags", "red"));
        assertThat(text("SELECT choice_ordinal::text FROM worklist.item_field_value "
                + "WHERE item_id = ? AND field_name = 'size'", item))
            .as("the projection carries the place of the choice in its enumeration")
            .isEqualTo("1");

        assertThat(valuesOf(items.read(scope, item)))
            .as("outward, a choice travels by its value")
            .containsEntry("size", "S")
            .containsEntry("tags", List.of("blue", "red"));
    }

    @Test
    void a_read_answer_sent_back_unchanged_round_trips() {
        UUID item = created(Map.of("size", "M"));
        Map<String, Object> read = items.read(scope, item);
        Map<String, Object> again = items.update(scope, item, Map.of(
            Field.VALUES.canonicalName(), valuesOf(read),
            Field.CONFLICT_TOKEN.canonicalName(), read.get(Field.CONFLICT_TOKEN.canonicalName())),
            Acting.updating("probe-subject")).answer();

        assertThat(again.get(Field.CONFLICT_TOKEN.canonicalName()))
            .as("the values the answer carried name the same enumeration values, so nothing "
                + "changed and the token did not rotate")
            .isEqualTo(read.get(Field.CONFLICT_TOKEN.canonicalName()));
    }

    // ==================================================================
    // Fixtures.
    // ==================================================================

    /** An item of the type, created and submitted in one act: its first act writes the values. */
    private UUID created(Map<String, Object> values) {
        Map<String, Object> answer = items.create(scope, Acting.creating("probe-subject"), Map.of(
            Field.TITLE.canonicalName(), "control field forms",
            Field.STATUS.canonicalName(), openName,
            Field.TYPE.canonicalName(), TYPE,
            Field.VALUES.canonicalName(), values), true).answer();
        return UUID.fromString(String.valueOf(answer.get(Field.ID.canonicalName())));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> valuesOf(Map<String, Object> answer) {
        return (Map<String, Object>) answer.get(Field.VALUES.canonicalName());
    }

    private String valueId(String enumeration, String value) throws SQLException {
        return text("SELECT v.id::text FROM worklist.enumeration_value v "
            + "JOIN worklist.enumeration e ON e.id = v.enumeration_id "
            + "WHERE e.scope_id = ? AND e.name = ? AND v.value = ?", scope, enumeration, value);
    }

    private static String text(String sql, Object... args) throws SQLException {
        try (Connection c = Db.asAdmin(); PreparedStatement st = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                st.setObject(i + 1, args[i]);
            }
            try (ResultSet rs = st.executeQuery()) {
                assertThat(rs.next()).as("a row for: " + sql).isTrue();
                return rs.getString(1);
            }
        }
    }
}
