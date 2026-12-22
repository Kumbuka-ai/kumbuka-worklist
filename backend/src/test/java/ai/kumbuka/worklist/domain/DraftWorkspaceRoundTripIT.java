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

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The document of the draft workspace, the one JSON column of the control
 * fields (REA-0026 D11, D12), reads and writes the same bytes through
 * Hibernate's facility under {@code format.global=ignore} (C17.3).
 *
 * <p>The row is planted as a writer of the column leaves it -- compact, keys in
 * the order it wrote them -- over every type a value of a control field can
 * take: text, a whole and a fractional number, a date, a boolean, a choice, a
 * list of choices and a list of texts. The case then reads it through the
 * service, writes an unrelated field, and sends the values read back. The
 * column's text is compared with what the store held after the planting, after
 * each step, so a mapper that read a value differently, or wrote it back in
 * another form, shows as a changed byte. A fractional number reads as the
 * exact decimal of its literal, never through a binary floating point value
 * (REA-0026 D9).
 *
 * <p>The attribute column of wave B, which this case replaces, was the JSON
 * column of the item that carried the same kinds of values.
 *
 * <p>RED STATE, observed with the integer planted as {@code 3.0}: the read
 * answers {@code "count"=3.0} and the case fails on the value it expected, so
 * a stored value read in another form does not pass unseen.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class DraftWorkspaceRoundTripIT {

    private static final String TYPE = "probe";

    @Inject ItemService items;
    @Inject ItemTypeService itemTypes;
    @Inject VocabularyRegistry vocabulary;
    @Inject ScopeSettingService settings;
    @Inject WorkstreamService workstreams;

    private UUID scope;
    private String openName;

    @BeforeEach
    void aScopeWithEveryStoredType() {
        scope = UUID.randomUUID();
        settings.create(scope, Map.of());
        openName = vocabulary.declareStatus(scope, "open", 1, true, false, false, false).name;
        workstreams.requireDefault(scope);
        Schemas.inForce(itemTypes, scope, TYPE, Schemas.version(
            List.of(Schemas.optional("note", "text"), Schemas.optional("count", "number"),
                Schemas.optional("share", "number"), Schemas.optional("due", "date"),
                Schemas.optional("done", "boolean"),
                Schemas.field("size", "choice", false, false, "size"),
                Schemas.field("tags", "choice", true, false, "tags"),
                Schemas.field("links", "text", true, false, null)),
            List.of(Schemas.enumeration("size", "S"), Schemas.enumeration("tags", "blue", "red"))));
    }

    @Test
    void a_stored_document_reads_and_writes_back_byte_equal() throws SQLException {
        UUID item = created();
        plant(item, "{\"note\":\"ä \\\"quoted\\\" note\",\"count\":3,\"share\":2.5,"
            + "\"due\":\"2031-03-04\",\"done\":true,\"size\":\"S\","
            + "\"tags\":[\"blue\",\"red\"],"
            + "\"links\":[\"https://a.example\",\"https://b.example\"]}");
        String stored = column(item);

        Map<String, Object> read = items.read(scope, item);
        Map<String, Object> values = valuesOf(read);
        assertThat(values)
            .as("each stored value reads as it was written")
            .containsEntry("note", "ä \"quoted\" note")
            .containsEntry("count", 3)
            .containsEntry("share", new BigDecimal("2.5"))
            .containsEntry("due", "2031-03-04")
            .containsEntry("done", true)
            .containsEntry("size", "S")
            .containsEntry("tags", List.of("blue", "red"))
            .containsEntry("links", List.of("https://a.example", "https://b.example"));

        Map<String, Object> retitled = items.update(scope, item, Map.of(
            Field.TITLE.canonicalName(), "another title",
            Field.CONFLICT_TOKEN.canonicalName(), read.get(Field.CONFLICT_TOKEN.canonicalName())),
            Acting.updating("probe-subject")).answer();
        assertThat(column(item))
            .as("a write of another field leaves the column's bytes as they were")
            .isEqualTo(stored);

        Map<String, Object> resent = items.update(scope, item, Map.of(
            Field.VALUES.canonicalName(), values,
            Field.CONFLICT_TOKEN.canonicalName(),
            retitled.get(Field.CONFLICT_TOKEN.canonicalName())),
                    Acting.updating("probe-subject")).answer();
        assertThat(resent.get(Field.CONFLICT_TOKEN.canonicalName()))
            .as("the values read, sent back, change nothing")
            .isEqualTo(retitled.get(Field.CONFLICT_TOKEN.canonicalName()));
        assertThat(column(item)).isEqualTo(stored);
    }

    @Test
    void a_document_this_image_writes_reads_back_equal() throws SQLException {
        UUID item = created();
        Map<String, Object> written = Map.of("note", "plain", "count", 7,
            "share", new BigDecimal("0.25"), "done", false, "size", "S", "tags", List.of("red"),
            "links", List.of("x"));
        Map<String, Object> read = items.read(scope, item);
        items.update(scope, item, Map.of(
            Field.VALUES.canonicalName(), written,
            Field.CONFLICT_TOKEN.canonicalName(), read.get(Field.CONFLICT_TOKEN.canonicalName())),
            Acting.updating("probe-subject"));
        String stored = column(item);

        Map<String, Object> again = items.read(scope, item);

        assertThat(valuesOf(again)).isEqualTo(written);
        assertThat(column(item)).isEqualTo(stored);
    }

    // -----------------------------------------------------------------------

    /** A draft of the type, without values: its workspace stands empty. */
    private UUID created() {
        Map<String, Object> answer = items.create(scope, Acting.creating("probe-subject"), Map.of(
            Field.TITLE.canonicalName(), "workspace round trip",
            Field.STATUS.canonicalName(), openName,
            Field.TYPE.canonicalName(), TYPE)).answer();
        return UUID.fromString(String.valueOf(answer.get(Field.ID.canonicalName())));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> valuesOf(Map<String, Object> answer) {
        return (Map<String, Object>) answer.get(Field.VALUES.canonicalName());
    }

    /** Writes the workspace of a draft as the runtime role, under its tenant binding. */
    private void plant(UUID item, String document) throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, PlanningFixture.boundTenant());
            try (PreparedStatement st = c.prepareStatement(
                    "INSERT INTO worklist.item_draft_fields (tenant_id, scope_id, item_id, document) "
                        + "VALUES (?, ?, ?, ?::jsonb)")) {
                st.setObject(1, PlanningFixture.boundTenant());
                st.setObject(2, scope);
                st.setObject(3, item);
                st.setString(4, document);
                assertThat(st.executeUpdate()).isEqualTo(1);
            }
            c.commit();
        }
    }

    private static String column(UUID item) throws SQLException {
        return text("SELECT document::text FROM worklist.item_draft_fields WHERE item_id = ?",
            item);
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
