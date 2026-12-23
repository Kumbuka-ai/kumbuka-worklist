/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.repository.ControlFieldRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * The bound of a declaration (REA-0019 D17): {@code define} refuses a version
 * with more than 1,000 entries in {@code fields.schema} as {@code
 * INVALID_VALUE} at {@code fields.schema}, before anything is written and
 * before the type check is asked about a single entry, and takes a version of
 * exactly 1,000. In the domain alone, against a double of the store that
 * records every insert; every expectation is a literal written here.
 */
class DeclarationBoundTest {

    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000d017");
    private static final String TYPE = "folder";

    private final RecordingStore store = new RecordingStore();
    private final CountingTypeCheck typeCheck = new CountingTypeCheck();
    private final ItemTypeService service = new ItemTypeService();

    @BeforeEach
    void aServiceOverTheDouble() {
        service.store = store;
        service.typeCheck = typeCheck;
        service.additionalStorage = new CommunityControlFieldAdditionalStorage();
        service.clock = Clock.fixed(Instant.parse("2026-12-23T10:00:00Z"), ZoneOffset.UTC);
    }

    @Test
    void a_declaration_of_1001_entries_is_refused_before_anything_is_written() {
        WorklistException thrown = catchThrowableOfType(WorklistException.class, () ->
            service.define(SCOPE, TYPE, version(1001), Set.of(), Acting.managingSchemas()));

        assertThat(thrown).as("1,001 flat text fields are refused").isNotNull();
        assertThat(thrown.reason()).isEqualTo(WorklistException.Reason.INVALID_VALUE);
        assertThat(thrown.offenders()).containsExactly("fields.schema");
        assertThat(store.inserted).as("not a single insert").isEmpty();
        assertThat(typeCheck.asked).as("the type check is not asked").isZero();
    }

    @Test
    void a_declaration_of_exactly_1000_entries_is_written() {
        Written<Map<String, Object>, DeclaredVersion> written =
            service.define(SCOPE, TYPE, version(1000), Set.of(), Acting.managingSchemas());

        assertThat(java.util.Objects.requireNonNull(written.stored()).fields()).hasSize(1000);
        assertThat(store.inserted.stream().filter(ControlField.class::isInstance).count())
            .as("one control field per entry").isEqualTo(1000L);
        assertThat(typeCheck.asked).as("the type check is asked once").isEqualTo(1);
    }

    // -----------------------------------------------------------------------

    /** A version of that many flat text fields, {@code f0} onwards. */
    private static Map<String, Object> version(int entries) {
        List<Map<String, Object>> schema = new ArrayList<>();
        for (int i = 0; i < entries; i++) {
            Map<String, Object> field = new LinkedHashMap<>();
            field.put("name", "f" + i);
            field.put("type", "text");
            schema.add(field);
        }
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("schema", schema);
        version.put("enumerations", List.of());
        return version;
    }

    /** The community check, counting how often {@code define} asks it. */
    private static final class CountingTypeCheck extends CommunityControlFieldTypeCheck {

        int asked;

        @Override
        public List<DefinitionRefusal> definitionRefusals(SchemaDraft version) {
            asked++;
            return super.definitionRefusals(version);
        }
    }

    /**
     * A store of one declared type and no version, which records every row
     * inserted and hands out identities in the order of the inserts.
     */
    private static final class RecordingStore extends ControlFieldRepository {

        final List<Object> inserted = new ArrayList<>();
        private final ItemType type = new ItemType();

        RecordingStore() {
            type.id = 7L;
            type.scopeId = SCOPE;
            type.name = TYPE;
            type.createdAt = Instant.EPOCH;
        }

        @Override
        public Optional<ItemType> lockTypeByName(UUID scopeId, String name) {
            return TYPE.equals(name) ? Optional.of(type) : Optional.empty();
        }

        @Override
        public List<TypeSchemaVersion> versionsOf(UUID scopeId, long typeId) {
            return List.of();
        }

        @Override
        public int lastTypeActSequence(UUID scopeId, long typeId) {
            return 0;
        }

        @Override
        public <T> T insert(T row) {
            inserted.add(row);
            long id = inserted.size();
            switch (row) {
                case TypeSchemaVersion version -> version.id = id;
                case ControlField field -> field.id = id;
                case Enumeration enumeration -> enumeration.id = id;
                case EnumerationValue value -> value.id = id;
                default -> {
                    // The act of the type: no read of this double needs its identity.
                }
            }
            return row;
        }

        @Override
        public List<ControlField> fieldsOf(long versionId) {
            return inserted.stream().filter(ControlField.class::isInstance)
                .map(ControlField.class::cast).toList();
        }

        @Override
        public List<Enumeration> enumerationsOf(long versionId) {
            return List.of();
        }

        @Override
        public List<EnumerationValue> valuesOf(long versionId) {
            return List.of();
        }
    }
}
