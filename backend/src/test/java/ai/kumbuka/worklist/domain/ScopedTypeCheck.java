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

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A test double of the type check that overrides the form of {@code
 * definitionRefusals} told the scope and the type: it records the type of
 * every call and answers the refusal a test arms it with, or the community
 * default's answer where none is armed. The form that takes the version alone
 * fails the call, since the service must not ask it.
 *
 * <p>An alternative without a priority, enabled by the profile of {@link
 * DefinitionScopeIT}.
 */
@Alternative
@ApplicationScoped
public class ScopedTypeCheck implements ControlFieldTypeCheck {

    private final ControlFieldTypeCheck community = new CommunityControlFieldTypeCheck();
    private final List<DefinedType> told = new CopyOnWriteArrayList<>();
    private volatile @Nullable DefinitionRefusal armed;

    @Override
    public List<FieldRefusal> refusals(DeclaredVersion version, List<FieldContract> contract,
                                       Map<String, Object> values) {
        return community.refusals(version, contract, values);
    }

    @Override
    public CheckedField checked(DeclaredVersion version, ControlField field, Object value) {
        return community.checked(version, field, value);
    }

    @Override
    public List<DefinitionRefusal> definitionRefusals(SchemaDraft version) {
        throw new AssertionError("define asks the form of the check told the scope and the type");
    }

    @Override
    public List<DefinitionRefusal> definitionRefusals(DefinedType type, SchemaDraft version) {
        told.add(type);
        DefinitionRefusal refusal = armed;
        return refusal != null ? List.of(refusal) : community.definitionRefusals(version);
    }

    /** The type of every call since the last reset, in the order asked. */
    List<DefinedType> told() {
        return List.copyOf(told);
    }

    /** Answers the refusal given to every later call; none answers as the default. */
    void arm(@Nullable DefinitionRefusal refusal) {
        armed = refusal;
    }

    void reset() {
        told.clear();
        armed = null;
    }
}
