/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A test double of the type check: it records the values of every act it is
 * asked about and every version {@code define} asks it about, and answers
 * the refusal a test arms it with, or the community default's answer where
 * none is armed.
 *
 * <p>An alternative without a priority, enabled by the profiles of {@link
 * ReplaceablePartsIT} and {@link SchemaAdditionsIT}. A test whose profile
 * enables no alternative of the type check meets the community default
 * (REA-0026 D26), as {@link CommunityDefaultsIT} holds; the profile of
 * {@link RecordTreeIT} enables a type check of its own, {@link
 * RecordTypeCheck}.
 */
@Alternative
@ApplicationScoped
public class ReplacedTypeCheck implements ControlFieldTypeCheck {

    private final ControlFieldTypeCheck community = new CommunityControlFieldTypeCheck();
    private final List<Map<String, Object>> calls = new CopyOnWriteArrayList<>();
    private final List<SchemaDraft> definitionCalls = new CopyOnWriteArrayList<>();
    private volatile @Nullable FieldRefusal armed;
    private volatile @Nullable DefinitionRefusal armedDefinition;

    @Override
    public List<FieldRefusal> refusals(DeclaredVersion version, List<FieldContract> contract,
                                       Map<String, Object> values) {
        calls.add(new LinkedHashMap<>(values));
        FieldRefusal refusal = armed;
        return refusal != null ? List.of(refusal) : community.refusals(version, contract, values);
    }

    @Override
    public CheckedField checked(DeclaredVersion version, ControlField field, Object value) {
        return community.checked(version, field, value);
    }

    @Override
    public List<DefinitionRefusal> definitionRefusals(SchemaDraft version) {
        definitionCalls.add(version);
        DefinitionRefusal refusal = armedDefinition;
        return refusal != null ? List.of(refusal) : community.definitionRefusals(version);
    }

    /** The values of every act asked about since the last reset, in the order asked. */
    List<Map<String, Object>> calls() {
        return List.copyOf(calls);
    }

    /** Every version {@code define} asked about since the last reset, in the order asked. */
    List<SchemaDraft> definitionCalls() {
        return List.copyOf(definitionCalls);
    }

    /** Answers the refusal given to every later act; none answers as the community default. */
    void arm(@Nullable FieldRefusal refusal) {
        armed = refusal;
    }

    /** Answers the refusal given to every later definition; none answers as the default. */
    void armDefinition(@Nullable DefinitionRefusal refusal) {
        armedDefinition = refusal;
    }

    void reset() {
        calls.clear();
        definitionCalls.clear();
        armed = null;
        armedDefinition = null;
    }
}
